package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.apps.AppCatalog
import com.solstice.ledger.core.ledger.ExpenseFieldReconciler
import com.solstice.ledger.core.ledger.ExpenseReminderScheduler
import com.solstice.ledger.core.ledger.NoOpReminderScheduler
import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.TxExtract
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.PipelineOutcome
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TransactionPipeline(
    private val store: LedgerStore,
    private val decisionEngine: NotificationDecisionEngine,
    private val settingsProvider: () -> AiSettings,
    private val reminderScheduler: ExpenseReminderScheduler = NoOpReminderScheduler,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val deduplicator = NotificationDeduplicator(store)
    private val dedupMutex = Mutex()
    private val commitMutex = Mutex()
    private val preQuery = NotificationPreQuery(store)
    private val inFlightFailedIds = mutableSetOf<Long>()

    suspend fun processNotification(input: RawNotificationInput): PipelineOutcome {
        val now = clock()
        val settings = settingsProvider()

        // 1. 纯内存预过滤（全应用关键词模式），避免无关通知写入去重表
        val filter = NotificationPreFilter.evaluate(input, settings)
        if (!filter.allowed) {
            return PipelineOutcome.FilteredOut(filter.reason)
        }

        // 2. 通知去重（串行加锁，防止系统毫秒级连续回调导致并发穿透）
        val dedup = dedupMutex.withLock {
            deduplicator.checkAndRecord(input, nowMillis = now)
        }
        if (dedup.isDuplicateOrNoise) {
            AppLogger.d("Pipeline", "${input.appName} ${dedup.reason} 标题字数=${input.title.length} 正文字数=${input.body.length}")
            return PipelineOutcome.Deduplicated(dedup.reason)
        }

        return processDecision(
            input = input,
            fingerprint = dedup.contentFingerprint,
            failedItemId = null
        )
    }

    /**
     * 用户在「待处理 -> 上传失败」点击重新上传某条失败通知：
     * - 成功入账 / 关联 / 待确认 / 确认为非支出后，立即物理删除暂存的原文记录，恢复纯结构化零原文！
     * - 若仍然失败，则更新错误信息与重试次数，保留在队列中等待下次重试。
     */
    suspend fun retryFailedNotification(failedItemId: Long): PipelineOutcome {
        AppLogger.i("Pipeline", "手动重试 失败记录ID=$failedItemId")
        if (!synchronized(inFlightFailedIds) { inFlightFailedIds.add(failedItemId) }) {
            return PipelineOutcome.FilteredOut("失败记录正在重试")
        }
        try {
            val item = store.getFailedNotificationById(failedItemId)
                ?: return PipelineOutcome.FilteredOut("失败记录不存在或已被处理")
            val input = RawNotificationInput(item.packageName, item.appName, item.notificationKey, item.postTime,
                item.title, item.body, sourceType = item.sourceType)
            return processDecision(input, item.eventFingerprint, failedItemId)
        } finally {
            synchronized(inFlightFailedIds) { inFlightFailedIds.remove(failedItemId) }
        }
    }

    /**
     * 主动截图确认保存：按已确认规则【不走 MATCH】，直接创建为独立新账单 + 1 条 SCREENSHOT 凭证。
     */
    suspend fun commitScreenshotExpense(
        transactionType: TransactionType = TransactionType.EXPENSE,
        amountMinor: Long,
        currency: String,
        merchant: String,
        categoryPrimary: String,
        categorySecondary: String = "",
        itemSummary: String = "",
        fundingAccount: String = "",
        note: String = "",
        occurredAt: Long,
        recognizerTag: String = "VLM"
    ): Long = store.runInTransaction {
        require(transactionType == TransactionType.EXPENSE) { "收入请手动录入" }
        require(CategoryTaxonomy.isValidSelection(transactionType, categoryPrimary, categorySecondary)) { "请选择分类" }
        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(categoryPrimary, categorySecondary)
        val cleanMerchant = merchant.trim().ifBlank { normPrimary }
        val summary = itemSummary.trim()

        val expenseId = store.insertExpense(
            Expense(
                transactionType = transactionType,
                amountMinor = amountMinor,
                currency = currency.uppercase(),
                merchant = cleanMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                itemSummary = summary,
                fundingAccount = fundingAccount.trim(),
                note = note.trim(),
                occurredAt = occurredAt,
                createdAt = now,
                updatedAt = now,
                // 主动截图不参与自动 MATCH，窗口直接设为已过期，也不再弹 2 分钟自动提醒
                matchWindowExpiresAt = now - 1L,
                reminderHandled = true,
                editedByUser = true
            )
        )

        store.insertEvidence(
            TransactionEvidence(
                expenseId = expenseId,
                transactionType = transactionType,
                sourceType = EvidenceSourceType.SCREENSHOT,
                sourceAppPackage = "user.screenshot",
                sourceAppName = "主动截图",
                eventFingerprint = NotificationDeduplicator.sha256("screenshot|$expenseId|$now|$amountMinor"),
                amountMinor = amountMinor,
                currency = currency.uppercase(),
                merchant = cleanMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                itemSummary = summary,
                fundingAccount = fundingAccount.trim(),
                occurredAt = occurredAt,
                receivedAt = now,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = "主动截图识别直接新建账单",
                recognizerTag = recognizerTag
            )
        )
        expenseId
    }.also { AppLogger.i("Pipeline", "主动识图已入账 账单ID=$it") }

    /**
     * 手动输入记账：直接创建新账单 + 1 条 MANUAL 凭证。
     */
    suspend fun createManualExpense(
        transactionType: TransactionType = TransactionType.EXPENSE,
        amountMinor: Long,
        currency: String = "CNY",
        merchant: String,
        categoryPrimary: String,
        categorySecondary: String = "",
        itemSummary: String = "",
        fundingAccount: String = "",
        note: String = "",
        occurredAt: Long = clock()
    ): Long = store.runInTransaction {
        require(CategoryTaxonomy.isValidSelection(transactionType, categoryPrimary, categorySecondary)) { "请选择分类" }
        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            categoryPrimary,
            categorySecondary,
            type = transactionType
        )
        val cleanMerchant = merchant.trim().ifBlank { note.trim().ifBlank { normPrimary } }
        val summary = itemSummary.trim()

        val expenseId = store.insertExpense(
            Expense(
                transactionType = transactionType,
                amountMinor = amountMinor,
                currency = currency.uppercase(),
                merchant = cleanMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                itemSummary = summary,
                fundingAccount = fundingAccount.trim(),
                note = note.trim(),
                occurredAt = occurredAt,
                createdAt = now,
                updatedAt = now,
                matchWindowExpiresAt = now - 1L,
                reminderHandled = true,
                editedByUser = true
            )
        )

        store.insertEvidence(
            TransactionEvidence(
                expenseId = expenseId,
                transactionType = transactionType,
                sourceType = EvidenceSourceType.MANUAL,
                sourceAppPackage = "user.manual",
                sourceAppName = "手动输入",
                eventFingerprint = NotificationDeduplicator.sha256("manual|$expenseId|$now|$amountMinor"),
                amountMinor = amountMinor,
                currency = currency.uppercase(),
                merchant = cleanMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                itemSummary = summary,
                fundingAccount = fundingAccount.trim(),
                occurredAt = occurredAt,
                receivedAt = now,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = "手动记账创建",
                recognizerTag = "手动"
            )
        )
        expenseId
    }

    private data class Committed(val outcome: PipelineOutcome, val afterCommit: (() -> Unit)? = null)

    private suspend fun processDecision(input: RawNotificationInput, fingerprint: String, failedItemId: Long?): PipelineOutcome {
        val settings = settingsProvider()
        val text = input.title + " " + input.body
        if (NotificationPreFilter.isExcluded(text)) {
            if (failedItemId != null) store.deleteFailedNotification(failedItemId)
            return PipelineOutcome.IgnoredNonExpense("收入请手动录入")
        }
        var conflicts = emptySet<Long>()
        for (attempt in 1..2) {
            val snapshot = preQuery.captureSnapshot(input, priorityIds = conflicts)
            val decision = try {
                decisionEngine.decide(input, snapshot, settings)
            } catch (e: RecognitionException) {
                val outcome = saveOrUpdateFailed(input, fingerprint, e.message.orEmpty(), failedItemId)
                logOutcome(outcome)
                return outcome
            }
            val action = when (decision.action) {
                is NotificationAction.Create -> "CREATE"
                is NotificationAction.Merge -> "MERGE"
                is NotificationAction.Refund -> "REFUND"
                is NotificationAction.Defer -> "DEFER"
                is NotificationAction.Ignore -> "IGNORE"
            }
            AppLogger.i("Pipeline", "${input.appName} 决策=$action 第 $attempt 次")

            val committed = commitMutex.withLock {
                store.runInTransaction {
                    if (attempt == 1) {
                        conflicts = newConflicts(input, snapshot, decision.action)
                        if (conflicts.isNotEmpty()) return@runInTransaction null
                    }
                    if (failedItemId != null && store.getFailedNotificationById(failedItemId) == null) {
                        return@runInTransaction Committed(PipelineOutcome.FilteredOut("失败记录不存在或已被处理"))
                    }
                    val result = applyDecision(input, fingerprint, decision, settings)
                    if (failedItemId != null) store.deleteFailedNotification(failedItemId)
                    result
                }
            }
            if (committed != null) {
                logOutcome(committed.outcome)
                committed.afterCommit?.invoke()
                return committed.outcome
            }
            AppLogger.i("Pipeline", "发现并发写入，重新识别 候选账单数=${conflicts.size}")
        }
        error("通知决策超过复查次数")
    }

    private fun logOutcome(outcome: PipelineOutcome) {
        // AI 理由和错误文案可能包含交易原文，日志仅取动作和本地数据库 ID。
        when (outcome) {
            is PipelineOutcome.CreatedNew -> AppLogger.i("Pipeline", "已新建 账单ID=${outcome.expenseId}")
            is PipelineOutcome.MatchedExisting -> AppLogger.i("Pipeline", "已合并 账单ID=${outcome.expenseId} 凭证ID=${outcome.evidenceId}")
            is PipelineOutcome.RefundApplied -> AppLogger.i("Pipeline", "已处理退款 账单ID=${outcome.expenseId} 全额冲销=${outcome.isFullReversal}")
            is PipelineOutcome.PendingReview -> AppLogger.i("Pipeline", "待确认 凭证ID=${outcome.evidenceId} 候选数=${outcome.candidateIds.size}")
            is PipelineOutcome.IgnoredNonExpense -> AppLogger.i("Pipeline", "已忽略该事件")
            is PipelineOutcome.FailedQueued -> AppLogger.w("Pipeline", "识别失败，已保存到失败队列 记录ID=${outcome.failedItemId}")
            is PipelineOutcome.FilteredOut -> AppLogger.d("Pipeline", "跳过已处理的失败记录")
            is PipelineOutcome.Deduplicated -> AppLogger.d("Pipeline", "已去重")
        }
    }

    private suspend fun newConflicts(
        input: RawNotificationInput, snapshot: NotificationContextSnapshot, action: NotificationAction
    ): Set<Long> {
        val tx = when (action) {
            is NotificationAction.Create -> action.extracted
            is NotificationAction.Refund -> if (action.targetExpenseId == null) action.extracted else return emptySet()
            else -> return emptySet()
        }
        val amount = tx.requireAmount()
        val other = tx.orderTotalMinor ?: amount
        val low = minOf(amount, other)
        val max = maxOf(amount, other)
        val high = if (max > Long.MAX_VALUE / 2) Long.MAX_VALUE else max * 2
        val compatible = preQuery.recentExpenses(snapshot.referenceTimeMillis).filter {
            it.id !in snapshot.seenExpenseIds && it.currency == tx.currency &&
                (it.transactionType == tx.transactionType || action is NotificationAction.Refund && it.transactionType == TransactionType.EXPENSE)
        }
        if (compatible.isEmpty()) return emptySet()
        val sources = store.getEvidencesForExpenses(compatible.map { it.id })
        return compatible.filter { expense ->
            val evidence = sources[expense.id].orEmpty()
            if (action is NotificationAction.Refund && expense.transactionType == TransactionType.EXPENSE) {
                expense.amountMinor >= amount
            } else {
                expense.amountMinor in (low / 2 + low % 2)..high && evidence.none { it.sourceAppPackage == input.packageName }
            }
        }.map { it.id }.toSet()
    }

    private suspend fun applyDecision(
        input: RawNotificationInput, fingerprint: String, decision: NotificationDecisionResult, settings: AiSettings
    ): Committed {
        val action = decision.action
        val now = clock()
        val text = input.title + " " + input.body
        val isRefund = NotificationPreFilter.isRefund(text)
        if (action is NotificationAction.Ignore) return Committed(PipelineOutcome.IgnoredNonExpense(action.reason))
        if (!isRefund && (action is NotificationAction.Refund || decision.rawExtract?.transactionType != TransactionType.EXPENSE)) {
            return Committed(PipelineOutcome.IgnoredNonExpense("收入请手动录入"))
        }
        fun incomingEvidence(): TransactionEvidence {
            val raw = checkNotNull(decision.rawExtract)
            return TransactionEvidence(
                transactionType = raw.transactionType, sourceType = input.sourceType, sourceAppPackage = input.packageName,
                sourceAppName = AppCatalog.displayNameFor(input.packageName, input.appName), eventFingerprint = fingerprint,
                amountMinor = raw.requireAmount(), currency = raw.currency, merchant = raw.merchant,
                categoryPrimary = raw.categoryPrimaryRaw, categorySecondary = raw.categorySecondaryRaw, itemSummary = raw.itemSummary,
                fundingAccount = raw.paymentMethod, paymentChannel = ExpenseMatchPolicy.channel(input),
                timeReliable = raw.occurredAtHasTime || raw.occurredAtMillis == null && input.postTime > 0,
                verifiedOriginalMinor = ExpenseMatchPolicy.verifiedOriginal(text, raw.requireAmount(), raw.orderTotalMinor),
                occurredAt = if (raw.occurredAtMillis != null && raw.occurredAtHasTime) raw.occurredAtMillis else input.postTime,
                receivedAt = now, matchStatus = EvidenceMatchStatus.MATCHED,
                aiReason = action.reason, recognizerTag = decision.recognizerTag
            )
        }
        val evidence = incomingEvidence()
        if (isRefund) {
            val target = (action as? NotificationAction.Refund)?.targetExpenseId
            return refund(target, evidence, text)
        }
        return when (action) {
            is NotificationAction.Create -> {
                val possible = nearby(evidence.withFields(action.extracted))
                val sources = store.getEvidencesForExpenses(possible.map { it.id })
                val candidates = possible.filter { bill ->
                    sources[bill.id].orEmpty().none { it.sourceAppPackage == input.packageName }
                }
                if (candidates.size == 1 && possible.size == 1) {
                    merge(candidates.single().id, action.extracted, evidence)
                } else if (candidates.isNotEmpty()) {
                    guardedPending(evidence.withFields(action.extracted), candidates.map { it.id }, "疑似重复消费，请核对")
                } else {
                    Committed(createNewExpenseWithEvidence(evidence.withFields(action.extracted), action.reason, now, settings,
                        action.extracted.note, rawEvidence = evidence))
                }
            }
            is NotificationAction.Merge -> merge(action.targetExpenseId, action.extracted, evidence)
            is NotificationAction.Defer -> {
                val ids = store.getExpensesByIds(action.candidateExpenseIds)
                    .filter { !it.isRefunded && it.transactionType == TransactionType.EXPENSE && it.currency == evidence.currency }
                    .map { it.id }.ifEmpty { nearby(evidence).map { it.id } }
                pending(evidence.withFields(action.extracted), ids, action.reason)
            }
            else -> error("已处理的通知类型")
        }
    }

    private suspend fun nearby(evidence: TransactionEvidence): List<Expense> =
        preQuery.recentExpenses(evidence.occurredAt).filter {
            it.currency == evidence.currency &&
                kotlin.math.abs(it.occurredAt - evidence.occurredAt) <= ExpenseMatchPolicy.WINDOW &&
                ExpenseMatchPolicy.sameMerchant(it, evidence)
        }

    private fun TransactionEvidence.withFields(tx: TxExtract) = copy(
        merchant = tx.merchant, fundingAccount = tx.paymentMethod, transactionType = tx.transactionType,
        categoryPrimary = tx.categoryPrimaryRaw, categorySecondary = tx.categorySecondaryRaw
    )

    private suspend fun pending(evidence: TransactionEvidence, ids: List<Long>, reason: String): Committed {
        val id = store.insertEvidence(evidence.copy(matchStatus = EvidenceMatchStatus.PENDING_REVIEW,
            candidateExpenseIds = ids, aiReason = reason))
        return Committed(PipelineOutcome.PendingReview(id, ids, reason))
    }

    private suspend fun guardedPending(evidence: TransactionEvidence, ids: List<Long>, reason: String): Committed {
        AppLogger.w("Pipeline", "本地校验拦截：$reason")
        return pending(evidence, ids, reason)
    }

    private suspend fun merge(targetId: Long, extracted: TxExtract, evidence: TransactionEvidence): Committed {
        val target = store.getExpenseById(targetId)
        if (target == null || target.isRefunded) return guardedPending(evidence, emptyList(), "目标已删除或冲销")
        val candidates = nearby(evidence)
        val ids = (candidates.map { it.id } + target.id).distinct()
        if (ids.size > 1) return guardedPending(evidence, ids, "存在多笔相似消费，请选择原账单")
        val sources = store.getEvidencesForExpense(target.id)
        val blocked = ExpenseMatchPolicy.reviewReason(target, sources, evidence)
        if (blocked != null) return guardedPending(evidence, ids, blocked)
        val amount = evidence.amountMinor
        val now = evidence.receivedAt
        var updated = ExpenseFieldReconciler.mergeEvidenceIntoExpense(target, evidence.withFields(extracted), now)
        val corrected = amount < target.amountMinor && ExpenseField.AMOUNT !in target.userLockedFields
        val oldAmount = MoneyFormatters.formatAmount(target.amountMinor, target.currency)
        val newAmount = MoneyFormatters.formatAmount(amount, evidence.currency)
        val adjustment = if (corrected) "优惠实付：$oldAmount → $newAmount" else ""
        if (corrected) updated = updated.copy(amountMinor = amount)
        if (ExpenseField.NOTE !in target.userLockedFields) {
            updated = updated.copy(note = appendNote(appendNote(updated.note, extracted.note), adjustment))
        }
        store.updateExpense(updated)
        val id = store.insertEvidence(evidence.copy(expenseId = target.id,
            aiReason = appendNote(evidence.aiReason, adjustment)))
        return Committed(PipelineOutcome.MatchedExisting(target.id, id, evidence.aiReason)) {
            if (corrected) {
                reminderScheduler.notifyImmediateUpdate(target.id, "已修正实付：${updated.merchant} $newAmount", adjustment)
            } else if (now <= updated.matchWindowExpiresAt && !updated.editedByUser && !updated.reminderHandled) {
                reminderScheduler.scheduleReminder(target.id, (updated.matchWindowExpiresAt - now).coerceAtLeast(1_000L))
            }
        }
    }

    private suspend fun refund(targetId: Long?, raw: TransactionEvidence, text: String): Committed {
        val evidence = raw.copy(transactionType = TransactionType.INCOME, categoryPrimary = "退款", categorySecondary = "购物退款")
        val amount = evidence.amountMinor
        val now = evidence.receivedAt
        val formatted = MoneyFormatters.formatAmount(amount, evidence.currency)
        val target = targetId?.let { store.getExpenseById(it) }
        if (target?.isRefunded == true) return Committed(PipelineOutcome.IgnoredNonExpense("原消费账单已全额冲销"))
        // 复核整个候选窗口，而非仅从发给模型的前 15 条中选一条。
        val possible = preQuery.refundExpenses(evidence.occurredAt).filter {
            it.currency == evidence.currency && it.amountMinor >= amount &&
                ExpenseMatchPolicy.sameMerchant(it, evidence)
        }
        val ids = (possible.map { it.id } + listOfNotNull(target?.id)).distinct()
        if (target == null || possible.singleOrNull()?.id != target.id ||
            raw.transactionType != TransactionType.INCOME || !NotificationPreFilter.containsAmount(text, amount) ||
            !text.contains(evidence.merchant, ignoreCase = true) ||
            target.transactionType != TransactionType.EXPENSE || target.currency != evidence.currency ||
            amount > target.amountMinor || amount <= 0
        ) return guardedPending(evidence, ids, "无法明确匹配唯一原消费，请手动核对退款")
        val sources = store.getEvidencesForExpense(target.id)
        val payments = sources.filter { it.transactionType == TransactionType.EXPENSE }
        if (ExpenseMatchPolicy.conflictingChannel(target, payments, evidence)) {
            return guardedPending(evidence, ids, "退款与原消费支付渠道不一致")
        }
        val similar = sources.any {
            it.transactionType == TransactionType.INCOME && it.categoryPrimary == "退款" &&
                it.amountMinor == amount && it.currency == evidence.currency
        }
        if (similar) return guardedPending(evidence, ids, "已有同额退款，请确认是否为另一笔退款")
        val full = amount == target.amountMinor
        val description = if (full) "已全额退款冲销 $formatted" else "已部分退款 $formatted"
        store.updateExpense(target.copy(
            amountMinor = if (full) target.amountMinor else target.amountMinor - amount,
            isRefunded = full, refundedAmountMinor = target.refundedAmountMinor + amount,
            note = if (ExpenseField.NOTE in target.userLockedFields) target.note else appendNote(target.note, description),
            updatedAt = now, reminderHandled = full || target.reminderHandled
        ))
        val id = store.insertEvidence(evidence.copy(expenseId = target.id))
        return Committed(PipelineOutcome.RefundApplied(target.id, id, full, evidence.aiReason)) {
            reminderScheduler.cancelReminder(target.id)
            reminderScheduler.notifyImmediateUpdate(target.id, "${target.merchant} · $description", "点击查看原账单")
        }
    }
    private fun appendNote(existing: String, addition: String): String {
        val a = existing.trim()
        val b = addition.trim()
        if (b.isBlank()) return a
        if (a.isBlank()) return b
        if (a.contains(b)) return a
        return "$a；$b"
    }

    private suspend fun createNewExpenseWithEvidence(
        evidence: TransactionEvidence,
        reason: String,
        now: Long,
        settings: AiSettings,
        initialNote: String = "",
        rawEvidence: TransactionEvidence = evidence
    ): PipelineOutcome.CreatedNew {
        require(evidence.transactionType == TransactionType.EXPENSE)
        val category = CategoryTaxonomy.normalize(evidence.categoryPrimary, evidence.categorySecondary, evidence.transactionType)
        val expenseId = store.insertExpense(
            Expense(
                transactionType = evidence.transactionType,
                amountMinor = evidence.amountMinor,
                currency = evidence.currency,
                merchant = evidence.merchant.ifBlank { evidence.sourceAppName.ifBlank { evidence.categoryPrimary.ifBlank { "未知商户" } } },
                categoryPrimary = category.first,
                categorySecondary = category.second,
                itemSummary = evidence.itemSummary,
                legacyItems = evidence.legacyItems,
                fundingAccount = evidence.fundingAccount,
                note = initialNote.trim(),
                occurredAt = evidence.occurredAt,
                createdAt = now,
                updatedAt = now,
                matchWindowExpiresAt = now + settings.matchWindowMillis(),
                reminderHandled = false,
                editedByUser = false
            )
        )

        val evidenceId = store.insertEvidence(
            rawEvidence.copy(
                expenseId = expenseId,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = reason
            )
        )

        // 单条新建账单静默入账，不在此时调度提醒；仅当后续真的发生 MATCH 合并时才在 2 分钟窗口到期时通知用户
        return PipelineOutcome.CreatedNew(expenseId, evidenceId)
    }

    private suspend fun saveOrUpdateFailed(
        input: RawNotificationInput,
        fingerprint: String,
        errorMessage: String,
        failedItemId: Long?
    ): PipelineOutcome = store.runInTransaction {
        val existingFailedItem = failedItemId?.let {
            store.getFailedNotificationById(it) ?: return@runInTransaction PipelineOutcome.FilteredOut("失败记录不存在或已被处理")
        }
        val now = clock()
        val id = if (existingFailedItem != null) {
            store.updateFailedNotification(
                existingFailedItem.copy(
                    sourceType = input.sourceType,
                    errorMessage = errorMessage,
                    failedAt = now,
                    retryCount = existingFailedItem.retryCount + 1
                )
            )
            existingFailedItem.id
        } else {
            store.insertFailedNotification(
                FailedNotificationItem(
                    packageName = input.packageName,
                    appName = AppCatalog.displayNameFor(input.packageName, input.appName),
                    notificationKey = input.notificationKey,
                    postTime = input.postTime,
                    title = input.title,
                    body = input.body,
                    eventFingerprint = fingerprint,
                    sourceType = input.sourceType,
                    errorMessage = errorMessage,
                    failedAt = now,
                    retryCount = 0
                )
            )
        }
        PipelineOutcome.FailedQueued(id, errorMessage)
    }
}
