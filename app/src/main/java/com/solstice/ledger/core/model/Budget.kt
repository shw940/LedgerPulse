package com.solstice.ledger.core.model

import com.solstice.ledger.core.store.DueExpense
import java.time.LocalDate
import java.time.YearMonth

data class BudgetCategory(val primary: String, val secondary: String = "")

data class BudgetLimits(
    val total: Long? = null,
    val categories: Map<BudgetCategory, Long> = emptyMap()
)

enum class BudgetStatus(val label: String) {
    AVAILABLE("可支配"), FORECAST("预计超支"), OVER("已超支")
}

data class BudgetBalance(val limit: Long, val spent: Long, val reserved: Long) {
    val remaining = limit - spent - reserved
    val status = when {
        spent > limit -> BudgetStatus.OVER
        remaining < 0 -> BudgetStatus.FORECAST
        else -> BudgetStatus.AVAILABLE
    }
    val displayAmount = when (status) {
        BudgetStatus.OVER -> spent - limit
        BudgetStatus.FORECAST -> -remaining
        BudgetStatus.AVAILABLE -> remaining
    }
}

data class BudgetSummary(
    val total: BudgetBalance?,
    val categories: Map<BudgetCategory, BudgetBalance>,
    val pending: List<DueExpense>,
    val spent: Long,
    val reserved: Long,
    val daysLeft: Int,
    val daily: Long?
)

fun String.budgetCurrency(): String = if (equals("RMB", ignoreCase = true)) "CNY" else uppercase()

fun budgetSummary(
    month: YearMonth,
    today: LocalDate,
    currency: String,
    limits: BudgetLimits,
    expenses: List<Expense>,
    monthlyPlans: List<DueExpense>
): BudgetSummary {
    val code = currency.budgetCurrency()
    val current = YearMonth.from(today)
    val days = when {
        month < current -> 0
        month == current -> month.lengthOfMonth() - today.dayOfMonth + 1
        else -> month.lengthOfMonth()
    }
    val pending = if (month < current) emptyList() else monthlyPlans
        .filter { it.plan.currency.budgetCurrency() == code }
        .sortedWith(compareBy({ it.date }, { it.plan.startMinute }))

    val paid = mutableMapOf<BudgetCategory, Long>()
    val held = mutableMapOf<BudgetCategory, Long>()
    fun accumulate(into: MutableMap<BudgetCategory, Long>, primary: String, secondary: String, amount: Long) {
        if (limits.categories.isEmpty()) return
        val (p, s) = CategoryTaxonomy.recognizedCategory(primary, secondary, TransactionType.EXPENSE) ?: return
        fun add(key: BudgetCategory) {
            if (key in limits.categories) into[key] = (into[key] ?: 0L) + amount
        }
        add(BudgetCategory(p))
        if (s.isNotEmpty()) add(BudgetCategory(p, s))
    }

    // 总额按账单和期次分别累加，不能对有重叠的父子分类求和。
    val (start, end) = LedgerTimeFormatters.monthRangeMillis(month)
    var spent = 0L
    for (bill in expenses) {
        if (bill.occurredAt !in start until end || bill.isRefunded ||
            bill.transactionType != TransactionType.EXPENSE || bill.currency.budgetCurrency() != code) continue
        spent += bill.amountMinor
        accumulate(paid, bill.categoryPrimary, bill.categorySecondary, bill.amountMinor)
    }
    var reserved = 0L
    for ((plan, _) in pending) {
        reserved += plan.amount
        accumulate(held, plan.category, plan.secondary, plan.amount)
    }
    val total = limits.total?.let { BudgetBalance(it, spent, reserved) }
    val categories = limits.categories.mapValues { (key, limit) ->
        BudgetBalance(limit, paid[key] ?: 0, held[key] ?: 0)
    }
    val daily = if (total == null || days == 0) null else {
        val amount = total.remaining.coerceAtLeast(0) / days
        if (code == "JPY") amount / 100 * 100 else amount
    }
    return BudgetSummary(total, categories, pending, spent, reserved, days, daily)
}
