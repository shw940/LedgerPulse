package com.solstice.ledger.ui.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PieChartOutline
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.analytics.ExpenseAnalytics
import com.solstice.ledger.domain.analytics.MerchantStat
import com.solstice.ledger.domain.analytics.PrimaryCategoryStat
import com.solstice.ledger.domain.analytics.StatsPeriodType
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.ui.components.AnimatedMoneyText
import com.solstice.ledger.ui.components.DirectionalSlideContent
import com.solstice.ledger.ui.components.LedgerPeriodState
import com.solstice.ledger.ui.components.categoryAccentColors
import com.solstice.ledger.ui.components.pressScaleEffect
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.LedgerSemanticColors
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class TrendChartMode(val label: String) {
    LINE("折线"),
    BAR("柱状"),
    HEATMAP("热力")
}

private enum class RankingDimension(val label: String) {
    CATEGORY("分类"),
    MERCHANT("商户"),
    TOP_BILLS("单笔")
}

private enum class RankingSortMode(val label: String) {
    BY_AMOUNT("按金额"),
    BY_COUNT("按笔数")
}

private data class PeriodNavKey(
    val periodType: StatsPeriodType,
    val offset: Int
) : Comparable<PeriodNavKey> {
    override fun compareTo(other: PeriodNavKey): Int {
        val typeCmp = periodType.ordinal.compareTo(other.periodType.ordinal)
        return if (typeCmp != 0) typeCmp else offset.compareTo(other.offset)
    }
}

private data class StatsContentSnapshot(
    val summary: com.solstice.ledger.domain.analytics.PeriodStatsSummary,
    val annualReport: com.solstice.ledger.domain.analytics.AnnualLedgerReport?,
    val donutSlices: List<DonutSlice>,
    val sortedCategories: List<PrimaryCategoryStat>,
    val sortedMerchants: List<MerchantStat>,
    val categoryColorMap: Map<String, Color>,
    val periodType: StatsPeriodType,
    val transactionType: TransactionType
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    expenses: List<Expense>,
    onExpenseClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val today = LocalDate.now()
    val currentMonth = YearMonth.from(today)
    val sharedMonth by LedgerPeriodState.selectedMonth

    var transactionType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var periodType by remember { mutableStateOf(StatsPeriodType.MONTH) }
    var weekOffset by remember(sharedMonth) {
        mutableIntStateOf(ExpenseAnalytics.defaultWeekOffsetForMonth(sharedMonth, today))
    }
    var yearOffset by remember(sharedMonth.year) {
        mutableIntStateOf(sharedMonth.year - today.year)
    }
    var preferredCurrency by remember { mutableStateOf("CNY") }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showTypeMenu by remember { mutableStateOf(false) }

    var trendMode by remember { mutableStateOf(TrendChartMode.LINE) }
    var selectedBucketIdx by remember { mutableStateOf<Int?>(null) }
    var selectedHeatmapDayIdx by remember { mutableStateOf<Int?>(null) }
    var selectedDonutIdx by remember { mutableStateOf<Int?>(null) }

    var rankingDimension by remember { mutableStateOf(RankingDimension.CATEGORY) }
    var rankingSort by remember { mutableStateOf(RankingSortMode.BY_AMOUNT) }
    var drillDown by remember { mutableStateOf<StatsDrillDown?>(null) }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    val monthOffset = ChronoUnit.MONTHS.between(currentMonth, sharedMonth).toInt()
    val activeOffset = when (periodType) {
        StatsPeriodType.WEEK -> weekOffset
        StatsPeriodType.MONTH -> monthOffset
        StatsPeriodType.YEAR -> yearOffset
    }

    LaunchedEffect(activeOffset, transactionType, preferredCurrency) {
        selectedBucketIdx = null
        selectedHeatmapDayIdx = null
        selectedDonutIdx = null
    }

    val summary = remember(expenses, transactionType, periodType, activeOffset, preferredCurrency, today) {
        ExpenseAnalytics.compute(
            allExpenses = expenses,
            periodType = periodType,
            offset = activeOffset,
            preferredCurrency = preferredCurrency,
            transactionType = transactionType,
            today = today
        )
    }

    val targetYear = today.year + yearOffset
    val annualReport = remember(expenses, targetYear, summary.currency, periodType) {
        if (periodType == StatsPeriodType.YEAR) {
            ExpenseAnalytics.computeAnnualReport(
                allExpenses = expenses,
                year = targetYear,
                currency = summary.currency
            )
        } else {
            null
        }
    }

    val isIncome = transactionType == TransactionType.INCOME
    val incomeColor = LedgerSemanticColors.income()
    val targetAccent = if (isIncome) incomeColor else MaterialTheme.colorScheme.primary
    val accentColorState = animateColorAsState(
        targetValue = targetAccent,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "statsAccent"
    )
    val accentColorProvider = remember(accentColorState) { { accentColorState.value } }
    val onAccentColor = if (isIncome) {
        if (LedgerSemanticColors.isDarkSurface()) Color(0xFF003824) else Color.White
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    val heroAmountColorState = animateColorAsState(
        targetValue = if (isIncome) incomeColor else LedgerSemanticColors.expense(),
        animationSpec = LedgerMotion.fadeSpec(),
        label = "heroAmountColor"
    )
    val heroAmountColorProvider = remember(heroAmountColorState) { { heroAmountColorState.value } }
    val isEmptyStats = summary.expenseCount == 0
    LaunchedEffect(isEmptyStats) {
        if (isEmptyStats) scrollBehavior.state.contentOffset = 0f
    }
    val dividerAlphaProvider = remember(scrollBehavior, isEmptyStats) {
        { if (isEmptyStats) 0f else scrollBehavior.state.overlappedFraction.coerceIn(0f, 1f) }
    }

    // 每个一级分类使用经过主题调和的专属色，使环形图扇区、列表色点、分类图标与进度条视觉呼应
    val colorScheme = MaterialTheme.colorScheme
    val categoryColorMap = remember(summary.categories, transactionType, colorScheme) {
        summary.categories.associate { cat ->
            cat.primary to categoryAccentColors(cat.primary, transactionType, colorScheme).second
        }
    }
    val otherSliceColor = MaterialTheme.colorScheme.outline

    val donutSlices = remember(summary.categories, categoryColorMap, otherSliceColor, summary.totalMinor) {
        if (summary.categories.isEmpty()) {
            emptyList()
        } else if (summary.categories.size <= 6) {
            summary.categories.map { cat ->
                DonutSlice(
                    label = cat.primary,
                    amountMinor = cat.amountMinor,
                    percentage = cat.percentage,
                    count = cat.count,
                    color = categoryColorMap[cat.primary] ?: otherSliceColor,
                    categoryStat = cat,
                    expenses = cat.expenses
                )
            }
        } else {
            val top5 = summary.categories.take(5).map { cat ->
                DonutSlice(
                    label = cat.primary,
                    amountMinor = cat.amountMinor,
                    percentage = cat.percentage,
                    count = cat.count,
                    color = categoryColorMap[cat.primary] ?: otherSliceColor,
                    categoryStat = cat,
                    expenses = cat.expenses
                )
            }
            val rest = summary.categories.drop(5)
            val restSum = rest.sumOf { it.amountMinor }
            val restCount = rest.sumOf { it.count }
            val restPct = if (summary.totalMinor > 0L) restSum.toFloat() / summary.totalMinor.toFloat() else 0f
            val restExpenses = rest.flatMap { it.expenses }.sortedByDescending { it.occurredAt }
            top5 + DonutSlice(
                label = "其他 (${rest.size}类)",
                amountMinor = restSum,
                percentage = restPct,
                count = restCount,
                color = otherSliceColor,
                categoryStat = null,
                expenses = restExpenses
            )
        }
    }

    val sortedCategories = remember(summary.categories, rankingSort) {
        when (rankingSort) {
            RankingSortMode.BY_AMOUNT -> summary.categories
            RankingSortMode.BY_COUNT -> summary.categories.sortedWith(
                compareByDescending<PrimaryCategoryStat> { it.count }.thenByDescending { it.amountMinor }
            )
        }
    }
    val sortedMerchants = remember(summary.merchants, rankingSort) {
        when (rankingSort) {
            RankingSortMode.BY_AMOUNT -> summary.merchants
            RankingSortMode.BY_COUNT -> summary.merchants.sortedWith(
                compareByDescending<MerchantStat> { it.count }.thenByDescending { it.amountMinor }
            )
        }
    }

    val typeArrowRotation by animateFloatAsState(
        targetValue = if (showTypeMenu) 180f else 0f,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "typeMenuArrow"
    )

    val onPrevPeriod: () -> Unit = {
        when (periodType) {
            StatsPeriodType.WEEK -> weekOffset -= 1
            StatsPeriodType.MONTH -> LedgerPeriodState.selectedMonth.value = sharedMonth.minusMonths(1)
            StatsPeriodType.YEAR -> yearOffset -= 1
        }
    }
    val onNextPeriod: () -> Unit = {
        when (periodType) {
            StatsPeriodType.WEEK -> if (weekOffset < 0) weekOffset += 1
            StatsPeriodType.MONTH -> if (sharedMonth.isBefore(currentMonth)) {
                LedgerPeriodState.selectedMonth.value = sharedMonth.plusMonths(1)
            }
            StatsPeriodType.YEAR -> if (yearOffset < 0) yearOffset += 1
        }
    }
    val onReturnCurrent: () -> Unit = {
        when (periodType) {
            StatsPeriodType.WEEK -> weekOffset = 0
            StatsPeriodType.MONTH -> LedgerPeriodState.selectedMonth.value = currentMonth
            StatsPeriodType.YEAR -> yearOffset = 0
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("统计") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface
                ),
                scrollBehavior = scrollBehavior,
                actions = {
                    AnimatedVisibility(
                        visible = !summary.isCurrentPeriod,
                        enter = fadeIn(LedgerMotion.fadeSpec()) + expandHorizontally(LedgerMotion.enterSpec()),
                        exit = fadeOut(LedgerMotion.fadeSpec()) + shrinkHorizontally(LedgerMotion.exitSpec())
                    ) {
                        TextButton(
                            onClick = onReturnCurrent,
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text("回本期", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    if (summary.availableCurrencies.size > 1) {
                        Box {
                            TextButton(
                                onClick = { showCurrencyMenu = true },
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(summary.currency, style = MaterialTheme.typography.labelLarge)
                            }
                            DropdownMenu(
                                expanded = showCurrencyMenu,
                                onDismissRequest = { showCurrencyMenu = false },
                                shape = RoundedCornerShape(16.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                summary.availableCurrencies.forEach { cur ->
                                    val selected = cur == summary.currency
                                    DropdownMenuItem(
                                        text = { Text(cur, style = MaterialTheme.typography.bodyMedium) },
                                        trailingIcon = if (selected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = "已选",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        } else null,
                                        onClick = {
                                            preferredCurrency = cur
                                            showCurrencyMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // 紧凑「支出 ▾ / 收入 ▾」切换（替代原 PrimaryTabRow）
                    Box {
                        TextButton(
                            onClick = { showTypeMenu = true },
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Text(
                                text = transactionType.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isIncome) incomeColor else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "切换收支类型",
                                tint = if (isIncome) incomeColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = typeArrowRotation }
                            )
                        }
                        DropdownMenu(
                            expanded = showTypeMenu,
                            onDismissRequest = { showTypeMenu = false },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            TransactionType.entries.forEach { type ->
                                val selected = transactionType == type
                                val itemColor = if (type == TransactionType.INCOME) {
                                    incomeColor
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = type.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = itemColor
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "已选",
                                                tint = itemColor,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        transactionType = type
                                        showTypeMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 顶栏下方合并单行控制条：左侧 ‹ 2026年12月 ›（方向滑入），右侧紧凑 周 / 月 / 年 分段切换
            StatsPeriodControlBar(
                periodType = periodType,
                activeOffset = activeOffset,
                today = today,
                canGoNext = activeOffset < 0,
                dividerAlphaProvider = dividerAlphaProvider,
                onPrev = onPrevPeriod,
                onNext = onNextPeriod,
                onPeriodTypeChange = { target ->
                    if (periodType != target) {
                        periodType = target
                        selectedBucketIdx = null
                        selectedHeatmapDayIdx = null
                        selectedDonutIdx = null
                        if (target != StatsPeriodType.MONTH && trendMode == TrendChartMode.HEATMAP) {
                            trendMode = TrendChartMode.LINE
                        }
                        when (target) {
                            StatsPeriodType.WEEK -> {
                                weekOffset = ExpenseAnalytics.defaultWeekOffsetForMonth(sharedMonth, today)
                            }
                            StatsPeriodType.YEAR -> {
                                yearOffset = sharedMonth.year - today.year
                            }
                            StatsPeriodType.MONTH -> Unit
                        }
                    }
                }
            )

            // 周期粒度 / 收支类型 / 空态切换使用 AnimatedContent 交叉淡入（contentKey 隔离同态翻月，既无闪白又保留数字滚动与图表插值）
            val contentSnapshot = StatsContentSnapshot(
                summary = summary,
                annualReport = annualReport,
                donutSlices = donutSlices,
                sortedCategories = sortedCategories,
                sortedMerchants = sortedMerchants,
                categoryColorMap = categoryColorMap,
                periodType = periodType,
                transactionType = transactionType
            )
            AnimatedContent(
                targetState = contentSnapshot,
                contentKey = { Triple(it.summary.expenseCount == 0, it.periodType, it.transactionType) },
                transitionSpec = {
                    fadeIn(LedgerMotion.enterSpec()) togetherWith fadeOut(LedgerMotion.exitSpec())
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "statsContentCrossfade"
            ) { frame ->
                val frameSummary = frame.summary
                val frameAnnualReport = frame.annualReport
                val frameDonutSlices = frame.donutSlices
                val frameCategories = frame.sortedCategories
                val frameMerchants = frame.sortedMerchants
                val frameCategoryColors = frame.categoryColorMap

                if (frameSummary.expenseCount == 0) {
                    StatsEmptyState(transactionType = frame.transactionType)
                } else {
                    val topMerchants = remember(frameMerchants) { frameMerchants.take(15) }
                    val supportsSortToggle = rankingDimension == RankingDimension.CATEGORY ||
                        rankingDimension == RankingDimension.MERCHANT

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        // 1. 摘要头卡：合计金额 + 单行环比文字 + 3 个并排小指标（日均 / 笔数 / 最大一笔）
                        item(key = "hero") {
                            StatsHeroSummaryCard(
                                summary = frameSummary,
                                periodType = frame.periodType,
                                transactionType = frame.transactionType,
                                amountColorProvider = heroAmountColorProvider,
                                onMaxExpenseClick = { id -> onExpenseClick(id) }
                            )
                        }

                        // 2. 趋势区（折线 / 柱状 / 月度日历热力图，全页统一日均口径）
                        item(key = "trend_section") {
                            Spacer(Modifier.height(16.dp))
                            StatsTrendSection(
                                summary = frameSummary,
                                periodType = frame.periodType,
                                transactionType = frame.transactionType,
                                trendMode = trendMode,
                                selectedBucketIdx = selectedBucketIdx,
                                selectedHeatmapDayIdx = selectedHeatmapDayIdx,
                                accentColorProvider = accentColorProvider,
                                onAccentColor = onAccentColor,
                                onTrendModeChange = { trendMode = it },
                                onSelectBucket = { idx -> selectedBucketIdx = idx },
                                onDrillDownBucket = { idx ->
                                    val bucket = frameSummary.trendBuckets.getOrNull(idx)
                                    if (bucket != null && bucket.expenses.isNotEmpty()) {
                                        drillDown = StatsDrillDown.Bucket(
                                            title = bucket.fullLabel,
                                            subtitle = "${bucket.expenses.size} 笔${frame.transactionType.label}",
                                            amountMinor = bucket.amountMinor,
                                            expenses = bucket.expenses,
                                            currency = frameSummary.currency,
                                            type = frame.transactionType,
                                            singleDay = frame.periodType != StatsPeriodType.YEAR
                                        )
                                    }
                                },
                                onSelectHeatmapDay = { idx ->
                                    selectedHeatmapDayIdx = idx
                                    val day = frameSummary.heatmapDays.getOrNull(idx)
                                    if (day != null && day.expenses.isNotEmpty()) {
                                        drillDown = StatsDrillDown.Bucket(
                                            title = day.fullLabel,
                                            subtitle = "${day.expenses.size} 笔${frame.transactionType.label}",
                                            amountMinor = day.amountMinor,
                                            expenses = day.expenses,
                                            currency = frameSummary.currency,
                                            type = frame.transactionType,
                                            singleDay = true
                                        )
                                    }
                                }
                            )
                        }

                        // 3. 年视图专属：12 个月收支表（紧接趋势区之后）
                        if (frame.periodType == StatsPeriodType.YEAR && frameAnnualReport != null) {
                            item(key = "annual_table_section") {
                                Spacer(Modifier.height(16.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "月度收支表",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "单位：${MoneyFormatters.currencyChipLabel(frameAnnualReport.currency)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    AnnualLedgerTableCard(
                                        report = frameAnnualReport,
                                        currentMonth = currentMonth,
                                        onMonthClick = { row ->
                                            val zone = ZoneId.systemDefault()
                                            val monthRecords = expenses
                                                .filter { exp ->
                                                    if (exp.currency != frameAnnualReport.currency) return@filter false
                                                    val zdt = Instant.ofEpochMilli(exp.occurredAt).atZone(zone)
                                                    zdt.year == frameAnnualReport.year && zdt.monthValue == row.month
                                                }
                                                .sortedByDescending { it.occurredAt }
                                            if (monthRecords.isNotEmpty()) {
                                                drillDown = StatsDrillDown.Bucket(
                                                    title = "${frameAnnualReport.year}年${row.month}月",
                                                    subtitle = "收入 ${MoneyFormatters.formatAmount(row.incomeMinor, frameAnnualReport.currency)} · 支出 ${MoneyFormatters.formatAmount(row.expenseMinor, frameAnnualReport.currency)}",
                                                    amountMinor = row.balanceMinor,
                                                    expenses = monthRecords,
                                                    currency = frameAnnualReport.currency,
                                                    type = frame.transactionType,
                                                    singleDay = false,
                                                    mixedTypes = true
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        // 4. 构成与排行统一分区头（3 段：分类 / 商户 / 单笔 + 行尾轻量排序图标按钮）
                        item(key = "ranking_header") {
                            Spacer(Modifier.height(16.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .padding(start = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${frame.transactionType.label}构成与排行",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    AnimatedVisibility(
                                        visible = supportsSortToggle,
                                        enter = fadeIn(LedgerMotion.fadeSpec()),
                                        exit = fadeOut(LedgerMotion.fadeSpec())
                                    ) {
                                        TextButton(
                                            onClick = {
                                                rankingSort = if (rankingSort == RankingSortMode.BY_AMOUNT) {
                                                    RankingSortMode.BY_COUNT
                                                } else {
                                                    RankingSortMode.BY_AMOUNT
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.SwapVert,
                                                contentDescription = "切换排序",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = rankingSort.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                    RankingDimension.entries.forEachIndexed { idx, dim ->
                                        SegmentedButton(
                                            selected = rankingDimension == dim,
                                            onClick = { rankingDimension = dim },
                                            shape = SegmentedButtonDefaults.itemShape(
                                                index = idx,
                                                count = RankingDimension.entries.size
                                            )
                                        ) {
                                            Text(
                                                text = dim.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                        }

                        // 5. 构成环形图 + 排行虚拟化列表（支持 Modifier.animateItem）
                        when (rankingDimension) {
                            RankingDimension.CATEGORY -> {
                                if (frameDonutSlices.isNotEmpty()) {
                                    item(key = "donut_card_header") {
                                        val topShape: Shape = if (frameCategories.isEmpty()) {
                                            MaterialTheme.shapes.large
                                        } else {
                                            RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                                        }
                                        Surface(
                                            shape = topShape,
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .animateItem(
                                                    fadeInSpec = LedgerMotion.fadeSpec(),
                                                    placementSpec = LedgerMotion.itemPlacement,
                                                    fadeOutSpec = LedgerMotion.fadeSpec()
                                                )
                                        ) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 16.dp, bottom = 12.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    InteractiveCategoryDonutChart(
                                                        slices = frameDonutSlices,
                                                        selectedIdx = selectedDonutIdx,
                                                        totalMinor = frameSummary.totalMinor,
                                                        totalCategoryCount = frameSummary.categories.size,
                                                        currency = frameSummary.currency,
                                                        typeLabel = "总${frame.transactionType.label}",
                                                        amountColorProvider = heroAmountColorProvider,
                                                        onSliceTap = { idx ->
                                                            if (selectedDonutIdx == idx) {
                                                                val slice = frameDonutSlices.getOrNull(idx)
                                                                if (slice != null) {
                                                                    drillDown = slice.toDrillDown(
                                                                        currency = frameSummary.currency,
                                                                        type = frame.transactionType
                                                                    )
                                                                }
                                                            } else {
                                                                selectedDonutIdx = idx
                                                            }
                                                        },
                                                        onCenterClick = {
                                                            val activeSlice = selectedDonutIdx?.let { frameDonutSlices.getOrNull(it) }
                                                            if (activeSlice != null) {
                                                                drillDown = activeSlice.toDrillDown(
                                                                    currency = frameSummary.currency,
                                                                    type = frame.transactionType
                                                                )
                                                            } else {
                                                                val allPeriodExpenses = frameSummary.categories
                                                                    .flatMap { it.expenses }
                                                                    .sortedByDescending { it.occurredAt }
                                                                if (allPeriodExpenses.isNotEmpty()) {
                                                                    drillDown = StatsDrillDown.Bucket(
                                                                        title = frameSummary.periodLabel,
                                                                        subtitle = "${frameSummary.expenseCount} 笔${frame.transactionType.label}",
                                                                        amountMinor = frameSummary.totalMinor,
                                                                        expenses = allPeriodExpenses,
                                                                        currency = frameSummary.currency,
                                                                        type = frame.transactionType,
                                                                        singleDay = false
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                                if (frameCategories.isNotEmpty()) {
                                                    HorizontalDivider(
                                                        modifier = Modifier.padding(horizontal = 16.dp),
                                                        thickness = 0.5.dp,
                                                        color = MaterialTheme.colorScheme.outlineVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                itemsIndexed(
                                    items = frameCategories,
                                    key = { _, stat -> "cat_${stat.primary}" }
                                ) { idx, stat ->
                                    val isLast = idx == frameCategories.lastIndex
                                    val sliceIdx = frameDonutSlices.indexOfFirst { it.categoryStat?.primary == stat.primary }
                                        .let { found ->
                                            if (found >= 0) found
                                            else if (frameDonutSlices.size == 6 && frameDonutSlices.last().categoryStat == null) 5
                                            else -1
                                        }
                                    val sliceColor = if (sliceIdx in frameDonutSlices.indices) {
                                        frameDonutSlices[sliceIdx].color
                                    } else {
                                        frameCategoryColors[stat.primary] ?: otherSliceColor
                                    }
                                    val isHighlighted = selectedDonutIdx != null && selectedDonutIdx == sliceIdx
                                    val itemShape: Shape = when {
                                        frameDonutSlices.isEmpty() && idx == 0 && isLast -> MaterialTheme.shapes.large
                                        frameDonutSlices.isEmpty() && idx == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                                        isLast -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
                                        else -> RectangleShape
                                    }

                                    Surface(
                                        shape = itemShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateItem(
                                                fadeInSpec = LedgerMotion.fadeSpec(),
                                                placementSpec = LedgerMotion.itemPlacement,
                                                fadeOutSpec = LedgerMotion.fadeSpec()
                                            )
                                    ) {
                                        Column {
                                            CategoryRankingListItem(
                                                stat = stat,
                                                currency = frameSummary.currency,
                                                transactionType = frame.transactionType,
                                                sliceColor = sliceColor,
                                                isHighlighted = isHighlighted,
                                                onClick = {
                                                    if (sliceIdx >= 0) {
                                                        selectedDonutIdx = sliceIdx
                                                    }
                                                    drillDown = StatsDrillDown.Category(
                                                        stat = stat,
                                                        currency = frameSummary.currency,
                                                        type = frame.transactionType
                                                    )
                                                }
                                            )
                                            if (!isLast) {
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                                                    thickness = 0.5.dp,
                                                    color = MaterialTheme.colorScheme.outlineVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            RankingDimension.MERCHANT -> {
                                itemsIndexed(
                                    items = topMerchants,
                                    key = { _, stat -> "merchant_${stat.merchant}" }
                                ) { idx, stat ->
                                    val isFirst = idx == 0
                                    val isLast = idx == topMerchants.lastIndex
                                    val itemShape = groupedCardItemShape(isFirst = isFirst, isLast = isLast)

                                    Surface(
                                        shape = itemShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateItem(
                                                fadeInSpec = LedgerMotion.fadeSpec(),
                                                placementSpec = LedgerMotion.itemPlacement,
                                                fadeOutSpec = LedgerMotion.fadeSpec()
                                            )
                                    ) {
                                        Column {
                                            MerchantRankingListItem(
                                                stat = stat,
                                                currency = frameSummary.currency,
                                                transactionType = frame.transactionType,
                                                progressColorProvider = accentColorProvider,
                                                onClick = {
                                                    drillDown = StatsDrillDown.Merchant(
                                                        stat = stat,
                                                        currency = frameSummary.currency,
                                                        type = frame.transactionType
                                                    )
                                                }
                                            )
                                            if (!isLast) {
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                                                    thickness = 0.5.dp,
                                                    color = MaterialTheme.colorScheme.outlineVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            RankingDimension.TOP_BILLS -> {
                                itemsIndexed(
                                    items = frameSummary.topExpenses,
                                    key = { _, exp -> "bill_${exp.id}" }
                                ) { idx, exp ->
                                    val isFirst = idx == 0
                                    val isLast = idx == frameSummary.topExpenses.lastIndex
                                    val itemShape = groupedCardItemShape(isFirst = isFirst, isLast = isLast)

                                    Surface(
                                        shape = itemShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateItem(
                                                fadeInSpec = LedgerMotion.fadeSpec(),
                                                placementSpec = LedgerMotion.itemPlacement,
                                                fadeOutSpec = LedgerMotion.fadeSpec()
                                            )
                                    ) {
                                        Column {
                                            TopBillRankingListItem(
                                                rank = idx + 1,
                                                expense = exp,
                                                onClick = { onExpenseClick(exp.id) }
                                            )
                                            if (!isLast) {
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                                                    thickness = 0.5.dp,
                                                    color = MaterialTheme.colorScheme.outlineVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val currentDrill = drillDown
    if (currentDrill != null) {
        ModalBottomSheet(onDismissRequest = { drillDown = null }) {
            StatsDrillDownSheetContent(
                drillDown = currentDrill,
                onExpenseClick = { id ->
                    drillDown = null
                    onExpenseClick(id)
                }
            )
        }
    }
}

private fun DonutSlice.toDrillDown(currency: String, type: TransactionType): StatsDrillDown {
    val cat = categoryStat
    return if (cat != null) {
        StatsDrillDown.Category(stat = cat, currency = currency, type = type)
    } else {
        StatsDrillDown.Bucket(
            title = label,
            subtitle = "$count 笔 · 占 ${(percentage * 100f).roundToInt()}%",
            amountMinor = amountMinor,
            expenses = expenses,
            currency = currency,
            type = type,
            singleDay = false
        )
    }
}

private fun groupedCardItemShape(isFirst: Boolean, isLast: Boolean): Shape = when {
    isFirst && isLast -> RoundedCornerShape(16.dp)
    isFirst -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    isLast -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
    else -> RectangleShape
}

@Composable
private fun StatsPeriodControlBar(
    periodType: StatsPeriodType,
    activeOffset: Int,
    today: LocalDate,
    canGoNext: Boolean,
    dividerAlphaProvider: () -> Float,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPeriodTypeChange: (StatsPeriodType) -> Unit
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val alpha = dividerAlphaProvider()
                if (alpha > 0.005f) {
                    val strokeWidth = 0.5.dp.toPx()
                    val y = size.height - strokeWidth / 2f
                    drawLine(
                        color = dividerColor.copy(alpha = alpha),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokeWidth
                    )
                }
            }
            .padding(start = 4.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            IconButton(onClick = onPrev) {
                Icon(
                    imageVector = Icons.Rounded.ChevronLeft,
                    contentDescription = "上一周期",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            DirectionalSlideContent(
                target = PeriodNavKey(periodType = periodType, offset = activeOffset),
                modifier = Modifier.weight(1f)
            ) { key ->
                Text(
                    text = ExpenseAnalytics.periodLabel(key.periodType, key.offset, today = today),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            IconButton(
                onClick = onNext,
                enabled = canGoNext
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "下一周期",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = if (canGoNext) 1f else 0.32f
                    )
                )
            }
        }

        Spacer(Modifier.width(4.dp))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.wrapContentWidth()) {
            StatsPeriodType.entries.forEachIndexed { idx, type ->
                SegmentedButton(
                    selected = periodType == type,
                    onClick = { onPeriodTypeChange(type) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = idx,
                        count = StatsPeriodType.entries.size
                    ),
                    modifier = Modifier.widthIn(min = 48.dp),
                    icon = {}
                ) {
                    Text(
                        text = type.label,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsEmptyState(transactionType: TransactionType) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PieChartOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp)
                )
            }
            Text(
                text = "当前周期暂无${transactionType.label}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HeroTotalAmountText(
    amountMinor: Long,
    currency: String,
    colorProvider: () -> Color
) {
    AnimatedMoneyText(
        amountMinor = amountMinor,
        currency = currency,
        style = MaterialTheme.typography.displaySmall,
        color = colorProvider()
    )
}

@Composable
private fun StatsHeroSummaryCard(
    summary: com.solstice.ledger.domain.analytics.PeriodStatsSummary,
    periodType: StatsPeriodType,
    transactionType: TransactionType,
    amountColorProvider: () -> Color,
    onMaxExpenseClick: (Long) -> Unit
) {
    val prevLabel = when (periodType) {
        StatsPeriodType.WEEK -> "较上周"
        StatsPeriodType.MONTH -> "较上月"
        StatsPeriodType.YEAR -> "较上年"
    }
    val deltaText = summary.deltaPercent?.let { pct ->
        val rounded = abs(pct).roundToInt()
        when {
            rounded == 0 -> "$prevLabel 持平"
            summary.deltaMinor >= 0L -> "$prevLabel ↑${rounded}%"
            else -> "$prevLabel ↓${rounded}%"
        }
    }
    val deltaColor = if (transactionType == TransactionType.INCOME && summary.deltaMinor > 0L) {
        LedgerSemanticColors.income()
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "总${transactionType.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HeroTotalAmountText(
                    amountMinor = summary.totalMinor,
                    currency = summary.currency,
                    colorProvider = amountColorProvider
                )
                AnimatedVisibility(
                    visible = deltaText != null,
                    enter = fadeIn(LedgerMotion.fadeSpec()) + expandVertically(LedgerMotion.enterSpec()),
                    exit = fadeOut(LedgerMotion.fadeSpec()) + shrinkVertically(LedgerMotion.exitSpec())
                ) {
                    if (deltaText != null) {
                        Text(
                            text = deltaText,
                            style = MaterialTheme.typography.labelMedium,
                            color = deltaColor,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )

            // 3 个并排小指标（日均 / 笔数 / 最大一笔），无卡片套卡片，细竖线分隔
            val maxExpense = summary.maxExpense
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeroCompactMetric(
                    label = "日均",
                    value = MoneyFormatters.formatAmount(summary.dailyAverageMinor, summary.currency),
                    onClick = null,
                    modifier = Modifier.weight(1f)
                )
                MetricVerticalDivider()
                HeroCompactMetric(
                    label = "笔数",
                    value = "${summary.expenseCount} 笔",
                    onClick = null,
                    modifier = Modifier.weight(0.82f)
                )
                MetricVerticalDivider()
                HeroCompactMetric(
                    label = if (maxExpense != null) "最大一笔 ›" else "最大一笔",
                    value = maxExpense?.let {
                        MoneyFormatters.formatAmount(it.amountMinor, summary.currency)
                    } ?: "—",
                    onClick = maxExpense?.let { exp -> { onMaxExpenseClick(exp.id) } },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun MetricVerticalDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .width(0.5.dp)
            .height(28.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

@Composable
private fun HeroCompactMetric(
    label: String,
    value: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickableMod = if (onClick != null) {
        Modifier
            .clip(MaterialTheme.shapes.small)
            .pressScaleEffect(interactionSource, pressedScale = 0.96f)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            )
            .padding(horizontal = 4.dp, vertical = 4.dp)
    } else {
        Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
    }

    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(clickableMod),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatsTrendSection(
    summary: com.solstice.ledger.domain.analytics.PeriodStatsSummary,
    periodType: StatsPeriodType,
    transactionType: TransactionType,
    trendMode: TrendChartMode,
    selectedBucketIdx: Int?,
    selectedHeatmapDayIdx: Int?,
    accentColorProvider: () -> Color,
    onAccentColor: Color,
    onTrendModeChange: (TrendChartMode) -> Unit,
    onSelectBucket: (Int) -> Unit,
    onDrillDownBucket: (Int) -> Unit,
    onSelectHeatmapDay: (Int) -> Unit
) {
    val effectiveMode = if (periodType != StatsPeriodType.MONTH && trendMode == TrendChartMode.HEATMAP) {
        TrendChartMode.LINE
    } else {
        trendMode
    }
    val targetIconAccent = if (transactionType == TransactionType.INCOME) {
        LedgerSemanticColors.income()
    } else {
        MaterialTheme.colorScheme.primary
    }
    val availableModes = remember(periodType) {
        if (periodType == StatsPeriodType.MONTH) {
            listOf(TrendChartMode.LINE, TrendChartMode.BAR, TrendChartMode.HEATMAP)
        } else {
            listOf(TrendChartMode.LINE, TrendChartMode.BAR)
        }
    }
    val maxBucket = remember(summary.trendBuckets) {
        summary.trendBuckets.maxByOrNull { it.amountMinor }
    }
    val avgPrefix = if (periodType == StatsPeriodType.YEAR) "月均" else "日均"

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when {
                    effectiveMode == TrendChartMode.HEATMAP -> "本月${transactionType.label}热力"
                    periodType == StatsPeriodType.WEEK -> "每日${transactionType.label}趋势"
                    periodType == StatsPeriodType.MONTH -> "本月${transactionType.label}趋势"
                    else -> "月度${transactionType.label}趋势"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )

            // 轻量图标按钮切换趋势视图（无冗余大药丸）
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                availableModes.forEach { mode ->
                    val isSelected = effectiveMode == mode
                    val modeIcon = when (mode) {
                        TrendChartMode.LINE -> Icons.AutoMirrored.Rounded.ShowChart
                        TrendChartMode.BAR -> Icons.Rounded.BarChart
                        TrendChartMode.HEATMAP -> Icons.Rounded.CalendarMonth
                    }
                    val iconBg by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        } else {
                            Color.Transparent
                        },
                        animationSpec = LedgerMotion.fadeSpec(),
                        label = "trendModeBg"
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (isSelected) targetIconAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = LedgerMotion.fadeSpec(),
                        label = "trendModeTint"
                    )
                    IconButton(onClick = { onTrendModeChange(mode) }) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(iconBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = modeIcon,
                                contentDescription = mode.label,
                                tint = iconTint,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            AnimatedContent(
                targetState = effectiveMode,
                transitionSpec = {
                    fadeIn(LedgerMotion.enterSpec()) togetherWith
                        fadeOut(LedgerMotion.exitSpec()) using
                        SizeTransform { _, _ -> LedgerMotion.sizeChange }
                },
                label = "trendModeCrossfade"
            ) { mode ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (mode == TrendChartMode.HEATMAP) {
                        val chosenDay = selectedHeatmapDayIdx?.let { summary.heatmapDays.getOrNull(it) }
                        ChartCalloutBanner(
                            title = chosenDay?.fullLabel ?: "点击日期查看当日明细",
                            valueText = chosenDay?.let {
                                if (it.amountMinor > 0L) {
                                    "${MoneyFormatters.formatAmount(it.amountMinor, summary.currency)} · ${it.expenses.size} 笔"
                                } else {
                                    "当日无${transactionType.label}"
                                }
                            } ?: "0${transactionType.label} ${summary.zeroSpendDays} 天",
                            accentColorProvider = accentColorProvider,
                            canDrillDown = chosenDay != null && chosenDay.expenses.isNotEmpty(),
                            onDrillDown = {
                                if (selectedHeatmapDayIdx != null) {
                                    onSelectHeatmapDay(selectedHeatmapDayIdx)
                                }
                            }
                        )

                        MonthCalendarHeatmap(
                            days = summary.heatmapDays,
                            startOffset = summary.heatmapStartOffset,
                            selectedIdx = selectedHeatmapDayIdx,
                            accentColorProvider = accentColorProvider,
                            onAccentColor = onAccentColor,
                            onSelectDay = onSelectHeatmapDay
                        )
                    } else {
                        val activeBucket = selectedBucketIdx?.let { summary.trendBuckets.getOrNull(it) }
                        val avgFormatted = MoneyFormatters.formatAmount(summary.trendAverageMinor, summary.currency)
                        val calloutTitle = activeBucket?.fullLabel
                            ?: if (maxBucket != null && maxBucket.amountMinor > 0L) {
                                "峰值 ${maxBucket.fullLabel}"
                            } else {
                                "${avgPrefix}参考"
                            }
                        val calloutValue = when {
                            activeBucket != null && activeBucket.amountMinor > 0L ->
                                "${MoneyFormatters.formatAmount(activeBucket.amountMinor, summary.currency)} · ${activeBucket.expenses.size} 笔"
                            activeBucket != null ->
                                "无${transactionType.label}记录"
                            maxBucket != null && maxBucket.amountMinor > 0L ->
                                "${MoneyFormatters.formatAmount(maxBucket.amountMinor, summary.currency)} · $avgPrefix $avgFormatted"
                            else ->
                                "$avgPrefix $avgFormatted"
                        }

                        ChartCalloutBanner(
                            title = calloutTitle,
                            valueText = calloutValue,
                            accentColorProvider = accentColorProvider,
                            canDrillDown = activeBucket != null && activeBucket.expenses.isNotEmpty(),
                            onDrillDown = {
                                if (selectedBucketIdx != null) {
                                    onDrillDownBucket(selectedBucketIdx)
                                }
                            }
                        )

                        if (mode == TrendChartMode.LINE) {
                            InteractiveTrendLineChart(
                                buckets = summary.trendBuckets,
                                selectedIdx = selectedBucketIdx,
                                averageMinor = summary.trendAverageMinor,
                                lineColorProvider = accentColorProvider,
                                onSelectIndex = onSelectBucket,
                                onDrillDownIndex = onDrillDownBucket
                            )
                        } else {
                            InteractiveTrendBarChart(
                                buckets = summary.trendBuckets,
                                selectedIdx = selectedBucketIdx,
                                averageMinor = summary.trendAverageMinor,
                                barColorProvider = accentColorProvider,
                                onSelectIndex = onSelectBucket,
                                onDrillDownIndex = onDrillDownBucket
                            )
                        }
                    }
                }
            }
        }
    }
}
