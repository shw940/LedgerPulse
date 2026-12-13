package com.solstice.ledger.feature.home

import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.budgetCurrency
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.DueExpense
import java.time.LocalDate
import java.time.LocalDateTime

internal enum class FixedMark(val label: String) {
    DUE("待确认"), UPCOMING("未到期"), POSTED("已入账")
}

internal data class CalendarDay(
    val heat: Int = 0,
    val hasBill: Boolean = false,
    val fixed: FixedMark? = null
)

internal fun calendarDays(
    byDay: Map<LocalDate, List<Expense>>,
    currency: String,
    posted: Set<Long>,
    pending: List<DueExpense>,
    now: LocalDateTime
): Map<LocalDate, CalendarDay> {
    val spending = byDay.mapValues { (_, bills) ->
        bills.sumOf { bill ->
            if (bill.transactionType == TransactionType.EXPENSE && bill.currency.budgetCurrency() == currency && !bill.isRefunded)
                bill.amountMinor else 0L
        }
    }
    // 只用有支出的日期计算下中位数，避免单笔大额支出冲淡整月的颜色。
    val amounts = spending.values.filter { it > 0L }.sorted()
    val typical = if (amounts.isEmpty()) 1L else amounts[(amounts.size - 1) / 2]
    val plans = pending.groupBy { it.date }
    return (byDay.keys + plans.keys).associateWith { date ->
        val bills = byDay[date].orEmpty()
        val due = plans[date].orEmpty()
        val mark = when {
            due.any { it.isDue(now) } -> FixedMark.DUE
            due.isNotEmpty() -> FixedMark.UPCOMING
            bills.any { it.id in posted && !it.isRefunded } -> FixedMark.POSTED
            else -> null
        }
        val ratio = (spending[date] ?: 0L).toDouble() / typical
        val level = when {
            ratio <= 0 -> 0
            ratio < 0.5 -> 1
            ratio <= 1 -> 2
            ratio <= 2 -> 3
            else -> 4
        }
        CalendarDay(level, bills.any { !it.isRefunded }, mark)
    }
}
