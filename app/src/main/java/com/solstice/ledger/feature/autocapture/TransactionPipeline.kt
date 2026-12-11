package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.apps.AppCatalog
import com.solstice.ledger.core.ledger.ExpenseFieldReconciler
import com.solstice.ledger.core.ledger.ExpenseReminderScheduler
import com.solstice.ledger.core.ledger.NoOpReminderScheduler
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.MergedExpensePayload
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.PipelineOutcome
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 记账核心交易处理管线：
 * - 系统通知通过 DeepSeek Agent 串行处理，在同一互斥锁内完成查库、决策及落库；
 * - 正常识别后仅保存纯结构化凭证，零原文；
 * - AI 联网失败时暂存至 failed_notifications 队列供用户手动点击重新上传，成功后立即物理删除原文；
 * - 主动截图（VLM）不走 MATCH，用户确认后直接作为新账单入账。
 */
class TransactionPipeline(
    private val store: LedgerStore,
    private val agent: DeepSeekAccountingAgent,
    private val settingsProvider: () -> AiSettings,
    private val reminderScheduler: ExpenseReminderScheduler = NoOpReminderScheduler,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val deduplicator = NotificationDeduplicator(store)
    private val dedupMutex = Mutex()
    private val matchMutex = Mutex()

    /**
     * 处理一条实时系统通知。预过滤后串行去重，再由 DeepSeek Agent 在互斥锁内查库、决策及落库。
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

        return runDeepSeekAgentFlow(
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
        val item = store.getFailedNotificationById(failedItemId)
            ?: return PipelineOutcome.FilteredOut("失败记录不存在或已被处理")

        val input = RawNotificationInput(
            packageName = item.packageName,
            appName = item.appName,
            notificationKey = item.notificationKey,
            postTime = item.postTime,
            title = item.title,
            body = item.body,
            sourceType = item.sourceType
        )

        return runDeepSeekAgentFlow(
            input = input,
            fingerprint = item.eventFingerprint,
            failedItemId = failedItemId
        )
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
    ): Long = store.runInTransaction {
        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            categoryPrimary,
            categorySecondary,
            type = transactionType
        )
        val cleanMerchant = merchant.trim().ifBlank { normPrimary }
        val cleanItems = ExpenseItemCodec.sanitize(items)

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
        expenseId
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
    ): Long = store.runInTransaction {
        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            categoryPrimary,
            categorySecondary,
            type = transactionType
        )
        val cleanMerchant = merchant.trim().ifBlank { note.trim().ifBlank { normPrimary } }
        val cleanItems = ExpenseItemCodec.sanitize(items)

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
        expenseId
    }

    /**
     * DeepSeek 自主记账 Agent 端到端闭环（串行加锁防并发竞态 + 本地硬护栏校验落库）：
     * - 覆盖常规建单、跨应用合并、延迟银行短信（2小时）补卡/差额修正实付、30天退款净额抵扣、内部转账静默忽略与不确定待确认。
     */
    private suspend fun runDeepSeekAgentFlow(
        input: RawNotificationInput,
        fingerprint: String,
        failedItemId: Long?
    ): PipelineOutcome = matchMutex.withLock {
        val now = clock()
        val settings = settingsProvider()
        val appName = AppCatalog.displayNameFor(input.packageName, input.appName)
        val referenceTime = if (failedItemId != null) input.postTime else now

        val decisionResult = try {
            agent.decide(input = input, referenceTimeMillis = referenceTime)
        } catch (e: Exception) {
            return@withLock saveOrUpdateFailed(input, fingerprint, e.message ?: "DeepSeek Agent 调用失败", failedItemId)
        }

        val tag = decisionResult.recognizerTag
        var remindAfterCommit: (() -> Unit)? = null
        val outcome = commitNotification(failedItemId) {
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
                        items = ExpenseItemCodec.sanitize(action.items),
                        purchasePlatform = action.purchasePlatform,
                        fundingAccount = action.paymentMethod,
                        orderNo = action.orderNo,
                        occurredAt = action.occurredAtMillis ?: input.postTime,
                        receivedAt = now,
                        matchStatus = EvidenceMatchStatus.CREATED_NEW,
                        recognizerTag = tag
                    )
                    createNewExpenseWithEvidence(
                        evidence = evidence,
                        reason = action.reason,
                        now = now,
                        settings = settings,
                        initialNote = action.note
                    )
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
                                items = ExpenseItemCodec.sanitize(action.items),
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
                        return@commitNotification PipelineOutcome.PendingReview(evidenceId, emptyList(), "目标账单已不存在")
                    }

                    val mergedPayload = MergedExpensePayload(
                        merchant = action.merchant,
                        categoryPrimary = action.categoryPrimary,
                        categorySecondary = action.categorySecondary,
                        items = ExpenseItemCodec.sanitize(action.items),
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
                            items = ExpenseItemCodec.sanitize(action.items),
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
                        remindAfterCommit = {
                            reminderScheduler.notifyImmediateUpdate(
                                expenseId = target.id,
                                title = "已修正实付：${updated.merchant} $newStr",
                                detail = "原订单 $oldStr · ${action.amountCorrectionReason.ifBlank { "已按实扣金额更新" }}"
                            )
                        }
                    } else if (now <= updated.matchWindowExpiresAt && !updated.editedByUser && !updated.reminderHandled) {
                        val remainingDelay = (updated.matchWindowExpiresAt - now).coerceAtLeast(1_000L)
                        remindAfterCommit = { reminderScheduler.scheduleReminder(target.id, remainingDelay) }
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
                        remindAfterCommit = {
                            reminderScheduler.cancelReminder(target.id)
                            reminderScheduler.notifyImmediateUpdate(
                                expenseId = target.id,
                                title = notifTitle,
                                detail = action.reason
                            )
                        }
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
                        remindAfterCommit = {
                            reminderScheduler.notifyImmediateUpdate(
                                expenseId = created.expenseId,
                                title = "已记录退款收入：${evidence.merchant} +$refundStr",
                                detail = "近 30 天未找到匹配原消费账单"
                            )
                        }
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
                            items = ExpenseItemCodec.sanitize(action.items),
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
        remindAfterCommit?.invoke()
        outcome
    }

    private fun appendNote(existing: String, addition: String): String {
        val a = existing.trim()
        val b = addition.trim()
        if (b.isBlank()) return a
        if (a.isBlank()) return b
        if (a.contains(b)) return a
        return "$a；$b"
    }

    // 在 commitNotification 事务中同时写入新账单及其首条凭证。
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

    // 重试的存在性检查、账单/凭证写入和失败项清理共享一次提交。网络请求在调用前完成。
    private suspend fun commitNotification(
        failedItemId: Long?,
        write: suspend (FailedNotificationItem?) -> PipelineOutcome
    ): PipelineOutcome = store.runInTransaction {
        val failedItem = failedItemId?.let {
            store.getFailedNotificationById(it) ?: return@runInTransaction PipelineOutcome.FilteredOut("失败记录不存在或已被处理")
        }
        val outcome = write(failedItem)
        if (failedItem != null && outcome !is PipelineOutcome.FailedQueued) {
            store.deleteFailedNotification(failedItem.id)
        }
        outcome
    }

    private suspend fun saveOrUpdateFailed(
        input: RawNotificationInput,
        fingerprint: String,
        errorMessage: String,
        failedItemId: Long?
    ): PipelineOutcome = commitNotification(failedItemId) { existingFailedItem ->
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
