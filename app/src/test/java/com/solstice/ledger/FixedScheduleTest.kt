package com.solstice.ledger

import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class FixedScheduleTest {
    private val start = LocalDate.of(2026, 1, 31)
    private val plan = FixedPlan(1, "月卡", 3000, "CNY", "交通", "", start.toEpochDay(), RepeatPeriod.MONTHLY)

    @Test fun shorterMonthsDoNotChangeTheAnchor() {
        assertEquals(listOf(31, 28, 31, 30, 31), plan.upcoming(start).take(5).map { it.dayOfMonth }.toList())
        assertEquals(LocalDate.of(2028, 2, 29), plan.upcoming(LocalDate.of(2028, 2, 1)).first())
        assertFalse(plan.occurs(start.minusMonths(1)))
        assertTrue(plan.occurs(start.plusMonths(1)))
        assertFalse(plan.occurs(start.plusMonths(2).minusDays(1)))
    }

    @Test fun scheduleKeepsTheOriginalDayAcrossQuarterEndsAndLeapYears() {
        val quarterly = plan.copy(interval = 3)
        assertEquals("每 3 个月", quarterly.scheduleLabel())
        assertEquals(listOf("2026-04-30", "2026-07-31", "2026-10-31", "2027-01-31"),
            quarterly.upcoming(start.plusDays(1)).take(4).map { it.toString() }.toList())
        assertTrue(quarterly.occurs(LocalDate.of(2026, 4, 30)))
        assertFalse(quarterly.occurs(LocalDate.of(2026, 7, 30)))
        assertTrue(FixedSchedule(listOf(quarterly)).pending(YearMonth.of(2026, 5)).isEmpty())

        val dec = LocalDate.of(2027, 12, 31)
        val alternate = plan.copy(startDay = dec.toEpochDay(), interval = 2)
        assertEquals(listOf("2028-02-29", "2028-04-30", "2028-06-30", "2028-08-31"),
            alternate.upcoming(dec.plusDays(1)).take(4).map { it.toString() }.toList())
    }

    @Test fun dailyAndWeeklyIntervalsStayAlignedAfterSkippedAndPostedDates() {
        val daily = plan.copy(period = RepeatPeriod.DAILY, interval = 3)
        val weekly = plan.copy(id = 2, period = RepeatPeriod.WEEKLY, interval = 2)
        val schedule = FixedSchedule(listOf(daily, weekly), listOf(
            FixedDecision(1, start.toEpochDay(), 123), FixedDecision(2, start.toEpochDay(), null)
        ))
        assertEquals(LocalDate.of(2026, 2, 3), schedule.firstPending(daily))
        assertEquals(LocalDate.of(2026, 2, 14), schedule.firstPending(weekly))
        assertFalse(weekly.occurs(start.plusWeeks(1)))
        val resumed = weekly.copy(activeFrom = start.plusDays(15).toEpochDay())
        assertEquals(LocalDate.of(2026, 2, 28), schedule.firstPending(resumed))
        assertFalse(resumed.occurs(start.plusWeeks(2)))
        assertNull(schedule.firstPending(resumed.copy(paused = true)))
    }

    @Test fun schedulesMatchCalendarDatesAcrossLeapYears() {
        for (period in RepeatPeriod.entries) {
            val rule = plan.copy(period = period, interval = 3)
            val end = start.plusYears(4)
            val expected = generateSequence(0L) { it + 3 }.map { offset ->
                when (period) {
                    RepeatPeriod.DAILY -> start.plusDays(offset)
                    RepeatPeriod.WEEKLY -> start.plusWeeks(offset)
                    RepeatPeriod.MONTHLY -> start.plusMonths(offset)
                }
            }.takeWhile { it < end }.toList()
            val actual = generateSequence(start.minusDays(5)) { it.plusDays(1) }
                .takeWhile { it < end }.filter(rule::occurs).toList()
            assertEquals(expected, actual)
            assertEquals(expected, rule.upcoming(start.minusDays(5)).takeWhile { it < end }.toList())
        }
    }

    @Test fun dailyAndWeeklyHandleMonthBoundariesAndDecisions() {
        val daily = plan.copy(period = RepeatPeriod.DAILY)
        val weekly = plan.copy(id = 2, period = RepeatPeriod.WEEKLY)
        val schedule = FixedSchedule(listOf(daily, weekly), listOf(
            FixedDecision(1, start.toEpochDay(), 123), FixedDecision(2, start.toEpochDay(), null)
        ))
        assertTrue(schedule.pending(YearMonth.from(start)).isEmpty())
        assertEquals(setOf(123L), schedule.posted)
        assertEquals(start.plusDays(1), schedule.firstPending(daily))
        assertEquals(start.plusDays(7), schedule.firstPending(weekly))
        val feb = schedule.pending(YearMonth.of(2026, 2))
        assertEquals(32, feb.size)
        assertEquals(2, feb.count { it.date == start.plusDays(7) })
    }

    @Test fun pausedAndResumedPlansNeverBackfillPausedDays() {
        assertNull(FixedSchedule().firstPending(plan.copy(paused = true)))
        val resumed = plan.copy(activeFrom = LocalDate.of(2026, 4, 1).toEpochDay())
        assertFalse(resumed.occurs(start.plusMonths(1)))
        assertEquals(LocalDate.of(2026, 4, 30), resumed.upcoming(start).first())
    }

    @Test fun onlyUnrefundedSameDayExpensesWithIdenticalAmountAndCurrencyCanBeLinked() {
        val due = DueExpense(plan, start)
        val time = start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val e = Expense(amountMinor = plan.amount, merchant = "月卡", categoryPrimary = "交通", categorySecondary = "",
            occurredAt = time, createdAt = time, updatedAt = time, matchWindowExpiresAt = time)
        assertTrue(due.matches(e))
        assertFalse(due.matches(e.copy(isRefunded = true)))
        assertFalse(due.matches(e.copy(occurredAt = time - 1)))
        assertFalse(due.matches(e.copy(amountMinor = plan.amount - 1)))
        assertFalse(due.matches(e.copy(currency = "USD")))
        assertFalse(due.matches(e.copy(transactionType = TransactionType.INCOME)))
    }
}
