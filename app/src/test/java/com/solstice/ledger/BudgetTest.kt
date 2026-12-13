package com.solstice.ledger

import com.solstice.ledger.core.model.*
import com.solstice.ledger.core.store.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class BudgetTest {
    private val today = LocalDate.of(2026, 12, 13)
    private val date = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val food = BudgetCategory("餐饮")
    private val delivery = BudgetCategory("餐饮", "外卖")
    private val limits = BudgetLimits(300000, mapOf(food to 200000L, delivery to 70000L))
    private val plan = FixedPlan(1, "订餐", 66000, "CNY", "餐饮", "外卖", today.toEpochDay(), RepeatPeriod.MONTHLY)
    private val bill = Expense(1, amountMinor = 120000, merchant = "餐厅", categoryPrimary = "餐饮",
        categorySecondary = "", occurredAt = date, createdAt = date, updatedAt = date, matchWindowExpiresAt = date)
    private val schedule = FixedSchedule(listOf(plan))
    private fun summary(bills: List<Expense>, fixed: FixedSchedule = schedule) =
        budgetSummary(YearMonth.from(today), today, "CNY", limits, bills, fixed.pending(YearMonth.from(today)))

    @Test fun reservesBothLevelsButOnlyOnceInTotalUntilManuallyLinked() {
        val before = summary(listOf(bill))
        assertEquals(114000L, before.total!!.remaining)
        assertEquals(6000L, before.daily)
        assertEquals(14000L, before.categories.getValue(food).remaining)
        assertEquals(4000L, before.categories.getValue(delivery).remaining)
        val match = bill.copy(id = 2, amountMinor = 66000, categoryPrimary = "交通")
        val bills = listOf(bill, match)
        assertEquals(48000L, summary(bills).total!!.remaining)
        val linked = summary(bills, schedule.copy(decisions = listOf(FixedDecision(1, plan.startDay, 2))))
        assertEquals(114000L, linked.total!!.remaining)
        assertEquals(80000L, linked.categories.getValue(food).remaining)
        assertEquals(70000L, linked.categories.getValue(delivery).remaining)
        assertTrue(linked.pending.isEmpty())
        val skipped = schedule.copy(decisions = listOf(FixedDecision(1, plan.startDay, null)))
        assertEquals(180000L, summary(listOf(bill), skipped).total!!.remaining)
        assertEquals(66000L, summary(listOf(bill), skipped.copy(decisions = emptyList())).reserved)
    }

    @Test fun forecastAndActualExcessAreDifferentEvenWithAPendingPayment() {
        fun at(amount: Long) = summary(listOf(bill.copy(amountMinor = amount)))
        val exact = at(234000)
        assertEquals(BudgetStatus.AVAILABLE, exact.total!!.status)
        assertEquals(0L, exact.daily)
        val forecast = at(244000)
        assertEquals(BudgetStatus.FORECAST, forecast.total!!.status)
        assertEquals(10000L, forecast.total!!.displayAmount)
        assertEquals(0L, forecast.daily)
        val over = requireNotNull(at(310000).total)
        assertEquals(BudgetStatus.OVER, over.status)
        assertEquals(10000L, over.displayAmount)
        assertEquals(-76000L, over.remaining)
    }

    @Test fun refundsAndReclassificationUseTheNetAmountAndOriginalMonth() {
        val net = bill.copy(amountMinor = 7000, refundedAmountMinor = 3000, categorySecondary = "外卖")
        val excluded = listOf(bill.copy(currency = "USD"), bill.copy(isRefunded = true),
            bill.copy(transactionType = TransactionType.INCOME), bill.copy(occurredAt = 0))
        val result = summary(excluded + net)
        assertEquals(7000L, result.spent)
        assertEquals(BudgetStatus.FORECAST, result.categories.getValue(delivery).status)
        val changed = summary(listOf(net.copy(categorySecondary = "正餐")))
        assertEquals(0L, changed.categories.getValue(delivery).spent)
        assertEquals(7000L, changed.categories.getValue(food).spent)
    }

    @Test fun categoryOnlyCurrencyWithJustAPlanAndNoTransactions() {
        val usd = plan.copy(id = 2, currency = "USD", amount = 10000)
        val result = budgetSummary(YearMonth.from(today), today, "USD",
            BudgetLimits(categories = mapOf(delivery to 15000L)), listOf(bill), FixedSchedule(listOf(plan, usd)).pending(YearMonth.from(today)))
        assertNull(result.total)
        assertNull(result.daily)
        assertEquals(5000L, result.categories.getValue(delivery).remaining)
        assertEquals(usd, result.pending.single().plan)
    }

    @Test fun eachOccurrenceReservesOnceAndDailyResetsAtMonthEnd() {
        val month = YearMonth.from(today)
        val recurring = plan.copy(period = RepeatPeriod.WEEKLY, interval = 2, amount = 10000)
        val periods = FixedSchedule(listOf(recurring)).pending(month)
        val result = budgetSummary(month, month.atEndOfMonth(), "CNY", limits,
            listOf(bill.copy(currency = "RMB")), periods)
        assertEquals(20000L, result.reserved)
        assertEquals(160000L, result.daily)
        val yen = budgetSummary(month, today, "JPY", BudgetLimits(100000), emptyList(), emptyList())
        assertEquals(5200L, yen.daily)
    }

    @Test fun previewsFuturePaymentsButHistoryUsesOnlyPostedExpenses() {
        val month = YearMonth.from(today)
        val future = budgetSummary(month.plusMonths(1), today, "CNY", limits, listOf(bill), schedule.pending(month.plusMonths(1)))
        assertEquals(31, future.daysLeft)
        assertEquals(234000L / 31, future.daily)
        val past = budgetSummary(month, today.plusMonths(1), "CNY", limits, listOf(bill), schedule.pending(month))
        assertEquals(180000L, past.total!!.remaining)
        assertNull(past.daily)
        assertTrue(past.pending.isEmpty())
    }
}
