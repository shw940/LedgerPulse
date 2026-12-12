package com.solstice.ledger.feature.stats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** 每个共享月份对应一组独立选择。保存实际日期，避免跨周、跨年时相对偏移改变选中范围。 */
internal class StatsPeriodSelection(
    val month: YearMonth,
    today: LocalDate,
    initialWeek: LocalDate? = null,
    initialYear: Int? = null
) {
    var weekStart by mutableStateOf(
        initialWeek ?: today.with(DayOfWeek.MONDAY).plusWeeks(ExpenseAnalytics.defaultWeekOffsetForMonth(month, today).toLong())
    )
        private set
    var year by mutableIntStateOf(initialYear ?: minOf(month.year, today.year))
        private set

    companion object {
        fun saver(month: YearMonth, today: LocalDate) = listSaver<StatsPeriodSelection, Any>(
            save = { listOf(it.month.toString(), it.weekStart.toEpochDay(), it.year) },
            restore = {
                if (it[0] != month.toString()) null
                else StatsPeriodSelection(month, today, LocalDate.ofEpochDay(it[1] as Long), it[2] as Int)
            }
        )
    }

    fun offset(type: StatsPeriodType, today: LocalDate): Int = when (type) {
        StatsPeriodType.WEEK -> ExpenseAnalytics.weekOffsetForDate(weekStart, today)
        StatsPeriodType.MONTH -> ChronoUnit.MONTHS.between(YearMonth.from(today), month).toInt()
        StatsPeriodType.YEAR -> year - today.year
    }

    fun select(type: StatsPeriodType, offset: Int, today: LocalDate, onSelectMonth: (YearMonth) -> Unit) {
        if (offset > 0) return
        when (type) {
            StatsPeriodType.WEEK -> weekStart = today.with(DayOfWeek.MONDAY).plusWeeks(offset.toLong())
            StatsPeriodType.MONTH -> onSelectMonth(YearMonth.from(today).plusMonths(offset.toLong()))
            StatsPeriodType.YEAR -> year = today.year + offset
        }
    }
}

/** 补齐月首和月末的跨月周，每行都从周一开始。 */
internal fun calendarWeekStarts(month: YearMonth): List<LocalDate> {
    val first = month.atDay(1).with(DayOfWeek.MONDAY)
    val last = month.atEndOfMonth()
    return generateSequence(first) { it.plusWeeks(1) }.takeWhile { it <= last }.toList()
}

internal const val YEARS_PER_PAGE = 12

/** 以今年为末尾向前分页，打开时始终能看到所选年。 */
internal fun yearPageEnd(selected: Int, currentYear: Int): Int =
    currentYear - (currentYear - selected).coerceAtLeast(0) / YEARS_PER_PAGE * YEARS_PER_PAGE
