package com.solstice.ledger

import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.FixedDecision
import com.solstice.ledger.core.store.FixedPlan
import com.solstice.ledger.core.store.FixedSchedule
import com.solstice.ledger.core.store.RepeatPeriod
import com.solstice.ledger.feature.home.FixedMark
import com.solstice.ledger.feature.home.calendarDays
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CalendarDayTest {
    private val date = LocalDate.of(2026, 12, 13)
    private val now = date.atTime(10, 0)
    private val bill = Expense(
        id = 11L, amountMinor = 1000, merchant = "面馆", categoryPrimary = "餐饮",
        categorySecondary = "正餐", occurredAt = 0, createdAt = 0, updatedAt = 0, matchWindowExpiresAt = 0
    )
    private val plan = FixedPlan(
        1, "月卡", 1000, "CNY", "交通", "", date.toEpochDay(), RepeatPeriod.MONTHLY, startMinute = 600
    )

    @Test fun dailyTotalsStayDistinctBesideAnOutlier() {
        val days = listOf(600L, 2000L, 2500L, 4500L, 300000L)
            .mapIndexed { i, amount -> date.plusDays(i.toLong()) to listOf(bill.copy(amountMinor = amount)) }.toMap()
        val result = calendarDays(days, "CNY", emptySet(), emptyList(), now)
        assertEquals(listOf(1, 2, 2, 3, 4), days.keys.map { result.getValue(it).heat })
        val split = days + (date.plusDays(1) to listOf(bill, bill.copy(id = 12)))
        assertEquals(result, calendarDays(split, "CNY", emptySet(), emptyList(), now))
    }

    @Test fun incomeRefundsAndOtherCurrenciesDoNotAffectHeat() {
        val income = bill.copy(transactionType = TransactionType.INCOME, amountMinor = 900000)
        val foreign = bill.copy(currency = "USD", amountMinor = 800000)
        val refund = bill.copy(isRefunded = true)
        val days = mapOf(date to listOf(bill), date.plusDays(1) to listOf(income, foreign, refund),
            date.plusDays(2) to listOf(bill, income, foreign, refund))
        val result = calendarDays(days, "CNY", emptySet(), emptyList(), now)
        assertEquals(0, result.getValue(date.plusDays(1)).heat)
        assertEquals(result.getValue(date).heat, result.getValue(date.plusDays(2)).heat)
        assertTrue(result.getValue(date).heat > 0)
        assertTrue(calendarDays(emptyMap(), "CNY", emptySet(), emptyList(), now).isEmpty())
    }

    @Test fun onlyPostedBillsAddHeatAndSkippingRemovesTheMark() {
        val month = YearMonth.from(date)
        val schedule = FixedSchedule(listOf(plan))
        val pending = schedule.pending(month)
        val before = calendarDays(emptyMap(), "CNY", emptySet(), pending, now.minusMinutes(1)).getValue(date)
        assertEquals(FixedMark.UPCOMING, before.fixed)
        assertEquals(0, before.heat)
        val due = calendarDays(emptyMap(), "CNY", emptySet(), pending, now).getValue(date)
        assertEquals(FixedMark.DUE, due.fixed)
        assertEquals(0, due.heat)

        val skipped = schedule.copy(decisions = listOf(FixedDecision(plan.id, date.toEpochDay(), null)))
        assertFalse(calendarDays(emptyMap(), "CNY", skipped.posted, skipped.pending(month), now).containsKey(date))
        val linked = schedule.copy(decisions = listOf(FixedDecision(plan.id, date.toEpochDay(), bill.id)))
        val posted = calendarDays(mapOf(date to listOf(bill)), "CNY", linked.posted, linked.pending(month), now)
        assertEquals(FixedMark.POSTED, posted.getValue(date).fixed)
        assertTrue(posted.getValue(date).heat > 0)
        assertTrue(calendarDays(emptyMap(), "CNY", linked.posted, linked.pending(month), now).isEmpty())
    }

    @Test fun onlyScheduledDatesAreMarkedForMultiWeekPlansWithoutAddingHeat() {
        val schedule = FixedSchedule(listOf(plan.copy(period = RepeatPeriod.WEEKLY, interval = 2)))
        val pending = schedule.pending(YearMonth.from(date))
        val days = calendarDays(emptyMap(), "CNY", emptySet(), pending, now)
        assertEquals(setOf(date, date.plusDays(14)), days.keys)
        assertEquals(FixedMark.DUE, days.getValue(date).fixed)
        assertEquals(FixedMark.UPCOMING, days.getValue(date.plusDays(14)).fixed)
        assertTrue(days.values.all { it.heat == 0 })
    }

    @Test fun dueTakesPriorityOverUpcomingAndPostedOnTheSameDay() {
        val later = plan.copy(id = 2, startMinute = 780)
        val pending = FixedSchedule(listOf(later, plan)).pending(YearMonth.from(date))
        val days = mapOf(date to listOf(bill))
        fun markAt(hour: Int) = calendarDays(days, "CNY", setOf(bill.id), pending, date.atTime(hour, 0)).getValue(date).fixed
        assertEquals(FixedMark.UPCOMING, markAt(9))
        assertEquals(FixedMark.DUE, markAt(10))
        assertEquals(FixedMark.DUE, markAt(14))
    }
}
