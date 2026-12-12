package com.solstice.ledger.feature.stats

import androidx.compose.runtime.Immutable
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.TransactionType
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

enum class StatsPeriodType(val label: String, val currentLabel: String) {
    WEEK("周", "本周"),
    MONTH("月", "本月"),
    YEAR("年", "今年")
}

@Immutable
data class SecondaryCategoryStat(
    val secondary: String,
    val amountMinor: Long,
    val percentage: Float,
    val count: Int
)

@Immutable
data class PrimaryCategoryStat(
    val primary: String,
    val amountMinor: Long,
    val percentage: Float,
    val count: Int,
    val secondaries: List<SecondaryCategoryStat>,
    val expenses: List<Expense>
) {
    /** 筛选只改变逐笔列表，始终以整个一级分类的金额计算占比。 */
    fun bills(secondary: String?, byTime: Boolean): List<Expense> {
        val selected = if (secondary == null) expenses else expenses.filter { it.secondaryName == secondary }
        // expenses 已按时间倒序。金额相同时保持该顺序。
        return if (byTime) selected else selected.sortedByDescending { it.amountMinor }
    }
}

internal val Expense.primaryName get() = categoryPrimary.ifBlank { "其他" }
internal val Expense.secondaryName get() = categorySecondary.ifBlank { "未分类" }

@Immutable
data class TrendBucket(
    val shortLabel: String,
    val fullLabel: String,
    val amountMinor: Long,
    val expenses: List<Expense>
)

@Immutable
data class PeriodStatsSummary(
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val periodType: StatsPeriodType,
    val periodLabel: String,
    val currency: String,
    val availableCurrencies: List<String>,
    val totalMinor: Long,
    val expenseCount: Int,
    val categories: List<PrimaryCategoryStat>,
    val trendBuckets: List<TrendBucket>,
    val elapsedDays: Int,
    val trendAverageMinor: Long,
    val isCurrentPeriod: Boolean
)

object ExpenseAnalytics {

    private val shortDateFmt = DateTimeFormatter.ofPattern("M/d", Locale.CHINA)
    private val fullDateFmt = DateTimeFormatter.ofPattern("yyyy/M/d", Locale.CHINA)
    private val monthDayFmt = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
    private val weekDayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    fun compute(
        allExpenses: List<Expense>,
        periodType: StatsPeriodType,
        offset: Int,
        preferredCurrency: String = "CNY",
        transactionType: TransactionType = TransactionType.EXPENSE,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        primary: String? = null
    ): PeriodStatsSummary {
        val window = buildWindow(periodType, offset, today, zone)
        val isCurrentPeriod = today >= window.startDate && today < window.endDateExclusive
        val inPeriod = allExpenses.filter {
            !it.isRefunded && it.transactionType == transactionType &&
                it.occurredAt in window.startMillis until window.endMillis &&
                (primary == null || it.primaryName == primary)
        }
        val currencies = inPeriod.map { it.currency }.distinct()
            .sortedWith(compareBy<String> { if (it == "CNY") 0 else 1 }.thenBy { it })
        // 主页可自动选择有记录的币种。进入分类后锁定原币种，换期不可悄悄改用另一种货币。
        val currency = if (primary != null || preferredCurrency in currencies) preferredCurrency
            else currencies.firstOrNull() ?: preferredCurrency
        val current = inPeriod.filter { it.currency == currency }
            .sortedWith(compareByDescending<Expense> { it.occurredAt }.thenByDescending { it.id })
        val total = current.sumOf { it.amountMinor }
        val divisor = when (periodType) {
            StatsPeriodType.YEAR -> if (isCurrentPeriod) today.monthValue.toLong() else 12L
            else -> window.elapsedDays
        }
        val categories = current.groupBy { it.primaryName }.map { (name, bills) ->
            val sum = bills.sumOf { it.amountMinor }
            val secondaries = bills.groupBy { it.secondaryName }.map { (secondary, items) ->
                val amount = items.sumOf { it.amountMinor }
                SecondaryCategoryStat(secondary, amount, share(amount, sum), items.size)
            }.sortedByDescending { it.amountMinor }
            PrimaryCategoryStat(name, sum, share(sum, total), bills.size, secondaries, bills)
        }.sortedByDescending { it.amountMinor }

        return PeriodStatsSummary(
            transactionType = transactionType,
            periodType = periodType,
            periodLabel = window.label,
            currency = currency,
            availableCurrencies = currencies,
            totalMinor = total,
            expenseCount = current.size,
            categories = categories,
            trendBuckets = buildTrendBuckets(periodType, window.startDate, window.endDateExclusive, current, zone),
            elapsedDays = window.elapsedDays.toInt(),
            // 按分四舍五入。先取余，避免在大额合计上直接加半个分母导致溢出。
            trendAverageMinor = total / divisor + if ((total % divisor) * 2 >= divisor) 1L else 0L,
            isCurrentPeriod = isCurrentPeriod
        )
    }

    internal fun share(amount: Long, total: Long): Float =
        if (total == 0L) 0f else amount.toFloat() / total

    /** 周期标题（与 [compute] 返回的 periodLabel 一致），供 UI 在切换动画中提前渲染目标周期标题 */
    fun periodLabel(
        periodType: StatsPeriodType,
        offset: Int,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): String = buildWindow(periodType, offset, today, zone).label

    /** 空态跳转沿用当前收支类型和周期粒度，各币种都没有记录时才会进入空态。 */
    fun latestPeriodOffset(
        allExpenses: List<Expense>,
        periodType: StatsPeriodType,
        transactionType: TransactionType,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Int? {
        val tomorrow = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val latest = allExpenses.asSequence()
            .filter { !it.isRefunded && it.transactionType == transactionType && it.occurredAt < tomorrow }
            .maxOfOrNull { it.occurredAt } ?: return null
        val date = Instant.ofEpochMilli(latest).atZone(zone).toLocalDate()
        return when (periodType) {
            StatsPeriodType.WEEK -> weekOffsetForDate(date, today)
            StatsPeriodType.MONTH -> ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(date)).toInt()
            StatsPeriodType.YEAR -> date.year - today.year
        }
    }

    internal fun weekOffsetForDate(date: LocalDate, today: LocalDate): Int =
        ChronoUnit.WEEKS.between(today.with(DayOfWeek.MONDAY), date.with(DayOfWeek.MONDAY)).toInt()

    /**
     * 计算给定月份在「周」视图下的默认锚定周偏移量：
     * - 若为当前月（或未来月），返回 0（本周）；
     * - 若为历史月，锚定在该月内最后一个完整自然周（周一至周日全部落在该月内）。
     */
    fun defaultWeekOffsetForMonth(
        month: YearMonth,
        today: LocalDate = LocalDate.now()
    ): Int {
        val currentMonth = YearMonth.from(today)
        if (!month.isBefore(currentMonth)) return 0
        val lastSundayInMonth = month.atEndOfMonth().with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        return weekOffsetForDate(lastSundayInMonth, today)
    }

    private data class PeriodWindow(
        val startDate: LocalDate,
        val endDateExclusive: LocalDate,
        val startMillis: Long,
        val endMillis: Long,
        val label: String,
        val elapsedDays: Long
    )

    private fun buildWindow(
        periodType: StatsPeriodType,
        offset: Int,
        today: LocalDate,
        zone: ZoneId
    ): PeriodWindow {
        return when (periodType) {
            StatsPeriodType.WEEK -> {
                val baseMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val start = baseMonday.plusWeeks(offset.toLong())
                val endExcl = start.plusWeeks(1)
                val endIncl = endExcl.minusDays(1)
                val crossYear = start.year != endIncl.year
                val startFmt = if (crossYear || start.year != today.year) fullDateFmt else shortDateFmt
                val endFmt = if (crossYear) fullDateFmt else shortDateFmt
                val label = "${start.format(startFmt)} – ${endIncl.format(endFmt)}"
                val elapsed = computeElapsedDays(start, endExcl, today)
                PeriodWindow(
                    startDate = start,
                    endDateExclusive = endExcl,
                    startMillis = start.atStartOfDay(zone).toInstant().toEpochMilli(),
                    endMillis = endExcl.atStartOfDay(zone).toInstant().toEpochMilli(),
                    label = label,
                    elapsedDays = elapsed
                )
            }

            StatsPeriodType.MONTH -> {
                val ym = YearMonth.from(today).plusMonths(offset.toLong())
                val start = ym.atDay(1)
                val endExcl = ym.plusMonths(1).atDay(1)
                val label = "${ym.year}年${ym.monthValue}月"
                val elapsed = computeElapsedDays(start, endExcl, today)
                PeriodWindow(
                    startDate = start,
                    endDateExclusive = endExcl,
                    startMillis = start.atStartOfDay(zone).toInstant().toEpochMilli(),
                    endMillis = endExcl.atStartOfDay(zone).toInstant().toEpochMilli(),
                    label = label,
                    elapsedDays = elapsed
                )
            }

            StatsPeriodType.YEAR -> {
                val year = today.year + offset
                val start = LocalDate.of(year, 1, 1)
                val endExcl = LocalDate.of(year + 1, 1, 1)
                val label = "${year}年"
                val elapsed = computeElapsedDays(start, endExcl, today)
                PeriodWindow(
                    startDate = start,
                    endDateExclusive = endExcl,
                    startMillis = start.atStartOfDay(zone).toInstant().toEpochMilli(),
                    endMillis = endExcl.atStartOfDay(zone).toInstant().toEpochMilli(),
                    label = label,
                    elapsedDays = elapsed
                )
            }
        }
    }

    private fun computeElapsedDays(start: LocalDate, endExcl: LocalDate, today: LocalDate): Long {
        val totalDays = ChronoUnit.DAYS.between(start, endExcl).coerceAtLeast(1L)
        return when {
            !today.isBefore(endExcl) -> totalDays
            today.isBefore(start) -> totalDays
            else -> (ChronoUnit.DAYS.between(start, today) + 1L).coerceIn(1L, totalDays)
        }
    }

    private fun buildTrendBuckets(
        periodType: StatsPeriodType,
        startDate: LocalDate,
        endDateExclusive: LocalDate,
        expenses: List<Expense>,
        zone: ZoneId
    ): List<TrendBucket> {
        return when (periodType) {
            StatsPeriodType.WEEK -> {
                val byDate = expenses.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }
                (0 until 7).map { idx ->
                    val d = startDate.plusDays(idx.toLong())
                    val list = byDate[d].orEmpty()
                    TrendBucket(
                        shortLabel = weekDayNames[idx],
                        fullLabel = "${d.format(monthDayFmt)} ${weekDayNames[idx]}",
                        amountMinor = list.sumOf { it.amountMinor },
                        expenses = list
                    )
                }
            }

            StatsPeriodType.MONTH -> {
                val byDate = expenses.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }
                val days = ChronoUnit.DAYS.between(startDate, endDateExclusive).toInt()
                (0 until days).map { idx ->
                    val d = startDate.plusDays(idx.toLong())
                    val list = byDate[d].orEmpty()
                    val dayNum = d.dayOfMonth
                    val shortLabel = "${dayNum}日"
                    TrendBucket(
                        shortLabel = shortLabel,
                        fullLabel = d.format(monthDayFmt),
                        amountMinor = list.sumOf { it.amountMinor },
                        expenses = list
                    )
                }
            }

            StatsPeriodType.YEAR -> {
                val byMonth = expenses.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).monthValue }
                (1..12).map { m ->
                    val list = byMonth[m].orEmpty()
                    TrendBucket(
                        shortLabel = "${m}月",
                        fullLabel = "${startDate.year}年${m}月",
                        amountMinor = list.sumOf { it.amountMinor },
                        expenses = list
                    )
                }
            }
        }
    }
}
