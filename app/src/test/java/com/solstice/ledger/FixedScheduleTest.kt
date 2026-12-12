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

    @Test fun schedulesAgreeWithEachIndividualDateAcrossLeapYears() {
        for (period in RepeatPeriod.entries) {
            val rule = plan.copy(period = period)
            val end = start.plusYears(4)
            val expected = generateSequence(start.minusDays(5)) { it.plusDays(1) }
                .takeWhile { it < end }.filter(rule::occurs).toList()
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
