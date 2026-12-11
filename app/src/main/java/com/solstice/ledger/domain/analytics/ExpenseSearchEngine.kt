package com.solstice.ledger.domain.analytics

import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.LedgerTimeFormatters
import com.solstice.ledger.domain.model.TransactionType
import java.time.YearMonth

enum class ExpenseSortOrder(val label: String) {
    TIME_DESC("最新优先"),
    AMOUNT_DESC("金额降序"),
    AMOUNT_ASC("金额升序")
}

data class ExpenseSearchFilter(
    val query: String = "",
    val transactionType: TransactionType? = null,
    val categoryPrimary: String? = null,
    val purchasePlatform: String? = null,
    val paymentMethod: String? = null,
    val paymentChannel: String? = null,
    val fundingAccount: String? = null,
    val onlyCurrentMonth: Boolean = false,
    val sortOrder: ExpenseSortOrder = ExpenseSortOrder.TIME_DESC
) {
    val hasActiveFilters: Boolean
        get() = query.isNotBlank() ||
            transactionType != null ||
            categoryPrimary != null ||
            purchasePlatform != null ||
            paymentMethod != null ||
            paymentChannel != null ||
            fundingAccount != null ||
            onlyCurrentMonth ||
            sortOrder != ExpenseSortOrder.TIME_DESC
}

data class ExpenseSearchResult(
    val expenses: List<Expense>,
    val expenseTotalByCurrency: Map<String, Long>,
    val incomeTotalByCurrency: Map<String, Long>
)

/**
 * 账单搜索与多维筛选引擎：
 * - 关键词同时匹配商户名、一/二级分类、商品数组名称（items[].name）、支付渠道、资金账户、备注与订单号；
 * - 支持全历史或仅本月范围，以及分类/渠道/账户交叉筛选与时间/金额排序。
 */
object ExpenseSearchEngine {

    fun search(
        allExpenses: List<Expense>,
        filter: ExpenseSearchFilter,
        currentMonth: YearMonth = YearMonth.now()
    ): ExpenseSearchResult {
        val (monthStart, monthEnd) = LedgerTimeFormatters.monthRangeMillis(currentMonth)
        val q = filter.query.trim()

        val filtered = allExpenses.filter { exp ->
            if (filter.transactionType != null && exp.transactionType != filter.transactionType) return@filter false
            if (filter.onlyCurrentMonth && exp.occurredAt !in monthStart until monthEnd) return@filter false
            if (filter.categoryPrimary != null && exp.categoryPrimary != filter.categoryPrimary) return@filter false
            if (filter.purchasePlatform != null && exp.purchasePlatform != filter.purchasePlatform) return@filter false
            if (filter.paymentMethod != null && exp.paymentMethodDisplay() != filter.paymentMethod) return@filter false
            if (filter.paymentChannel != null && exp.paymentChannel != filter.paymentChannel) return@filter false
            if (filter.fundingAccount != null && exp.fundingAccount != filter.fundingAccount) return@filter false

            if (q.isNotBlank()) {
                val hitsMerchant = exp.merchant.contains(q, ignoreCase = true)
                val hitsCategory = exp.categoryPrimary.contains(q, ignoreCase = true) ||
                    exp.categorySecondary.contains(q, ignoreCase = true)
                val hitsItem = exp.items.any { it.name.contains(q, ignoreCase = true) }
                val hitsPlatform = exp.purchasePlatform.contains(q, ignoreCase = true)
                val hitsChannel = exp.paymentChannel.contains(q, ignoreCase = true)
                val hitsAccount = exp.fundingAccount.contains(q, ignoreCase = true)
                val hitsNote = exp.note.contains(q, ignoreCase = true)
                val hitsOrderNo = exp.orderNo.contains(q, ignoreCase = true)
                if (!(hitsMerchant || hitsCategory || hitsItem || hitsPlatform || hitsChannel || hitsAccount || hitsNote || hitsOrderNo)) {
                    return@filter false
                }
            }
            true
        }

        val sorted = when (filter.sortOrder) {
            ExpenseSortOrder.TIME_DESC -> filtered.sortedWith(compareByDescending<Expense> { it.occurredAt }.thenByDescending { it.id })
            ExpenseSortOrder.AMOUNT_DESC -> filtered.sortedWith(compareByDescending<Expense> { it.amountMinor }.thenByDescending { it.occurredAt })
            ExpenseSortOrder.AMOUNT_ASC -> filtered.sortedWith(compareBy<Expense> { it.amountMinor }.thenByDescending { it.occurredAt })
        }

        val expenseTotals = mutableMapOf<String, Long>()
        val incomeTotals = mutableMapOf<String, Long>()
        for (expense in sorted) {
            val totals = when (expense.transactionType) {
                TransactionType.EXPENSE -> expenseTotals
                TransactionType.INCOME -> incomeTotals
            }
            totals[expense.currency] = totals.getOrDefault(expense.currency, 0L) + expense.amountMinor
        }

        return ExpenseSearchResult(
            expenses = sorted,
            expenseTotalByCurrency = expenseTotals,
            incomeTotalByCurrency = incomeTotals
        )
    }
}
