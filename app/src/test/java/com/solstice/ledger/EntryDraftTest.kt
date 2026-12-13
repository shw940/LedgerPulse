package com.solstice.ledger

import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.DueExpense
import com.solstice.ledger.core.store.RepeatPeriod
import com.solstice.ledger.feature.entry.CaptureEntryUiState
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class EntryDraftTest {
    private val start = LocalDateTime.of(2026, 1, 31, 17, 45)
    private val day = start.toLocalDate()
    private val initial = CaptureEntryUiState.newEntry(
        TransactionType.EXPENSE,
        start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), fixed = true
    )
    private val entry = initial.copy(
        draft = initial.draft.copy(currency = "USD", merchant = "公寓", note = "月末结算",
            categoryPrimary = "居家", categorySecondary = "房租"),
        expression = "1234.56"
    )

    @Test fun newEntriesRequireAValidPrimaryEvenWithAnAmount() {
        for (type in TransactionType.entries) {
            val state = CaptureEntryUiState.newEntry(type).copy(expression = "20")
            assertFalse(state.hasCategory)
            assertEquals("", state.draft.categoryPrimary)
            assertEquals("", state.draft.categorySecondary)
            val primary = if (type == TransactionType.INCOME) "工资" else "餐饮"
            assertTrue(state.copy(draft = state.draft.copy(categoryPrimary = primary)).hasCategory)
            assertFalse(state.copy(draft = state.draft.copy(categoryPrimary = primary, categorySecondary = "房租")).hasCategory)
        }
        assertFalse(initial.hasCategory)
        assertTrue(runCatching { initial.copy(expression = "23").toPlan(day) }.isFailure)
    }

    @Test fun regularAndFixedExpensesShareTheSelectedCategory() {
        val regular = entry.copy(period = null)
        assertTrue(regular.hasCategory)
        val weekly = regular.copy(period = RepeatPeriod.WEEKLY)
        assertEquals("房租", weekly.toPlan(day).secondary)
        assertEquals(weekly, weekly.switchType(TransactionType.EXPENSE))
    }

    @Test fun fixedPlanRetainsAllFieldsAndUsesLocalWallTimeAcrossShortMonths() {
        val plan = entry.toPlan(day)
        assertEquals(123456L, plan.amount)
        assertEquals("USD", plan.currency)
        assertEquals("公寓", plan.name)
        assertEquals("月末结算", plan.note)
        assertEquals("居家", plan.category)
        assertEquals("房租", plan.secondary)
        assertEquals(RepeatPeriod.MONTHLY, plan.period)
        assertEquals(1, plan.interval)
        assertEquals("每月31日 17:45", plan.scheduleLabel())
        assertEquals(start.toLocalTime(), plan.time())
        val due = DueExpense(plan, day.plusMonths(1))
        assertFalse(due.isDue(start.plusMonths(1).minusSeconds(1)))
        assertTrue(due.isDue(start.plusMonths(1)))
        assertEquals(plan, CaptureEntryUiState.edit(plan).toPlan(day))
    }

    @Test fun editingTheIntervalKeepsTheStartDateAndAppliesFromToday() {
        val dec = java.time.LocalDate.of(2026, 12, 1)
        val weekly = entry.toPlan(day).copy(startDay = dec.toEpochDay(), period = RepeatPeriod.WEEKLY)
        val edited = CaptureEntryUiState.edit(weekly).copy(intervalText = "2").toPlan(dec.plusDays(8))
        assertEquals(dec, edited.start())
        assertEquals(listOf(15, 29), edited.upcoming(dec).take(2).map { it.dayOfMonth }.toList())
        assertEquals("每 2 周 17:45", edited.scheduleLabel())
        assertEquals(edited, CaptureEntryUiState.edit(edited).toPlan(dec.plusDays(8)))
    }

    @Test fun emptyNonPositiveAndOverflowingIntervalsCannotBeSaved() {
        for (input in listOf("", "0", "-2", "1.5", "2147483648")) {
            assertThrows(IllegalArgumentException::class.java) { entry.copy(intervalText = input).toPlan(day) }
        }
    }

    @Test fun switchingToIncomeKeepsDetailsButClearsScheduleAndCategory() {
        val income = entry.switchType(TransactionType.INCOME)
        assertEquals(entry.amount, income.amount)
        assertEquals(entry.draft.merchant, income.draft.merchant)
        assertEquals(entry.draft.note, income.draft.note)
        assertFalse(income.hasCategory)
        assertEquals("", income.draft.categoryPrimary)
        assertEquals("", income.draft.categorySecondary)
        assertNull(income.period)
        assertTrue(runCatching { income.toPlan(day) }.isFailure)
        assertNull(income.switchType(TransactionType.EXPENSE).period)
    }

    @Test fun invalidAmountsCannotCreatePlansAndBlankMerchantUsesCategoryForTitle() {
        for (expression in listOf("", "0.00", "5-", "1-3", "99999999999999999")) {
            assertNull(initial.copy(expression = expression).amount)
        }
        val plan = entry.copy(draft = entry.draft.copy(merchant = "")).toPlan(day)
        assertEquals("房租", plan.title())
        assertEquals("", plan.name)
        assertTrue(DueExpense(plan.copy(startMinute = null), day).isDue(day.atStartOfDay()))
    }
}
