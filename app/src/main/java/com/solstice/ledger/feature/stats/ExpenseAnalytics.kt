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
    val expenses: List<Expense>,
    val previousAmountMinor: Long = 0L,
    val comparableAmountMinor: Long = amountMinor,
    /** 与上期同分类相比的变化百分比（上期为 0 时为 null） */
    val deltaPercent: Float? = null
)

@Immutable
data class MerchantStat(
    val merchant: String,
    val amountMinor: Long,
    val percentage: Float,
    val count: Int,
    val primaryCategory: String,
    val expenses: List<Expense>
)

@Immutable
data class ChannelStat(
    val channel: String,
    val amountMinor: Long,
    val percentage: Float,
    val count: Int,
    val expenses: List<Expense>
)

@Immutable
data class CalendarHeatmapDay(
    val date: LocalDate,
    val dayOfMonth: Int,
    val fullLabel: String,
    val amountMinor: Long,
    /** 0f 表示无消费，(0f..1f] 按当月峰值归一化强度 */
    val intensity: Float,
    val isFuture: Boolean,
    val expenses: List<Expense>
)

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
    val comparableTotalMinor: Long,
    val comparisonLabel: String,
    val comparisonDates: String,
    val previousTrend: List<TrendBucket>,
    val previousOnlyCategories: Map<String, Long>,
    val previousTotalMinor: Long,
    val deltaMinor: Long,
    /** 环比变化百分比（上期为 0 时为 null） */
    val deltaPercent: Float?,
    val dailyAverageMinor: Long,
    val expenseCount: Int,
    val activeDays: Int,
    val maxExpense: Expense?,
    val categories: List<PrimaryCategoryStat>,
    val trendBuckets: List<TrendBucket>,
    val merchants: List<MerchantStat> = emptyList(),
    val channels: List<ChannelStat> = emptyList(),
    val topExpenses: List<Expense> = emptyList(),
    val heatmapDays: List<CalendarHeatmapDay> = emptyList(),
    /** 周一为 0 .. 周日为 6，供月度日历热力图首行对齐 */
    val heatmapStartOffset: Int = 0,
    /** 月视图中已过去日期里的 0 消费天数 */
    val zeroSpendDays: Int = 0,
    /** 日均分母：当前周期为「周期首日到今天」的天数，历史周期为周期总天数 */
    val elapsedDays: Int = 1,
    /**
     * 趋势图均值线（与摘要口径一致）：
     * - 周 / 月视图（按日分桶）= [dailyAverageMinor]，即「合计 ÷ 已过天数」；
     * - 年视图（按月分桶）= 月均，即「合计 ÷ 已过月数」（当年为截至本月，历史年为 12）。
     */
    val trendAverageMinor: Long = 0L,
    /** 是否为包含今天的本期 */
    val isCurrentPeriod: Boolean = false
)

@Immutable
data class MonthlyLedgerRow(
    val month: Int,
    val incomeMinor: Long,
    val expenseMinor: Long,
    val balanceMinor: Long,
    val count: Int
)

@Immutable
data class AnnualLedgerReport(
    val year: Int,
    val currency: String,
    val totalIncomeMinor: Long,
    val totalExpenseMinor: Long,
    val totalBalanceMinor: Long,
    val months: List<MonthlyLedgerRow>
)

/**
 * 纯领域消费统计聚合引擎：支持周 / 月 / 年切换、环比、日均、分类/商户/渠道/大额四维统计、趋势分桶与月度日历热力图。
 */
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
        compareLastYear: Boolean = false
    ): PeriodStatsSummary {
        val window = buildWindow(periodType, offset, today, zone)
        val isCurrentPeriod = today >= window.startDate && today < window.endDateExclusive
        val end = if (isCurrentPeriod) today else window.endDateExclusive.minusDays(1)
        val previousStart = when (periodType) {
            StatsPeriodType.WEEK -> window.startDate.minusWeeks(1)
            StatsPeriodType.MONTH -> if (compareLastYear) window.startDate.minusYears(1) else window.startDate.minusMonths(1)
            StatsPeriodType.YEAR -> window.startDate.minusYears(1)
        }
        val previousEnd = when (periodType) {
            StatsPeriodType.WEEK -> end.minusWeeks(1)
            StatsPeriodType.MONTH -> if (isCurrentPeriod) {
                previousStart.withDayOfMonth(minOf(today.dayOfMonth, previousStart.lengthOfMonth()))
            } else YearMonth.from(previousStart).atEndOfMonth()
            StatsPeriodType.YEAR -> end.minusYears(1)
        }
        val label = when (periodType) {
            StatsPeriodType.WEEK -> "上周同期"
            StatsPeriodType.MONTH -> if (compareLastYear) "去年同期" else "上月同期"
            StatsPeriodType.YEAR -> "去年同期"
        }
        fun LocalDate.millis() = atStartOfDay(zone).toInstant().toEpochMilli()
        fun range(start: LocalDate, last: LocalDate): String {
            val fmt = if (start.year == last.year) shortDateFmt else fullDateFmt
            return start.format(fullDateFmt) + "–" + last.format(fmt)
        }
        val previousInterval = previousStart.millis() until previousEnd.plusDays(1).millis()
        val typed = allExpenses.filter { !it.isRefunded && it.transactionType == transactionType }

        val currentAllCurrencies = typed.filter { it.occurredAt in window.startMillis until window.endMillis }
        val previousAllCurrencies = typed.filter { it.occurredAt in previousInterval }

        val availableCurrencies = currentAllCurrencies
            .map { it.currency }
            .distinct()
            .sortedWith(compareBy<String> { if (it == "CNY") 0 else 1 }.thenBy { it })

        val activeCurrency = when {
            availableCurrencies.contains(preferredCurrency) -> preferredCurrency
            availableCurrencies.isNotEmpty() -> availableCurrencies.first()
            else -> "CNY"
        }

        val current = currentAllCurrencies
            .filter { it.currency == activeCurrency }
            .sortedByDescending { it.occurredAt }
        val previous = previousAllCurrencies.filter { it.currency == activeCurrency }

        val totalMinor = current.sumOf { it.amountMinor }
        val prevTotalMinor = previous.sumOf { it.amountMinor }
        val comparisonEnd = end.plusDays(1).millis()
        val comparable = current.filter { it.occurredAt < comparisonEnd }
        val comparableTotal = comparable.sumOf { it.amountMinor }
        val deltaMinor = comparableTotal - prevTotalMinor
        val deltaPercent = if (prevTotalMinor > 0L) {
            (deltaMinor.toFloat() / prevTotalMinor.toFloat()) * 100f
        } else null

        val elapsedDays = window.elapsedDays.coerceAtLeast(1L)
        val dailyAvgMinor = if (totalMinor > 0L) totalMinor / elapsedDays else 0L
        val trendAverageMinor = when (periodType) {
            StatsPeriodType.WEEK, StatsPeriodType.MONTH -> dailyAvgMinor
            StatsPeriodType.YEAR -> {
                val elapsedMonths = if (isCurrentPeriod) today.monthValue.toLong() else 12L
                if (totalMinor > 0L) totalMinor / elapsedMonths else 0L
            }
        }

        val prevByCategory = previous
            .groupBy { it.categoryPrimary.ifBlank { "其他" } }
            .mapValues { (_, list) -> list.sumOf { it.amountMinor } }

        // 分类占比（含二级细类与同分类环比）
        val categories = current
            .groupBy { it.categoryPrimary.ifBlank { "其他" } }
            .map { (primary, list) ->
                val sum = list.sumOf { it.amountMinor }
                val pct = if (totalMinor > 0L) sum.toFloat() / totalMinor.toFloat() else 0f
                val prevSum = prevByCategory[primary] ?: 0L
                val comparableSum = list.filter { it.occurredAt < comparisonEnd }.sumOf { it.amountMinor }
                val catDeltaPct = if (prevSum > 0L) {
                    ((comparableSum - prevSum).toFloat() / prevSum.toFloat()) * 100f
                } else null
                val secondaries = list
                    .groupBy { it.categorySecondary.ifBlank { "未分类" } }
                    .map { (sec, secList) ->
                        val secSum = secList.sumOf { it.amountMinor }
                        val secPct = if (sum > 0L) secSum.toFloat() / sum.toFloat() else 0f
                        SecondaryCategoryStat(
                            secondary = sec,
                            amountMinor = secSum,
                            percentage = secPct,
                            count = secList.size
                        )
                    }
                    .sortedByDescending { it.amountMinor }
                PrimaryCategoryStat(
                    primary = primary,
                    amountMinor = sum,
                    percentage = pct,
                    count = list.size,
                    secondaries = secondaries,
                    expenses = list,
                    previousAmountMinor = prevSum,
                    comparableAmountMinor = comparableSum,
                    deltaPercent = catDeltaPct
                )
            }
            .sortedByDescending { it.amountMinor }

        // 常去商户排行
        val merchants = current
            .groupBy { it.merchant.trim().ifBlank { "未知商户" } }
            .map { (merchantName, list) ->
                val sum = list.sumOf { it.amountMinor }
                val pct = if (totalMinor > 0L) sum.toFloat() / totalMinor.toFloat() else 0f
                val mainCategory = list
                    .groupingBy { it.categoryPrimary.ifBlank { "其他" } }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key ?: "其他"
                MerchantStat(
                    merchant = merchantName,
                    amountMinor = sum,
                    percentage = pct,
                    count = list.size,
                    primaryCategory = mainCategory,
                    expenses = list
                )
            }
            .sortedByDescending { it.amountMinor }

        // 支付方式分布（优先真实资金方式，回退旧版支付渠道）
        val channels = current
            .groupBy { it.paymentMethodDisplay().trim().ifBlank { "未标注方式" } }
            .map { (channelName, list) ->
                val sum = list.sumOf { it.amountMinor }
                val pct = if (totalMinor > 0L) sum.toFloat() / totalMinor.toFloat() else 0f
                ChannelStat(
                    channel = channelName,
                    amountMinor = sum,
                    percentage = pct,
                    count = list.size,
                    expenses = list
                )
            }
            .sortedByDescending { it.amountMinor }

        // 单笔大额排行（Top 10）
        val topExpenses = current
            .sortedWith(compareByDescending<Expense> { it.amountMinor }.thenByDescending { it.occurredAt })
            .take(10)

        // 活跃消费天数与单笔最高消费
        val activeDays = current
            .map { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }
            .distinct()
            .size
        val maxExpense = topExpenses.firstOrNull()

        // 消费趋势分桶
        val buckets = buildTrendBuckets(periodType, window.startDate, window.endDateExclusive, current, zone)

        // 月度日历热力图（仅 MONTH 视图生成）
        val heatmapStartOffset = if (periodType == StatsPeriodType.MONTH) {
            window.startDate.dayOfWeek.value - 1
        } else 0
        val heatmapDays = if (periodType == StatsPeriodType.MONTH) {
            buildMonthHeatmap(window.startDate, window.endDateExclusive, current, today, zone)
        } else emptyList()
        val zeroSpendDays = heatmapDays.count { !it.isFuture && it.amountMinor == 0L }

        return PeriodStatsSummary(
            transactionType = transactionType,
            periodType = periodType,
            periodLabel = window.label,
            currency = activeCurrency,
            availableCurrencies = availableCurrencies,
            totalMinor = totalMinor,
            previousTotalMinor = prevTotalMinor,
            comparableTotalMinor = comparableTotal,
            comparisonLabel = label,
            comparisonDates = range(window.startDate, end) + "  对比  " + range(previousStart, previousEnd),
            previousOnlyCategories = prevByCategory - categories.map { it.primary }.toSet(),
            previousTrend = if (previous.isEmpty()) emptyList() else
                buildTrendBuckets(periodType, previousStart, previousEnd.plusDays(1), previous, zone)
                    .take(if (periodType == StatsPeriodType.YEAR) previousEnd.monthValue
                        else ChronoUnit.DAYS.between(previousStart, previousEnd).toInt() + 1),
            deltaMinor = deltaMinor,
            deltaPercent = deltaPercent,
            dailyAverageMinor = dailyAvgMinor,
            expenseCount = current.size,
            activeDays = activeDays,
            maxExpense = maxExpense,
            categories = categories,
            trendBuckets = buckets,
            merchants = merchants,
            channels = channels,
            topExpenses = topExpenses,
            heatmapDays = heatmapDays,
            heatmapStartOffset = heatmapStartOffset,
            zeroSpendDays = zeroSpendDays,
            elapsedDays = elapsedDays.toInt(),
            trendAverageMinor = trendAverageMinor,
            isCurrentPeriod = isCurrentPeriod
        )
    }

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

    /**
     * 按年度汇总 12 个月的收入 / 支出 / 结余明细表（供总览页年度账单使用）。
     */
    fun computeAnnualReport(
        allExpenses: List<Expense>,
        year: Int,
        currency: String = "CNY",
        zone: ZoneId = ZoneId.systemDefault()
    ): AnnualLedgerReport {
        val yearRecords = allExpenses.filter { exp ->
            if (exp.isRefunded || exp.currency != currency) return@filter false
            Instant.ofEpochMilli(exp.occurredAt).atZone(zone).year == year
        }
        val byMonth = yearRecords.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).monthValue }

        val rows = (12 downTo 1).map { m ->
            val list = byMonth[m].orEmpty()
            val inc = list.filter { it.transactionType == TransactionType.INCOME }.sumOf { it.amountMinor }
            val exp = list.filter { it.transactionType == TransactionType.EXPENSE }.sumOf { it.amountMinor }
            MonthlyLedgerRow(
                month = m,
                incomeMinor = inc,
                expenseMinor = exp,
                balanceMinor = inc - exp,
                count = list.size
            )
        }
        val totalIncome = rows.sumOf { it.incomeMinor }
        val totalExpense = rows.sumOf { it.expenseMinor }
        return AnnualLedgerReport(
            year = year,
            currency = currency,
            totalIncomeMinor = totalIncome,
            totalExpenseMinor = totalExpense,
            totalBalanceMinor = totalIncome - totalExpense,
            months = rows
        )
    }

    private fun buildMonthHeatmap(
        startDate: LocalDate,
        endDateExclusive: LocalDate,
        expenses: List<Expense>,
        today: LocalDate,
        zone: ZoneId
    ): List<CalendarHeatmapDay> {
        val byDate = expenses.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }
        val daysCount = ChronoUnit.DAYS.between(startDate, endDateExclusive).toInt()
        val rawSums = (0 until daysCount).map { idx ->
            val d = startDate.plusDays(idx.toLong())
            val list = byDate[d].orEmpty()
            Triple(d, list, list.sumOf { it.amountMinor })
        }
        val maxDaySum = rawSums.maxOfOrNull { it.third } ?: 0L

        return rawSums.map { (date, list, sum) ->
            val intensity = if (maxDaySum > 0L && sum > 0L) {
                (sum.toFloat() / maxDaySum.toFloat()).coerceIn(0.15f, 1f)
            } else 0f
            CalendarHeatmapDay(
                date = date,
                dayOfMonth = date.dayOfMonth,
                fullLabel = date.format(monthDayFmt),
                amountMinor = sum,
                intensity = intensity,
                isFuture = date.isAfter(today),
                expenses = list
            )
        }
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
                    val shortLabel = if (dayNum == 1 || dayNum % 5 == 0 || dayNum == days) "$dayNum" else ""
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
