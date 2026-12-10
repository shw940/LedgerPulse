package com.solstice.ledger.domain.matching

import com.solstice.ledger.data.repository.LedgerStore
import com.solstice.ledger.domain.model.CandidateExpenseContext
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.TransactionEvidence

/**
 * 本地候选账单筛选器：
 * 1. 同币种 + 同金额 + 距账单首条凭证创建时间 2 分钟以内（nowMillis <= matchWindowExpiresAt）；
 * 2. 若存在可靠交易订单号（orderNo 非空），额外按订单号精确匹配（不受 2 分钟时间窗限制）；
 * 3. 为每笔候选账单补充已关联的 sourceApps / sourcePackages / orderNos，辅助 AI 防止同源连买误合并。
 */
class CandidateExpenseFinder(private val store: LedgerStore) {

    suspend fun findCandidates(
        newEvidence: TransactionEvidence,
        nowMillis: Long
    ): List<CandidateExpenseContext> {
        val byId = linkedMapOf<Long, Expense>()

        // 条件 1：可靠交易订单号精确匹配（不受 2 分钟限制，且收支类型一致）
        if (newEvidence.orderNo.isNotBlank()) {
            store.findExpensesByOrderNo(newEvidence.orderNo)
                .filter {
                    it.transactionType == newEvidence.transactionType &&
                        it.currency == newEvidence.currency &&
                        it.amountMinor == newEvidence.amountMinor
                }
                .forEach { byId[it.id] = it }
        }

        // 条件 2：同收支类型 + 同币种 + 同金额 + 2 分钟自动合并窗口内
        store.findActiveWindowCandidates(
            currency = newEvidence.currency,
            amountMinor = newEvidence.amountMinor,
            nowMillis = nowMillis
        )
            .filter { it.transactionType == newEvidence.transactionType }
            .forEach { byId.putIfAbsent(it.id, it) }

        if (byId.isEmpty()) return emptyList()

        return byId.values.map { expense ->
            val evidences = store.getEvidencesForExpense(expense.id)
            CandidateExpenseContext(
                expense = expense,
                existingSourceApps = evidences.map { it.sourceAppName }.filter { it.isNotBlank() }.distinct(),
                existingSourcePackages = evidences.map { it.sourceAppPackage }.filter { it.isNotBlank() }.distinct(),
                existingOrderNos = evidences.map { it.orderNo }.filter { it.isNotBlank() }.distinct()
            )
        }
    }
}
