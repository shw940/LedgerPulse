package com.solstice.ledger.domain.matching

import com.solstice.ledger.data.repository.LedgerStore
import com.solstice.ledger.domain.agent.AgentTerminalAction
import com.solstice.ledger.domain.agent.DeepSeekAccountingAgent
import com.solstice.ledger.domain.capture.AppCatalog
import com.solstice.ledger.domain.capture.NotificationDeduplicator
import com.solstice.ledger.domain.capture.NotificationPreFilter
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.EvidenceMatchStatus
import com.solstice.ledger.domain.model.EvidenceSourceType
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseField
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.ExtractedTransaction
import com.solstice.ledger.domain.model.FailedNotificationItem
import com.solstice.ledger.domain.model.MatchDecision
import com.solstice.ledger.domain.model.MergedExpensePayload
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.domain.model.TransactionEvidence
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.recognition.ImagePayload
import com.solstice.ledger.domain.recognition.TransactionRecognizer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class PipelineOutcome {
    data class Deduplicated(val reason: String) : PipelineOutcome()
    data class FilteredOut(val reason: String) : PipelineOutcome()
    data class IgnoredNonExpense(val reason: String) : PipelineOutcome()
    data class CreatedNew(val expenseId: Long, val evidenceId: Long) : PipelineOutcome()
    data class MatchedExisting(val expenseId: Long, val evidenceId: Long, val reason: String) : PipelineOutcome()
    data class RefundApplied(val expenseId: Long, val evidenceId: Long, val isFullReversal: Boolean, val reason: String) : PipelineOutcome()
    data class PendingReview(val evidenceId: Long, val candidateIds: List<Long>, val reason: String) : PipelineOutcome()
    data class FailedQueued(val failedItemId: Long, val errorMessage: String) : PipelineOutcome()
}

/**
 * 记账核心交易处理管线：
 * - 系统通知采用「并行 LLM 提取 + 串行 Mutex 关联落库」，兼顾速度且 100% 消除多通知并发建重复单的竞态；
 * - 正常识别后仅保存纯结构化凭证，零原文；
 * - AI 联网失败时暂存至 failed_notifications 队列供用户手动点击重新上传，成功后立即物理删除原文；
 * - 主动截图（VLM）不走 MATCH，用户确认后直接作为新账单入账。
 */
class TransactionPipeline(
    private val store: LedgerStore,
    private val recognizer: TransactionRecognizer,
    private val settingsProvider: () -> AiSettings,
    private val reminderScheduler: ExpenseReminderScheduler = NoOpReminderScheduler,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val agent: DeepSeekAccountingAgent? = null
) {
    private val deduplicator = NotificationDeduplicator(store)
    private val candidateFinder = CandidateExpenseFinder(store)
    private val dedupMutex = Mutex()
    private val matchMutex = Mutex()

    /**
     * 处理一条实时到达的系统通知（可高并发调用，LLM 提取并行执行，去重与关联落库串行加锁）。
     */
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
            return PipelineOutcome.Deduplicated(dedup.reason)
        }

        return extractAndAssociate(
            input = input,
            fingerprint = dedup.contentFingerprint,
            existingFailedItem = null
        )
    }

    /**
     * 用户在「待处理 -> 上传失败」点击重新上传某条失败通知：
     * - 成功入账 / 关联 / 待确认 / 确认为非支出后，立即物理删除暂存的原文记录，恢复纯结构化零原文！
     * - 若仍然失败，则更新错误信息与重试次数，保留在队列中等待下次重试。
     */
    suspend fun retryFailedNotification(failedItemId: Long): PipelineOutcome {
        val item = store.getFailedNotificationById(failedItemId)
            ?: return PipelineOutcome.FilteredOut("失败记录不存在或已被处理")

        val input = RawNotificationInput(
            packageName = item.packageName,
            appName = item.appName,
            notificationKey = item.notificationKey,
            postTime = item.postTime,
            title = item.title,
            body = item.body
        )

        val outcome = extractAndAssociate(
            input = input,
            fingerprint = item.eventFingerprint,
            existingFailedItem = item
        )

        // 一旦处理完成（非再次失败），立即物理销毁暂存的原始通知文本
        if (outcome !is PipelineOutcome.FailedQueued) {
            store.deleteFailedNotification(failedItemId)
        }
        return outcome
    }

    /**
     * VLM 多图联合识别（1~5 张照片共同合并提取为唯一一条结构化草稿预览，不落盘图片也不自动写入账单）。
     */
    suspend fun extractScreenshotsPreview(images: List<ImagePayload>): ExtractedTransaction {
        return recognizer.extractFromScreenshots(images)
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
        items: List<ExpenseItem>,
        purchasePlatform: String = "",
        paymentChannel: String = "",
        fundingAccount: String = "",
        orderNo: String = "",
        note: String = "",
        occurredAt: Long,
        recognizerTag: String = "VLM"
    ): Long {
        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            categoryPrimary,
            categorySecondary,
            type = transactionType
        )
        val cleanMerchant = merchant.trim().ifBlank { normPrimary }
        val cleanItems = sanitizeItems(items)

        val expenseId = store.insertExpense(
            Expense(
                transactionType = transactionType,
                amountMinor = amountMinor,
                currency = currency.uppercase(),
                merchant = cleanMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                items = cleanItems,
                purchasePlatform = purchasePlatform.trim(),
                paymentChannel = paymentChannel.trim(),
                fundingAccount = fundingAccount.trim(),
                orderNo = orderNo.trim(),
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
                items = cleanItems,
                purchasePlatform = purchasePlatform.trim(),
                paymentChannel = paymentChannel.trim(),
                fundingAccount = fundingAccount.trim(),
                orderNo = orderNo.trim(),
                occurredAt = occurredAt,
                receivedAt = now,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = "主动截图识别直接新建账单",
                recognizerTag = recognizerTag
            )
        )
        return expenseId
    }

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
        items: List<ExpenseItem> = emptyList(),
        purchasePlatform: String = "",
        paymentChannel: String = "",
        fundingAccount: String = "",
        orderNo: String = "",
        note: String = "",
        occurredAt: Long = clock()
    ): Long {
        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            categoryPrimary,
            categorySecondary,
            type = transactionType
        )
        val cleanMerchant = merchant.trim().ifBlank { note.trim().ifBlank { normPrimary } }
        val cleanItems = sanitizeItems(items)

        val expenseId = store.insertExpense(
            Expense(
                transactionType = transactionType,
                amountMinor = amountMinor,
                currency = currency.uppercase(),
                merchant = cleanMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                items = cleanItems,
                purchasePlatform = purchasePlatform.trim(),
                paymentChannel = paymentChannel.trim(),
                fundingAccount = fundingAccount.trim(),
                orderNo = orderNo.trim(),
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
                items = cleanItems,
                purchasePlatform = purchasePlatform.trim(),
                paymentChannel = paymentChannel.trim(),
                fundingAccount = fundingAccount.trim(),
                orderNo = orderNo.trim(),
                occurredAt = occurredAt,
                receivedAt = now,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = "手动记账创建",
                recognizerTag = "手动"
            )
        )
        return expenseId
    }

    private suspend fun extractAndAssociate(
        input: RawNotificationInput,
        fingerprint: String,
        existingFailedItem: FailedNotificationItem?
    ): PipelineOutcome {
        val activeAgent = agent
        if (activeAgent != null) {
            return runDeepSeekAgentFlow(
                activeAgent = activeAgent,
                input = input,
                fingerprint = fingerprint,
                existingFailedItem = existingFailedItem
            )
        }

        // 第一阶段：并行 LLM 提取（不持锁）
        val extracted = try {
            recognizer.extractFromNotification(input)
        } catch (e: Exception) {
            val failedId = saveOrUpdateFailed(input, fingerprint, e.message ?: "AI 提取失败", existingFailedItem)
            return PipelineOutcome.FailedQueued(failedId, e.message ?: "AI 提取失败")
        }

        if (!extracted.isExpense || extracted.amountMinor <= 0L) {
            return PipelineOutcome.IgnoredNonExpense(extracted.ignoreReason.ifBlank { "非支出交易" })
        }

        val appName = AppCatalog.displayNameFor(input.packageName, input.appName)
        val txType = extracted.transactionType
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            extracted.categoryPrimary,
            extracted.categorySecondary,
            type = txType
        )

        // 第二阶段：串行临界区（查候选 -> AI 关联判断 -> 本地落库，杜绝并发重复建单）
        return matchMutex.withLock {
            val now = clock()
            val settings = settingsProvider()
            val occurredAt = extracted.occurredAt ?: input.postTime

            val draftEvidence = TransactionEvidence(
                expenseId = null,
                transactionType = txType,
                sourceType = EvidenceSourceType.NOTIFICATION,
                sourceAppPackage = input.packageName,
                sourceAppName = appName,
                eventFingerprint = fingerprint,
                amountMinor = extracted.amountMinor,
                currency = extracted.currency.ifBlank { "CNY" }.uppercase(),
                merchant = extracted.merchant.trim(),
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                items = extracted.items,
                purchasePlatform = extracted.purchasePlatform.trim(),
                paymentChannel = extracted.paymentChannel.trim(),
                fundingAccount = extracted.fundingAccount.trim(),
                orderNo = extracted.orderNo.trim(),
                occurredAt = occurredAt,
                receivedAt = now,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                recognizerTag = extracted.recognizerTag
            )

            // 本地候选筛选：实时通知用当前时间；断网重试通知使用该通知原始到达时间 postTime，避免延迟重试漏合
            val candidateRefTime = if (existingFailedItem != null) input.postTime else now
            val candidates = candidateFinder.findCandidates(draftEvidence, nowMillis = candidateRefTime)
            if (candidates.isEmpty()) {
                return@withLock createNewExpenseWithEvidence(
                    evidence = draftEvidence,
                    reason = "实时入账（无相近候选账单）",
                    now = now,
                    settings = settings
                )
            }

            // 存在候选账单 -> 交给 AI 语义判断
            val decision = try {
                recognizer.decideMatch(draftEvidence, candidates)
            } catch (e: Exception) {
                val failedId = saveOrUpdateFailed(input, fingerprint, e.message ?: "AI 关联判断失败", existingFailedItem)
                return@withLock PipelineOutcome.FailedQueued(failedId, e.message ?: "AI 关联判断失败")
            }

            when (decision) {
                is MatchDecision.Match -> {
                    val target = store.getExpenseById(decision.targetExpenseId)
                    if (target == null) {
                        createNewExpenseWithEvidence(
                            evidence = draftEvidence,
                            reason = "目标账单已不存在，转为新账单",
                            now = now,
                            settings = settings
                        )
                    } else {
                        // 以 AI 返回的 merged_expense 为准，经本地守卫校验（不改金额/币种、不覆盖用户锁定字段）
                        val updated = ExpenseFieldReconciler.applyAiMergedExpense(
                            target = target,
                            merged = decision.mergedExpense,
                            nowMillis = now
                        )
                        store.updateExpense(updated)
                        val evidenceId = store.insertEvidence(
                            draftEvidence.copy(
                                expenseId = target.id,
                                matchStatus = EvidenceMatchStatus.MATCHED,
                                aiReason = decision.reason
                            )
                        )
                        // 仅在真正发生合并时，按原账单 2 分钟合并窗口剩余时间调度 1 次汇总提醒（不顺延）
                        if (!updated.editedByUser && !updated.reminderHandled) {
                            val remainingDelay = (updated.matchWindowExpiresAt - now).coerceAtLeast(1_000L)
                            reminderScheduler.scheduleReminder(target.id, remainingDelay)
                        }
                        PipelineOutcome.MatchedExisting(target.id, evidenceId, decision.reason)
                    }
                }

                is MatchDecision.New -> {
                    createNewExpenseWithEvidence(
                        evidence = draftEvidence,
                        reason = decision.reason,
                        now = now,
                        settings = settings
                    )
                }

                is MatchDecision.Uncertain -> {
                    val evidenceId = store.insertEvidence(
                        draftEvidence.copy(
                            expenseId = null,
                            matchStatus = EvidenceMatchStatus.PENDING_REVIEW,
                            candidateExpenseIds = decision.candidateExpenseIds,
                            aiReason = decision.reason
                        )
                    )
                    PipelineOutcome.PendingReview(evidenceId, decision.candidateExpenseIds, decision.reason)
                }
            }
        }
    }

    /**
     * DeepSeek 自主记账 Agent 端到端闭环（串行加锁防并发竞态 + 本地硬护栏校验落库）：
     * - 覆盖常规建单、跨应用合并、延迟银行短信（2小时）补卡/差额修正实付、30天退款净额抵扣、内部转账静默忽略与不确定待确认。
     */
    private suspend fun runDeepSeekAgentFlow(
        activeAgent: DeepSeekAccountingAgent,
        input: RawNotificationInput,
        fingerprint: String,
        existingFailedItem: FailedNotificationItem?
    ): PipelineOutcome = matchMutex.withLock {
        val now = clock()
        val settings = settingsProvider()
        val appName = AppCatalog.displayNameFor(input.packageName, input.appName)
        val referenceTime = if (existingFailedItem != null) input.postTime else now

        val decisionResult = try {
            activeAgent.decide(input = input, referenceTimeMillis = referenceTime)
        } catch (e: Exception) {
            val failedId = saveOrUpdateFailed(input, fingerprint, e.message ?: "DeepSeek Agent 调用失败", existingFailedItem)
            return@withLock PipelineOutcome.FailedQueued(failedId, e.message ?: "DeepSeek Agent 调用失败")
        }

        val tag = decisionResult.recognizerTag
        when (val action = decisionResult.action) {
            is AgentTerminalAction.IgnoreEvent -> {
                PipelineOutcome.IgnoredNonExpense(action.reason)
            }

            is AgentTerminalAction.CreateExpense -> {
                val evidence = TransactionEvidence(
                    expenseId = null,
                    transactionType = action.transactionType,
                    sourceType = input.sourceType,
                    sourceAppPackage = input.packageName,
                    sourceAppName = appName,
                    eventFingerprint = fingerprint,
                    amountMinor = action.amountMinor,
                    currency = action.currency,
                    merchant = action.merchant,
                    categoryPrimary = action.categoryPrimary,
                    categorySecondary = action.categorySecondary,
                    items = sanitizeItems(action.items),
                    purchasePlatform = action.purchasePlatform,
                    fundingAccount = action.paymentMethod,
                    orderNo = action.orderNo,
                    occurredAt = action.occurredAtMillis ?: input.postTime,
                    receivedAt = now,
                    matchStatus = EvidenceMatchStatus.CREATED_NEW,
                    recognizerTag = tag
                )
                val created = createNewExpenseWithEvidence(
                    evidence = evidence,
                    reason = action.reason,
                    now = now,
                    settings = settings,
                    initialNote = action.note
                )
                created
            }

            is AgentTerminalAction.MergeIntoExpense -> {
                val target = store.getExpenseById(action.targetExpenseId)
                if (target == null || target.isRefunded) {
                    // 目标账单不存在或已冲销时降级为待确认，避免丢失凭证
                    val fallbackAmount = action.correctedAmountMinor ?: 1L
                    val evidenceId = store.insertEvidence(
                        TransactionEvidence(
                            expenseId = null,
                            transactionType = TransactionType.EXPENSE,
                            sourceType = input.sourceType,
                            sourceAppPackage = input.packageName,
                            sourceAppName = appName,
                            eventFingerprint = fingerprint,
                            amountMinor = fallbackAmount,
                            currency = "CNY",
                            merchant = action.merchant.ifBlank { appName },
                            categoryPrimary = action.categoryPrimary.ifBlank { "其他" },
                            categorySecondary = action.categorySecondary,
                            items = sanitizeItems(action.items),
                            purchasePlatform = action.purchasePlatform,
                            fundingAccount = action.paymentMethod,
                            orderNo = action.orderNo,
                            occurredAt = input.postTime,
                            receivedAt = now,
                            matchStatus = EvidenceMatchStatus.PENDING_REVIEW,
                            aiReason = "目标合并账单已不存在，请确认处理",
                            recognizerTag = tag
                        )
                    )
                    return@withLock PipelineOutcome.PendingReview(evidenceId, emptyList(), "目标账单已不存在")
                }

                val mergedPayload = MergedExpensePayload(
                    merchant = action.merchant,
                    categoryPrimary = action.categoryPrimary,
                    categorySecondary = action.categorySecondary,
                    items = sanitizeItems(action.items),
                    purchasePlatform = action.purchasePlatform,
                    paymentChannel = target.paymentChannel,
                    fundingAccount = action.paymentMethod,
                    orderNo = action.orderNo,
                    occurredAt = input.postTime
                )
                var updated = ExpenseFieldReconciler.applyAiMergedExpense(
                    target = target,
                    merged = mergedPayload,
                    nowMillis = now
                )

                // 本地护栏：仅在用户未手动锁定金额且实付差额有效时，才允许以银行/支付实扣修正金额
                var amountCorrected = false
                val correctedMinor = action.correctedAmountMinor
                if (correctedMinor != null &&
                    correctedMinor > 0L &&
                    correctedMinor != target.amountMinor &&
                    ExpenseField.AMOUNT !in target.userLockedFields
                ) {
                    amountCorrected = true
                    val oldStr = MoneyFormatters.formatAmount(target.amountMinor, target.currency)
                    val newStr = MoneyFormatters.formatAmount(correctedMinor, target.currency)
                    val deltaNote = action.amountCorrectionReason.ifBlank { "实付修正（原订单 $oldStr）" }
                    val mergedNote = appendNote(updated.note, "$deltaNote：$oldStr → $newStr")
                    updated = updated.copy(
                        amountMinor = correctedMinor,
                        note = if (ExpenseField.NOTE in target.userLockedFields) updated.note else mergedNote
                    )
                } else if (action.noteAppend.isNotBlank() && ExpenseField.NOTE !in target.userLockedFields) {
                    updated = updated.copy(note = appendNote(updated.note, action.noteAppend))
                }

                store.updateExpense(updated)
                val evidenceId = store.insertEvidence(
                    TransactionEvidence(
                        expenseId = target.id,
                        transactionType = target.transactionType,
                        sourceType = input.sourceType,
                        sourceAppPackage = input.packageName,
                        sourceAppName = appName,
                        eventFingerprint = fingerprint,
                        amountMinor = updated.amountMinor,
                        currency = target.currency,
                        merchant = action.merchant.ifBlank { target.merchant },
                        categoryPrimary = updated.categoryPrimary,
                        categorySecondary = updated.categorySecondary,
                        items = sanitizeItems(action.items),
                        purchasePlatform = action.purchasePlatform,
                        fundingAccount = action.paymentMethod,
                        orderNo = action.orderNo,
                        occurredAt = input.postTime,
                        receivedAt = now,
                        matchStatus = EvidenceMatchStatus.MATCHED,
                        aiReason = action.reason,
                        recognizerTag = tag
                    )
                )

                // 分级克制提醒：修正了实付金额 -> 立即提醒 1 次；在 2 分钟合并窗内 -> 窗口到期提醒 1 次；超窗仅补卡号 -> 静默
                if (amountCorrected) {
                    val newStr = MoneyFormatters.formatAmount(updated.amountMinor, updated.currency)
                    val oldStr = MoneyFormatters.formatAmount(target.amountMinor, target.currency)
                    reminderScheduler.notifyImmediateUpdate(
                        expenseId = target.id,
                        title = "已修正实付：${updated.merchant} $newStr",
                        detail = "原订单 $oldStr · ${action.amountCorrectionReason.ifBlank { "已按实扣金额更新" }}"
                    )
                } else if (now <= updated.matchWindowExpiresAt && !updated.editedByUser && !updated.reminderHandled) {
                    val remainingDelay = (updated.matchWindowExpiresAt - now).coerceAtLeast(1_000L)
                    reminderScheduler.scheduleReminder(target.id, remainingDelay)
                }

                PipelineOutcome.MatchedExisting(target.id, evidenceId, action.reason)
            }

            is AgentTerminalAction.ApplyRefund -> {
                val target = action.targetExpenseId?.let { store.getExpenseById(it) }
                if (target != null && !target.isRefunded && target.transactionType == TransactionType.EXPENSE) {
                    val refundMinor = action.refundAmountMinor
                    val isFullReversal = refundMinor >= target.amountMinor
                    val origStr = MoneyFormatters.formatAmount(target.amountMinor, target.currency)
                    val refundStr = MoneyFormatters.formatAmount(refundMinor, target.currency)

                    val updated = if (isFullReversal) {
                        target.copy(
                            isRefunded = true,
                            refundedAmountMinor = target.refundedAmountMinor + target.amountMinor,
                            note = appendNote(target.note, "已全额退款冲销（原实付 $origStr）"),
                            updatedAt = now,
                            reminderHandled = true
                        )
                    } else {
                        val netMinor = (target.amountMinor - refundMinor).coerceAtLeast(1L)
                        target.copy(
                            amountMinor = netMinor,
                            refundedAmountMinor = target.refundedAmountMinor + refundMinor,
                            note = appendNote(target.note, "已部分退款 $refundStr（原实付 $origStr）"),
                            updatedAt = now
                        )
                    }

                    store.updateExpense(updated)
                    reminderScheduler.cancelReminder(target.id)
                    val evidenceId = store.insertEvidence(
                        TransactionEvidence(
                            expenseId = target.id,
                            transactionType = TransactionType.INCOME,
                            sourceType = input.sourceType,
                            sourceAppPackage = input.packageName,
                            sourceAppName = appName,
                            eventFingerprint = fingerprint,
                            amountMinor = refundMinor,
                            currency = action.currency,
                            merchant = action.merchant.ifBlank { target.merchant },
                            categoryPrimary = "退款",
                            categorySecondary = "",
                            fundingAccount = action.paymentMethod,
                            orderNo = action.orderNo,
                            occurredAt = input.postTime,
                            receivedAt = now,
                            matchStatus = EvidenceMatchStatus.MATCHED,
                            aiReason = action.reason,
                            recognizerTag = tag
                        )
                    )
                    // 退款冲销/抵扣后立即提醒 1 次方便核对
                    val notifTitle = if (isFullReversal) {
                        "已全额冲销：${updated.merchant} $refundStr"
                    } else {
                        val netStr = MoneyFormatters.formatAmount(updated.amountMinor, updated.currency)
                        "已抵扣部分退款：${updated.merchant} 现净额 $netStr"
                    }
                    reminderScheduler.notifyImmediateUpdate(
                        expenseId = target.id,
                        title = notifTitle,
                        detail = action.reason
                    )
                    PipelineOutcome.RefundApplied(target.id, evidenceId, isFullReversal, action.reason)
                } else {
                    // 30 天内查无原单 -> 降级记为一笔「退款」收入
                    val evidence = TransactionEvidence(
                        expenseId = null,
                        transactionType = TransactionType.INCOME,
                        sourceType = input.sourceType,
                        sourceAppPackage = input.packageName,
                        sourceAppName = appName,
                        eventFingerprint = fingerprint,
                        amountMinor = action.refundAmountMinor,
                        currency = action.currency,
                        merchant = action.merchant.ifBlank { appName },
                        categoryPrimary = "退款",
                        categorySecondary = "购物退款",
                        fundingAccount = action.paymentMethod,
                        orderNo = action.orderNo,
                        occurredAt = input.postTime,
                        receivedAt = now,
                        matchStatus = EvidenceMatchStatus.CREATED_NEW,
                        recognizerTag = tag
                    )
                    val created = createNewExpenseWithEvidence(
                        evidence = evidence,
                        reason = "未找到对应原单，已记为退款收入",
                        now = now,
                        settings = settings,
                        initialNote = action.reason
                    )
                    val refundStr = MoneyFormatters.formatAmount(action.refundAmountMinor, action.currency)
                    reminderScheduler.notifyImmediateUpdate(
                        expenseId = created.expenseId,
                        title = "已记录退款收入：${evidence.merchant} +$refundStr",
                        detail = "近 30 天未找到匹配原消费账单"
                    )
                    PipelineOutcome.RefundApplied(created.expenseId, created.evidenceId, false, "已降级记为退款收入")
                }
            }

            is AgentTerminalAction.DeferToUser -> {
                val validCandidateIds = if (action.candidateExpenseIds.isNotEmpty()) {
                    store.getExpensesByIds(action.candidateExpenseIds).filter { !it.isRefunded }.map { it.id }
                } else emptyList()
                val evidenceId = store.insertEvidence(
                    TransactionEvidence(
                        expenseId = null,
                        transactionType = action.transactionType,
                        sourceType = input.sourceType,
                        sourceAppPackage = input.packageName,
                        sourceAppName = appName,
                        eventFingerprint = fingerprint,
                        amountMinor = action.suggestedAmountMinor,
                        currency = action.currency,
                        merchant = action.merchant.ifBlank { appName },
                        categoryPrimary = action.categoryPrimary,
                        categorySecondary = action.categorySecondary,
                        items = sanitizeItems(action.items),
                        purchasePlatform = action.purchasePlatform,
                        fundingAccount = action.paymentMethod,
                        orderNo = action.orderNo,
                        occurredAt = input.postTime,
                        receivedAt = now,
                        matchStatus = EvidenceMatchStatus.PENDING_REVIEW,
                        candidateExpenseIds = validCandidateIds,
                        aiReason = action.reason,
                        recognizerTag = tag
                    )
                )
                PipelineOutcome.PendingReview(evidenceId, validCandidateIds, action.reason)
            }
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
        initialNote: String = ""
    ): PipelineOutcome.CreatedNew {
        val expenseId = store.insertExpense(
            Expense(
                transactionType = evidence.transactionType,
                amountMinor = evidence.amountMinor,
                currency = evidence.currency,
                merchant = evidence.merchant.ifBlank { evidence.sourceAppName.ifBlank { evidence.categoryPrimary.ifBlank { "未知商户" } } },
                categoryPrimary = evidence.categoryPrimary.ifBlank { "其他" },
                categorySecondary = evidence.categorySecondary,
                items = evidence.items,
                purchasePlatform = evidence.purchasePlatform,
                paymentChannel = evidence.paymentChannel,
                fundingAccount = evidence.fundingAccount,
                orderNo = evidence.orderNo,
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
            evidence.copy(
                expenseId = expenseId,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = reason
            )
        )

        // 单条新建账单静默入账，不在此时调度提醒；仅当后续真的发生 MATCH 合并时才在 2 分钟窗口到期时通知用户
        return PipelineOutcome.CreatedNew(expenseId, evidenceId)
    }

    private fun sanitizeItems(items: List<ExpenseItem>): List<ExpenseItem> = items.mapNotNull { item ->
        val name = item.name.trim()
        if (name.isBlank()) null
        else item.copy(
            name = name,
            quantity = item.quantity.coerceAtLeast(1),
            unitPriceMinor = item.unitPriceMinor?.takeIf { it > 0L }
        )
    }

    private suspend fun saveOrUpdateFailed(
        input: RawNotificationInput,
        fingerprint: String,
        errorMessage: String,
        existingFailedItem: FailedNotificationItem?
    ): Long {
        val now = clock()
        return if (existingFailedItem != null) {
            store.updateFailedNotification(
                existingFailedItem.copy(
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
                    errorMessage = errorMessage,
                    failedAt = now,
                    retryCount = 0
                )
            )
        }
    }
}
