package com.solstice.ledger.domain.management

import com.solstice.ledger.data.repository.LedgerStore
import com.solstice.ledger.domain.matching.ExpenseFieldReconciler
import com.solstice.ledger.domain.matching.ExpenseReminderScheduler
import com.solstice.ledger.domain.matching.NoOpReminderScheduler
import com.solstice.ledger.domain.memory.MemoryLearner
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.EvidenceMatchStatus
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseField
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.recognition.TransactionRecognizer

/**
 * 账单管理模块：
 * - 修改账单（自动记录 userLockedFields 锁定人工编辑，并静默取消未发出的 2 分钟提醒）
 * - 删除账单（级联删除凭证并取消提醒）
 * - 拆分凭证（解除关联生成独立新账单，并重算原账单未锁定字段）
 * - 待确认凭证处理（合并到候选账单 / 新建独立账单 / 忽略）
 * - 手动合并两笔账单兜底（调 AI 返回合并结果或本地补全，迁移所有凭证并移除来源账单）
 */
class ExpenseManager(
    private val store: LedgerStore,
    private val recognizer: TransactionRecognizer,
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
    ): Expense? {
        val current = store.getExpenseById(expenseId) ?: return null
        val targetType = transactionType ?: current.transactionType
        val targetCurrency = currency?.trim()?.uppercase()?.ifBlank { current.currency } ?: current.currency
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            categoryPrimary,
            categorySecondary,
            type = targetType
        )

        val cleanItems = items.mapNotNull { item ->
            val n = item.name.trim()
            if (n.isBlank()) null
            else item.copy(
                name = n,
                quantity = item.quantity.coerceAtLeast(1),
                unitPriceMinor = item.unitPriceMinor?.takeIf { it > 0L }
            )
        }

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
        // 用户 2 分钟内已手动编辑，静默取消汇总提醒
        reminderScheduler.cancelReminder(expenseId)
        return updated
    }

    suspend fun deleteExpense(expenseId: Long) {
        reminderScheduler.cancelReminder(expenseId)
        store.deleteExpense(expenseId)
    }

    /**
     * 将某条已关联凭证从原账单中拆出，恢复为独立新账单，并重算原账单未锁定字段。
     * 仅当原账单关联凭证数 ≥ 2 时允许拆分。
     */
    suspend fun splitEvidenceToNewExpense(evidenceId: Long): Long? {
        val evidence = store.getEvidenceById(evidenceId) ?: return null
        val originalExpenseId = evidence.expenseId ?: return null
        val originalExpense = store.getExpenseById(originalExpenseId) ?: return null
        val allEvidences = store.getEvidencesForExpense(originalExpenseId)
        if (allEvidences.size < 2) return null

        val now = clock()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            evidence.categoryPrimary.ifBlank { originalExpense.categoryPrimary },
            evidence.categorySecondary.ifBlank { originalExpense.categorySecondary },
            type = evidence.transactionType
        )

        // 1. 为被拆出的凭证创建独立新账单
        val newExpenseId = store.insertExpense(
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

        // 2. 更新该凭证的外键归属
        store.updateEvidence(
            evidence.copy(
                expenseId = newExpenseId,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = "用户手动从原账单拆分独立"
            )
        )

        // 3. 基于剩余凭证重算原账单的未锁定字段
        val remaining = allEvidences.filter { it.id != evidenceId }
        val recomputed = ExpenseFieldReconciler.recomputeFromEvidences(
            target = originalExpense,
            remainingEvidences = remaining,
            nowMillis = now
        )
        store.updateExpense(recomputed)
        return newExpenseId
    }

    /**
     * 待确认箱操作 1：用户确认将 UNCERTAIN 凭证合并到候选账单（优先调 AI 合并，离线降级本地补全）。
     */
    suspend fun resolvePendingMerge(evidenceId: Long, targetExpenseId: Long): Expense? {
        val evidence = store.getEvidenceById(evidenceId) ?: return null
        val target = store.getExpenseById(targetExpenseId) ?: return null
        val existingEvidences = store.getEvidencesForExpense(targetExpenseId)
        val now = clock()

        val mergedPayload = recognizer.mergeIntoExpense(
            target = target,
            targetEvidences = existingEvidences,
            incomingEvidences = listOf(evidence)
        )
        val updated = ExpenseFieldReconciler.applyAiMergedExpense(
            target = target,
            merged = mergedPayload,
            nowMillis = now
        )
        store.updateExpense(updated)
        store.updateEvidence(
            evidence.copy(
                expenseId = targetExpenseId,
                matchStatus = EvidenceMatchStatus.MATCHED,
                candidateExpenseIds = emptyList(),
                aiReason = "用户确认合并到候选账单"
            )
        )
        memoryLearner.learnFromMerge(
            canonicalExpense = updated,
            aliasCandidates = listOf(evidence.merchant, target.merchant),
            paymentMethod = evidence.fundingAccount.ifBlank { evidence.paymentChannel }
        )
        return updated
    }

    /**
     * 待确认箱操作 2：用户确认该 UNCERTAIN 凭证是一笔独立新账单。
     */
    suspend fun resolvePendingCreateNew(evidenceId: Long): Long? {
        val evidence = store.getEvidenceById(evidenceId) ?: return null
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
        return expenseId
    }

    /**
     * 待确认箱操作 3：忽略/丢弃该凭证。
     */
    suspend fun resolvePendingIgnore(evidenceId: Long) {
        val evidence = store.getEvidenceById(evidenceId) ?: return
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
     * 将 sourceExpenseId 的全部凭证迁移到 targetExpenseId，由 AI/本地补全目标账单未锁定字段并删除来源账单。
     */
    suspend fun mergeTwoExpenses(sourceExpenseId: Long, targetExpenseId: Long): Expense? {
        if (sourceExpenseId == targetExpenseId) return null
        store.getExpenseById(sourceExpenseId) ?: return null
        val target = store.getExpenseById(targetExpenseId) ?: return null
        val targetEvidences = store.getEvidencesForExpense(targetExpenseId)
        val sourceEvidences = store.getEvidencesForExpense(sourceExpenseId)
        val now = clock()

        val mergedPayload = recognizer.mergeIntoExpense(
            target = target,
            targetEvidences = targetEvidences,
            incomingEvidences = sourceEvidences
        )
        val updated = ExpenseFieldReconciler.applyAiMergedExpense(
            target = target,
            merged = mergedPayload,
            nowMillis = now
        )

        store.updateExpense(updated)
        store.reassignEvidences(sourceExpenseId, targetExpenseId)
        reminderScheduler.cancelReminder(sourceExpenseId)
        store.deleteExpense(sourceExpenseId)
        memoryLearner.learnFromMerge(
            canonicalExpense = updated,
            aliasCandidates = sourceEvidences.map { it.merchant },
            paymentMethod = updated.paymentMethodDisplay()
        )
        return updated
    }
}
