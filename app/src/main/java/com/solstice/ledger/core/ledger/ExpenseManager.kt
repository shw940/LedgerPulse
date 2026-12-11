package com.solstice.ledger.core.ledger

import com.solstice.ledger.core.ai.ExpenseAiAssist
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import com.solstice.ledger.core.store.MemoryLearner

/**
 * 账单管理模块：
 * - 修改账单（自动记录 userLockedFields 锁定人工编辑，并静默取消未发出的 2 分钟提醒）
 * - 删除账单（级联删除凭证并取消提醒）
 * - 待确认凭证处理（合并到候选账单 / 新建独立账单 / 忽略）
 * - 手动合并两笔账单（由 AI 补全字段，迁移所有凭证并移除来源账单）
 */
class ExpenseManager(
    private val store: LedgerStore,
    private val aiAssist: ExpenseAiAssist,
    private val reminderScheduler: ExpenseReminderScheduler = NoOpReminderScheduler,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val memoryLearner = MemoryLearner(store = store, clock = clock)
    /**
     * 手动修改账单：自动计算变更字段并加入 userLockedFields，防止后续自动补全覆盖。
     */
    suspend fun updateExpense(
        expenseId: Long,
        transactionType: TransactionType? = null,
        amountMinor: Long,
        currency: String? = null,
        merchant: String,
        categoryPrimary: String,
        categorySecondary: String = "",
        items: List<ExpenseItem>,
        purchasePlatform: String = "",
        paymentChannel: String = "",
        fundingAccount: String,
        orderNo: String,
        note: String,
        occurredAt: Long
    ): Expense? = store.runInTransaction {
        val current = store.getExpenseById(expenseId) ?: return@runInTransaction null
        val targetType = transactionType ?: current.transactionType
        val targetCurrency = currency?.trim()?.uppercase()?.ifBlank { current.currency } ?: current.currency
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            categoryPrimary,
            categorySecondary,
            type = targetType
        )

        val cleanItems = ExpenseItemCodec.sanitize(items)

        val locked = current.userLockedFields.toMutableSet()
        if (amountMinor != current.amountMinor) locked.add(ExpenseField.AMOUNT)
        if (merchant.trim() != current.merchant) locked.add(ExpenseField.MERCHANT)
        if (normPrimary != current.categoryPrimary || normSecondary != current.categorySecondary) {
            locked.add(ExpenseField.CATEGORY)
        }
        if (cleanItems != current.items) locked.add(ExpenseField.ITEM_SUMMARY)
        if (purchasePlatform.trim() != current.purchasePlatform) locked.add(ExpenseField.PURCHASE_PLATFORM)
        if (paymentChannel.trim() != current.paymentChannel) locked.add(ExpenseField.PAYMENT_CHANNEL)
        if (fundingAccount.trim() != current.fundingAccount) locked.add(ExpenseField.FUNDING_ACCOUNT)
        if (orderNo.trim() != current.orderNo) locked.add(ExpenseField.ORDER_NO)
        if (note.trim() != current.note) locked.add(ExpenseField.NOTE)
        if (occurredAt != current.occurredAt) locked.add(ExpenseField.OCCURRED_AT)

        val updated = current.copy(
            transactionType = targetType,
            amountMinor = amountMinor,
            currency = targetCurrency,
            merchant = merchant.trim().ifBlank { normPrimary },
            categoryPrimary = normPrimary,
            categorySecondary = normSecondary,
            items = cleanItems,
            purchasePlatform = purchasePlatform.trim(),
            paymentChannel = paymentChannel.trim(),
            fundingAccount = fundingAccount.trim(),
            orderNo = orderNo.trim(),
            note = note.trim(),
            occurredAt = occurredAt,
            updatedAt = clock(),
            editedByUser = true,
            reminderHandled = true,
            userLockedFields = locked
        )
        store.updateExpense(updated)
        memoryLearner.learnFromExpenseEdit(before = current, after = updated)
        updated
    }?.also { reminderScheduler.cancelReminder(expenseId) }

    suspend fun deleteExpense(expenseId: Long) {
        store.deleteExpense(expenseId)
        reminderScheduler.cancelReminder(expenseId)
    }

    private suspend fun getPendingEvidence(evidenceId: Long): TransactionEvidence? =
        store.getEvidenceById(evidenceId)?.takeIf { it.matchStatus == EvidenceMatchStatus.PENDING_REVIEW }

    /**
     * 用户确认将待确认凭证合并到候选账单，由 AI 补全字段。
     */
    suspend fun resolvePendingMerge(evidenceId: Long, targetExpenseId: Long): Expense? {
        val evidence = getPendingEvidence(evidenceId) ?: return null
        val target = store.getExpenseById(targetExpenseId) ?: return null
        val mergedPayload = aiAssist.mergeIntoExpense(
            target = target,
            targetEvidences = store.getEvidencesForExpense(targetExpenseId),
            incomingEvidences = listOf(evidence)
        )

        return store.runInTransaction {
            val pending = getPendingEvidence(evidenceId) ?: return@runInTransaction null
            val current = store.getExpenseById(targetExpenseId) ?: return@runInTransaction null
            val updated = ExpenseFieldReconciler.applyAiMergedExpense(current, mergedPayload, clock())
            store.updateExpense(updated)
            store.updateEvidence(
                pending.copy(
                    expenseId = targetExpenseId,
                    matchStatus = EvidenceMatchStatus.MATCHED,
                    candidateExpenseIds = emptyList(),
                    aiReason = "用户确认合并到候选账单"
                )
            )
            memoryLearner.learnFromMerge(
                canonicalExpense = updated,
                aliasCandidates = listOf(pending.merchant, current.merchant),
                paymentMethod = pending.fundingAccount.ifBlank { pending.paymentChannel }
            )
            updated
        }
    }

    /**
     * 待确认箱操作 2：用户确认该 UNCERTAIN 凭证是一笔独立新账单。
     */
    suspend fun resolvePendingCreateNew(evidenceId: Long): Long? = store.runInTransaction {
        val evidence = getPendingEvidence(evidenceId) ?: return@runInTransaction null
        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            evidence.categoryPrimary,
            evidence.categorySecondary,
            type = evidence.transactionType
        )
        val expenseId = store.insertExpense(
            Expense(
                transactionType = evidence.transactionType,
                amountMinor = evidence.amountMinor,
                currency = evidence.currency,
                merchant = evidence.merchant.ifBlank { evidence.sourceAppName.ifBlank { "未知商户" } },
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                items = evidence.items,
                purchasePlatform = evidence.purchasePlatform,
                paymentChannel = evidence.paymentChannel,
                fundingAccount = evidence.fundingAccount,
                orderNo = evidence.orderNo,
                note = "",
                occurredAt = evidence.occurredAt,
                createdAt = now,
                updatedAt = now,
                matchWindowExpiresAt = now - 1L,
                reminderHandled = true,
                editedByUser = true
            )
        )
        store.updateEvidence(
            evidence.copy(
                expenseId = expenseId,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                candidateExpenseIds = emptyList(),
                aiReason = "用户确认创建为独立账单"
            )
        )
        expenseId
    }

    /**
     * 待确认箱操作 3：忽略/丢弃该凭证。
     */
    suspend fun resolvePendingIgnore(evidenceId: Long) = store.runInTransaction {
        val evidence = getPendingEvidence(evidenceId) ?: return@runInTransaction
        store.updateEvidence(
            evidence.copy(
                expenseId = null,
                matchStatus = EvidenceMatchStatus.IGNORED,
                candidateExpenseIds = emptyList(),
                aiReason = "用户手动忽略"
            )
        )
    }

    /**
     * 手动合并两笔账单兜底（例如某条通知超过 2 分钟后才到达被建为新单）：
     * 将 sourceExpenseId 的全部凭证迁移到 targetExpenseId，由 AI 补全目标账单未锁定字段并删除来源账单。
     */
    suspend fun mergeTwoExpenses(sourceExpenseId: Long, targetExpenseId: Long): Expense? {
        if (sourceExpenseId == targetExpenseId) return null
        store.getExpenseById(sourceExpenseId) ?: return null
        val target = store.getExpenseById(targetExpenseId) ?: return null
        val evidences = store.getEvidencesForExpenses(listOf(sourceExpenseId, targetExpenseId))
        val sourceEvidences = evidences[sourceExpenseId].orEmpty()
        val mergedPayload = aiAssist.mergeIntoExpense(
            target = target,
            targetEvidences = evidences[targetExpenseId].orEmpty(),
            incomingEvidences = sourceEvidences
        )

        val merged = store.runInTransaction {
            store.getExpenseById(sourceExpenseId) ?: return@runInTransaction null
            val current = store.getExpenseById(targetExpenseId) ?: return@runInTransaction null
            val updated = ExpenseFieldReconciler.applyAiMergedExpense(current, mergedPayload, clock())
            store.updateExpense(updated)
            store.reassignEvidences(sourceExpenseId, targetExpenseId)
            store.deleteExpense(sourceExpenseId)
            memoryLearner.learnFromMerge(
                canonicalExpense = updated,
                aliasCandidates = sourceEvidences.map { it.merchant },
                paymentMethod = updated.paymentMethodDisplay()
            )
            updated
        } ?: return null
        reminderScheduler.cancelReminder(sourceExpenseId)
        return merged
    }
}
