package com.solstice.ledger

import com.solstice.ledger.feature.stats.ExpenseAnalytics
import com.solstice.ledger.feature.stats.StatsPeriodSelection
import com.solstice.ledger.feature.stats.StatsPeriodType
import com.solstice.ledger.feature.stats.StatsPeriodType.MONTH
import com.solstice.ledger.feature.stats.StatsPeriodType.WEEK
import com.solstice.ledger.feature.stats.StatsPeriodType.YEAR
import com.solstice.ledger.feature.stats.YEARS_PER_PAGE
import com.solstice.ledger.feature.stats.calendarWeekStarts
import com.solstice.ledger.feature.stats.yearPageEnd
import com.solstice.ledger.feature.stats.trendIndex
import com.solstice.ledger.feature.stats.trendValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class StatsPeriodSelectionTest {
    private val today = LocalDate.of(2026, 12, 12)
    private val december = YearMonth.from(today)
    private val november = december.minusMonths(1)

    @Test
    fun weekAndYearKeepTheirSelectionsWithoutChangingSharedMonth() {
        val selection = StatsPeriodSelection(december, today)
        val changes = mutableListOf<YearMonth>()
        selection.select(YEAR, -1, today) { changes.add(it) }
        selection.select(WEEK, -8, today) { changes.add(it) }
        assertEquals(0, selection.offset(MONTH, today))
        assertEquals(-1, selection.offset(YEAR, today))
        assertEquals(-8, selection.offset(WEEK, today))
        selection.select(WEEK, 0, today) { changes.add(it) }
        assertEquals(2025, selection.year)
        assertEquals(LocalDate.of(2026, 12, 7), selection.weekStart)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun onlyAChangedSharedMonthResetsBothSelectionsEvenWithinTheSameYear() {
        var month = december
        var selection = StatsPeriodSelection(month, today)
        fun selectMonth(value: YearMonth) {
            if (month != value) {
                month = value
                selection = StatsPeriodSelection(month, today)
            }
        }
        selection.select(YEAR, -1, today, ::selectMonth)
        selection.select(WEEK, -9, today, ::selectMonth)
        selection.select(MONTH, 0, today, ::selectMonth)
        assertEquals(2025, selection.year)
        assertEquals(-9, selection.offset(WEEK, today))

        selection.select(MONTH, -1, today, ::selectMonth)
        assertEquals(november, month)
        assertEquals(2026, selection.year)
        assertEquals(LocalDate.of(2026, 11, 23), selection.weekStart)
        selection.select(MONTH, 0, today, ::selectMonth)
        assertEquals(december, month)
        assertEquals(0, selection.offset(WEEK, today))
    }

    @Test
    fun everyDayOfNewYearWeekSelectsTheSameRangeAndLeavesNovemberAlone() {
        val selection = StatsPeriodSelection(november, today)
        val monday = LocalDate.of(2025, 12, 29)
        repeat(7) { index ->
            val offset = ExpenseAnalytics.weekOffsetForDate(monday.plusDays(index.toLong()), today)
            selection.select(WEEK, offset, today) { error("Unexpected month change") }
            assertEquals(monday, selection.weekStart)
            assertEquals("2025/12/29 – 2026/1/4", ExpenseAnalytics.periodLabel(WEEK, offset, today))
            assertEquals(-1, selection.offset(MONTH, today))
        }
        assertEquals(monday, calendarWeekStarts(YearMonth.of(2026, 1)).first())
        assertEquals(monday, calendarWeekStarts(YearMonth.of(2025, 12)).last())
    }

    @Test
    fun calendarIncludesAllDaysWithNoExtraRowsAcrossLeapYearsAndSixRowMonths() {
        for (n in 0L..47L) {
            val month = YearMonth.of(2024, 1).plusMonths(n)
            val weeks = calendarWeekStarts(month)
            assertTrue(weeks.size in 4..6)
            assertEquals(DayOfWeek.MONDAY, weeks.first().dayOfWeek)
            assertTrue(weeks.zipWithNext().all { (a, b) -> a.plusWeeks(1) == b })
            assertTrue(month.atDay(1) in weeks.first()..weeks.first().plusDays(6))
            assertTrue(month.atEndOfMonth() in weeks.last()..weeks.last().plusDays(6))
        }
        assertEquals(6, calendarWeekStarts(november).size)
        assertEquals(LocalDate.of(2026, 11, 30), calendarWeekStarts(november).last())
    }

    @Test
    fun yearPagesIncludeTheSelectionAndStopAtThisYear() {
        for (year in 1900..today.year) {
            val end = yearPageEnd(year, today.year)
            assertTrue(year in (end - YEARS_PER_PAGE + 1)..end)
            assertTrue(end <= today.year)
            assertEquals(0, (today.year - end) % YEARS_PER_PAGE)
        }
    }

    @Test
    fun futurePeriodsAreIgnoredAndSelectionsStayFixedAcrossCalendarBoundaries() {
        val selection = StatsPeriodSelection(december, today)
        StatsPeriodType.entries.forEach { type ->
            selection.select(type, 1, today) { error("Unexpected month change") }
            assertEquals(0, selection.offset(type, today))
        }
        val january = LocalDate.of(2027, 1, 1)
        assertEquals(-3, selection.offset(WEEK, january))
        assertEquals(-1, selection.offset(MONTH, january))
        assertEquals(-1, selection.offset(YEAR, january))
    }

    @Test
    fun categoryCopiesCalendarSelectionsWithoutWritingToHome() {
        val home = StatsPeriodSelection(december, today)
        home.select(WEEK, -9, today) { error("Changed shared month") }
        home.select(YEAR, -2, today) { error("Changed shared month") }
        var detail = StatsPeriodSelection(home.month, today, home.weekStart, home.year)
        assertEquals(-9, detail.offset(WEEK, today))
        assertEquals(-2, detail.offset(YEAR, today))
        detail.select(WEEK, -1, today) { error("Changed shared month") }
        detail.select(MONTH, -1, today) { detail = StatsPeriodSelection(it, today) }
        assertEquals(november, detail.month)
        assertEquals(december, home.month)
        assertEquals(-9, home.offset(WEEK, today))
        assertEquals(-2, home.offset(YEAR, today))
    }

    @Test
    fun trendSelectionUsesTheDrawnInsetsAndClampsAtTheEdges() {
        for (count in listOf(7, 12, 28, 29, 30, 31)) {
            val last = count - 1
            for (index in 0..last) {
                val x = 12f + 256f * index / last
                assertEquals(index, trendIndex(x, 280f, 12f, last))
            }
            assertEquals(0, trendIndex(-10f, 280f, 12f, last))
            assertEquals(last, trendIndex(300f, 280f, 12f, last))
        }
        val heights = listOf(0f, 1f, 0f)
        assertEquals(.5f, trendValue(heights, .25f), .001f)
        assertEquals(1f, trendValue(heights, .5f), .001f)
    }
}
