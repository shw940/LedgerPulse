package com.solstice.ledger.core.ledger

import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import com.solstice.ledger.core.store.MemoryLearner

/**
 * 账单管理模块：
 * - 修改账单（自动记录 userLockedFields 锁定人工编辑，并静默取消未发出的 2 分钟提醒）
 * - 删除账单（级联删除凭证并取消提醒）
 * - 待确认凭证处理（合并到候选账单 / 新建独立账单 / 忽略）
 * - 手动合并两笔账单（按字段特异性补全，迁移所有凭证并移除来源账单）
 */
class ExpenseManager(
    private val store: LedgerStore,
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
        itemSummary: String? = null,
        fundingAccount: String? = null,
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

        // 未提交的字段沿用事务中读到的值，避免把隐藏字段清空或标记为人工修改。
        val summary = if (current.legacyItems.isEmpty()) itemSummary?.trim() ?: current.itemSummary else current.itemSummary
        val method = fundingAccount?.trim()
        val methodChanged = method != null && method != current.paymentMethodDisplay().trim()

        val locked = current.userLockedFields.toMutableSet()
        if (amountMinor != current.amountMinor) locked.add(ExpenseField.AMOUNT)
        if (merchant.trim() != current.merchant) locked.add(ExpenseField.MERCHANT)
        if (normPrimary != current.categoryPrimary || normSecondary != current.categorySecondary) {
            locked.add(ExpenseField.CATEGORY)
        }
        if (summary != current.itemSummary) locked.add(ExpenseField.ITEM_SUMMARY)
        if (methodChanged) locked.add(ExpenseField.FUNDING_ACCOUNT)
        if (note.trim() != current.note) locked.add(ExpenseField.NOTE)
        if (occurredAt != current.occurredAt) locked.add(ExpenseField.OCCURRED_AT)

        val updated = current.copy(
            transactionType = targetType,
            amountMinor = amountMinor,
            currency = targetCurrency,
            merchant = merchant.trim().ifBlank { normPrimary },
            categoryPrimary = normPrimary,
            categorySecondary = normSecondary,
            itemSummary = summary,
            paymentChannel = if (methodChanged) "" else current.paymentChannel,
            fundingAccount = if (methodChanged) method.orEmpty() else current.fundingAccount,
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

    suspend fun resolvePendingMerge(
        evidenceId: Long,
        targetExpenseId: Long,
        confirmedAmount: Long? = null,
        expected: Expense? = null
    ): Expense? {
        var appliedRefund = false
        val merged = store.runInTransaction {
            val pending = getPendingEvidence(evidenceId) ?: return@runInTransaction null
            val current = store.getExpenseById(targetExpenseId) ?: return@runInTransaction null
            if (current.isRefunded || current.transactionType != TransactionType.EXPENSE ||
                current.currency != pending.currency || expected != null && expected != current
            ) return@runInTransaction null
            val now = clock()
            val isRefundEvidence = pending.transactionType == TransactionType.INCOME && pending.categoryPrimary == "退款"
            if (isRefundEvidence) {
                if (confirmedAmount != null) return@runInTransaction null
                if (current.currency != pending.currency || pending.amountMinor <= 0L || pending.amountMinor > current.amountMinor) {
                    return@runInTransaction null
                }
                val full = pending.amountMinor == current.amountMinor
                val formatted = MoneyFormatters.formatAmount(pending.amountMinor, pending.currency)
                val description = if (full) "已全额退款冲销 $formatted" else "已部分退款 $formatted"
                val updatedNote = if (ExpenseField.NOTE in current.userLockedFields) {
                    current.note
                } else {
                    listOf(current.note.trim(), description).filter { it.isNotBlank() }.distinct().joinToString("；")
                }
                val updated = current.copy(
                    amountMinor = if (full) current.amountMinor else current.amountMinor - pending.amountMinor,
                    isRefunded = full,
                    refundedAmountMinor = current.refundedAmountMinor + pending.amountMinor,
                    note = updatedNote,
                    updatedAt = now,
                    reminderHandled = full || current.reminderHandled
                )
                store.updateExpense(updated)
                store.updateEvidence(
                    pending.copy(
                        expenseId = targetExpenseId,
                        matchStatus = EvidenceMatchStatus.MATCHED,
                        candidateExpenseIds = emptyList(),
                        aiReason = "用户确认退款归属并抵扣原账单"
                    )
                )
                appliedRefund = true
                return@runInTransaction updated
            }
            if (pending.transactionType != TransactionType.EXPENSE || (confirmedAmount != null && confirmedAmount <= 0L)) {
                return@runInTransaction null
            }
            val mergedFields = ExpenseFieldReconciler.mergeEvidenceIntoExpense(current, pending, now)
            val updated = if (confirmedAmount == null) mergedFields else mergedFields.copy(
                amountMinor = confirmedAmount,
                editedByUser = true,
                userLockedFields = mergedFields.userLockedFields + ExpenseField.AMOUNT
            )
            store.updateExpense(updated)
            store.updateEvidence(
                pending.copy(
                    expenseId = targetExpenseId,
                    matchStatus = EvidenceMatchStatus.MATCHED,
                    candidateExpenseIds = emptyList(),
                    aiReason = if (confirmedAmount == null) "用户确认合并到候选账单"
                        else "手动确认实付 ${MoneyFormatters.formatAmount(confirmedAmount, current.currency)}"
                )
            )
            memoryLearner.learnFromMerge(
                canonicalExpense = updated,
                aliasCandidates = listOf(pending.merchant, current.merchant),
                paymentMethod = pending.paymentMethodDisplay()
            )
            updated
        } ?: return null
        if (appliedRefund) reminderScheduler.cancelReminder(targetExpenseId)
        return merged
    }

    /**
     * 待确认箱操作 2：用户确认该 UNCERTAIN 凭证是一笔独立新账单。
     */
    suspend fun resolvePendingCreateNew(evidenceId: Long): Long? = store.runInTransaction {
        val evidence = getPendingEvidence(evidenceId) ?: return@runInTransaction null
        if (evidence.transactionType != TransactionType.EXPENSE) return@runInTransaction null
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
                itemSummary = evidence.itemSummary,
                legacyItems = evidence.legacyItems,
                purchasePlatform = evidence.purchasePlatform,
                paymentChannel = evidence.paymentChannel,
                fundingAccount = evidence.fundingAccount,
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

    suspend fun mergeTwoExpenses(sourceExpenseId: Long, targetExpenseId: Long): Expense? {
        if (sourceExpenseId == targetExpenseId) return null
        val merged = store.runInTransaction {
            val source = store.getExpenseById(sourceExpenseId) ?: return@runInTransaction null
            val target = store.getExpenseById(targetExpenseId) ?: return@runInTransaction null
            if (source.isRefunded || target.isRefunded) return@runInTransaction null
            val sourceEvidences = store.getEvidencesForExpense(sourceExpenseId)
            val now = clock()
            val mergedFields = ExpenseFieldReconciler.mergeExpenseIntoExpense(target, source, now)
            val updated = sourceEvidences.fold(mergedFields) { expense, evidence ->
                ExpenseFieldReconciler.mergeEvidenceIntoExpense(expense, evidence, now)
            }
            store.updateExpense(updated)
            store.reassignEvidences(sourceExpenseId, targetExpenseId)
            store.deleteExpense(sourceExpenseId)
            memoryLearner.learnFromMerge(
                canonicalExpense = updated,
                aliasCandidates = listOf(source.merchant, target.merchant) + sourceEvidences.map { it.merchant },
                paymentMethod = updated.paymentMethodDisplay()
            )
            updated
        } ?: return null
        reminderScheduler.cancelReminder(sourceExpenseId)
        return merged
    }
}
