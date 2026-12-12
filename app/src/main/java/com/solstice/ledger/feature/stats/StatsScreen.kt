package com.solstice.ledger.feature.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PieChartOutline
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.AnimatedMoneyText
import com.solstice.ledger.core.design.DirectionalSlideContent
import com.solstice.ledger.core.design.MonthPickerSheet
import com.solstice.ledger.core.design.categoryAccentColors
import com.solstice.ledger.core.design.pressScaleEffect
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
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
    val summary: PeriodStatsSummary,
    val annualReport: AnnualLedgerReport?,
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
    selectedMonth: YearMonth,
    onSelectMonth: (YearMonth) -> Unit,
    expenses: List<Expense>,
    onExpenseClick: (Long) -> Unit,
    onAddExpense: (TransactionType) -> Unit,
    modifier: Modifier = Modifier
) {
    val today = LocalDate.now()
    val currentMonth = YearMonth.from(today)

    var transactionType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var periodType by remember { mutableStateOf(StatsPeriodType.MONTH) }
    val selection = remember(selectedMonth) { StatsPeriodSelection(selectedMonth, today) }
    var preferredCurrency by remember { mutableStateOf("CNY") }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showTypeMenu by remember { mutableStateOf(false) }
    var showPeriodPicker by remember { mutableStateOf(false) }

    var compareLastYear by remember { mutableStateOf(false) }
    var showComparison by remember { mutableStateOf(false) }
    var trendMode by remember { mutableStateOf(TrendChartMode.LINE) }
    var selectedBucketIdx by remember { mutableStateOf<Int?>(null) }
    var selectedHeatmapDayIdx by remember { mutableStateOf<Int?>(null) }
    var selectedDonutIdx by remember { mutableStateOf<Int?>(null) }

    var rankingDimension by remember { mutableStateOf(RankingDimension.CATEGORY) }
    var rankingSort by remember { mutableStateOf(RankingSortMode.BY_AMOUNT) }
    var drillDown by remember { mutableStateOf<StatsDrillDown?>(null) }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    val activeOffset = selection.offset(periodType, today)

    LaunchedEffect(activeOffset, periodType, transactionType, preferredCurrency, compareLastYear) {
        selectedBucketIdx = null
        selectedHeatmapDayIdx = null
        selectedDonutIdx = null
    }

    val summary = remember(expenses, transactionType, periodType, activeOffset, preferredCurrency, today, compareLastYear) {
        ExpenseAnalytics.compute(
            allExpenses = expenses,
            periodType = periodType,
            offset = activeOffset,
            preferredCurrency = preferredCurrency,
            compareLastYear = compareLastYear,
            transactionType = transactionType,
            today = today
        )
    }

    val targetYear = selection.year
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

    fun selectPeriod(offset: Int) {
        selection.select(periodType, offset, today, onSelectMonth)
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
                        val returnLabel = if (periodType == StatsPeriodType.YEAR) "回到今年" else "回${periodType.currentLabel}"
                        if (summary.availableCurrencies.size > 1 || LocalDensity.current.fontScale > 1.4f) {
                            IconButton(onClick = { selectPeriod(0) }) {
                                Icon(Icons.Rounded.Today, contentDescription = returnLabel, tint = colorScheme.primary)
                            }
                        } else {
                            TextButton(
                                onClick = { selectPeriod(0) },
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(returnLabel, style = MaterialTheme.typography.labelLarge)
                            }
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
            StatsPeriodControlBar(
                periodType = periodType,
                activeOffset = activeOffset,
                today = today,
                dividerAlphaProvider = dividerAlphaProvider,
                onPrev = { selectPeriod(activeOffset - 1) },
                onNext = { selectPeriod(activeOffset + 1) },
                onPickPeriod = { showPeriodPicker = true },
                onPeriodTypeChange = { target ->
                    if (periodType != target) {
                        periodType = target
                        selectedBucketIdx = null
                        selectedHeatmapDayIdx = null
                        selectedDonutIdx = null
                        if (target != StatsPeriodType.MONTH && trendMode == TrendChartMode.HEATMAP) {
                            trendMode = TrendChartMode.LINE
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
                    val latestOffset = remember(expenses, frame.periodType, frame.transactionType, today) {
                        ExpenseAnalytics.latestPeriodOffset(expenses, frame.periodType, frame.transactionType, today)
                    }
                    StatsEmptyState(
                        summary = frameSummary,
                        onChangeComparison = { compareLastYear = it },
                        latestPeriod = latestOffset?.let { ExpenseAnalytics.periodLabel(frame.periodType, it, today) },
                        onAction = {
                            if (latestOffset != null) selectPeriod(latestOffset)
                            else onAddExpense(frame.transactionType)
                        }
                    )
                } else {
                    val topMerchants = remember(frameMerchants) { frameMerchants.take(15) }
                    val supportsSortToggle = rankingDimension == RankingDimension.CATEGORY ||
                        rankingDimension == RankingDimension.MERCHANT

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        // 1. 摘要头卡：合计金额 + 同期区间与差额 + 3 个并排小指标（日均 / 笔数 / 最大一笔）
                        item(key = "hero") {
                            StatsHeroSummaryCard(
                                onChangeComparison = { compareLastYear = it },
                                summary = frameSummary,
                                transactionType = frame.transactionType,
                                amountColorProvider = heroAmountColorProvider,
                                onMaxExpenseClick = { id -> onExpenseClick(id) }
                            )
                        }

                        // 2. 趋势区（折线 / 柱状 / 月度日历热力图，全页统一日均口径）
                        item(key = "trend_section") {
                            Spacer(Modifier.height(16.dp))
                            StatsTrendSection(
                                showComparison = showComparison,
                                onShowComparison = { showComparison = it },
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
                                if (frameSummary.previousOnlyCategories.isNotEmpty()) {
                                    item(key = "previous_categories") {
                                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("仅${frameSummary.comparisonLabel}有记录", style = MaterialTheme.typography.labelLarge)
                                            frameSummary.previousOnlyCategories.forEach { (name, amount) ->
                                                Text("$name  ·  ${comparisonText(-amount, frameSummary.currency, frame.transactionType)}",
                                                    style = MaterialTheme.typography.bodyMedium)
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

    if (showPeriodPicker) {
        val dismiss = { showPeriodPicker = false }
        when (periodType) {
            StatsPeriodType.WEEK -> WeekPickerSheet(
                selected = selection.weekStart,
                today = today,
                onSelect = { selectPeriod(ExpenseAnalytics.weekOffsetForDate(it, today)) },
                onDismiss = dismiss
            )
            StatsPeriodType.MONTH -> MonthPickerSheet(
                selected = selectedMonth,
                maxMonth = currentMonth,
                onSelect = onSelectMonth,
                onDismiss = dismiss
            )
            StatsPeriodType.YEAR -> YearPickerSheet(
                selected = selection.year,
                currentYear = today.year,
                onSelect = { selectPeriod(it - today.year) },
                onDismiss = dismiss
            )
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
    dividerAlphaProvider: () -> Float,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPickPeriod: () -> Unit,
    onPeriodTypeChange: (StatsPeriodType) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val alpha = dividerAlphaProvider()
                if (alpha > 0.005f) {
                    val strokeWidth = 0.5.dp.toPx()
                    val y = size.height - strokeWidth / 2f
                    drawLine(
                        color = scheme.outlineVariant.copy(alpha = alpha),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokeWidth
                    )
                }
            }
            .padding(top = 4.dp)
    ) {
        // 保留完整的 48dp 点击区，选中底色略微内收。
        Row(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .clip(CircleShape)
                .background(scheme.surfaceContainerHighest)
                .selectableGroup()
        ) {
            StatsPeriodType.entries.forEach { type ->
                val selected = type == periodType
                val background by animateColorAsState(
                    targetValue = if (selected) scheme.surfaceContainer else Color.Transparent,
                    animationSpec = LedgerMotion.fadeSpec(),
                    label = "periodSelection"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onPeriodTypeChange(type) })
                        .padding(4.dp)
                        .background(background, CircleShape)
                        .heightIn(min = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = type.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (selected) scheme.primary else scheme.onSurfaceVariant
                    )
                }
            }
        }

        // 日期独占一行，极窄屏或大字体时允许周区间自然换行。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
        ) {
            IconButton(onClick = onPrev) {
                Icon(
                    imageVector = Icons.Rounded.ChevronLeft,
                    contentDescription = "上一${periodType.label}",
                    tint = scheme.onSurfaceVariant
                )
            }
            DirectionalSlideContent(
                target = PeriodNavKey(periodType = periodType, offset = activeOffset),
                modifier = Modifier.weight(1f)
            ) { key ->
                val pickerLabel = when (key.periodType) {
                    StatsPeriodType.WEEK -> "选择周"
                    StatsPeriodType.MONTH -> "选择月份"
                    StatsPeriodType.YEAR -> "选择年份"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(role = Role.Button, onClickLabel = pickerLabel, onClick = onPickPeriod)
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = ExpenseAnalytics.periodLabel(key.periodType, key.offset, today = today),
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 2.dp).size(18.dp)
                    )
                }
            }
            val canGoNext = activeOffset < 0
            IconButton(
                onClick = onNext,
                enabled = canGoNext
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "下一${periodType.label}",
                    tint = scheme.onSurfaceVariant.copy(
                        alpha = if (canGoNext) 1f else 0.32f
                    )
                )
            }
        }
    }
}

@Composable
private fun StatsEmptyState(
    onChangeComparison: (Boolean) -> Unit,
    summary: PeriodStatsSummary,
    latestPeriod: String?,
    onAction: () -> Unit
) {
    val type = summary.transactionType.label
    val period = if (summary.isCurrentPeriod) summary.periodType.currentLabel else "该${summary.periodType.label}"
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.size(64.dp).background(scheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PieChartOutline,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(32.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "${period}暂无${type}",
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (latestPeriod != null) "最近一笔${type}在 $latestPeriod" else "记账后可查看${type}趋势和分类占比",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        if (latestPeriod != null) {
            PeriodComparison(summary, onChangeComparison)
            Spacer(Modifier.height(16.dp))
        }
        FilledTonalButton(onClick = onAction) {
            Icon(
                imageVector = if (latestPeriod != null) Icons.Rounded.History else Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (latestPeriod != null) "查看最近一期" else "记一笔${type}",
                textAlign = TextAlign.Center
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
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 按最终金额选字阶，滚动数字时保持字号稳定。
        val amount = MoneyFormatters.formatAmount(amountMinor, currency)
        val measurer = rememberTextMeasurer()
        val type = MaterialTheme.typography
        val style = listOf(type.displaySmall, type.headlineMedium, type.titleLarge)
            .firstOrNull { measurer.measure(amount, it).size.width <= constraints.maxWidth }
            ?: type.titleMedium
        AnimatedMoneyText(
            amountMinor = amountMinor,
            currency = currency,
            style = style,
            color = colorProvider(),
            modifier = Modifier.horizontalScroll(rememberScrollState())
        )
    }
}

@Composable
private fun StatsHeroSummaryCard(
    onChangeComparison: (Boolean) -> Unit,
    summary: PeriodStatsSummary,
    transactionType: TransactionType,
    amountColorProvider: () -> Color,
    onMaxExpenseClick: (Long) -> Unit
) {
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "总${transactionType.label}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                HeroTotalAmountText(
                    amountMinor = summary.totalMinor,
                    currency = summary.currency,
                    colorProvider = amountColorProvider
                )
                PeriodComparison(summary, onChangeComparison)
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )

            HeroMetrics(summary, onMaxExpenseClick)
        }
    }
}

private data class HeroMetric(val label: String, val value: String, val onClick: (() -> Unit)? = null)

@Composable
private fun HeroMetrics(summary: PeriodStatsSummary, onMaxExpenseClick: (Long) -> Unit) {
    val maxExpense = summary.maxExpense
    val metrics = listOf(
        HeroMetric("日均", MoneyFormatters.formatAmount(summary.dailyAverageMinor, summary.currency)),
        HeroMetric("笔数", "${summary.expenseCount} 笔"),
        HeroMetric(
            label = if (maxExpense != null) "最大一笔 ›" else "最大一笔",
            value = maxExpense?.let { MoneyFormatters.formatAmount(it.amountMinor, summary.currency) } ?: "—",
            onClick = maxExpense?.let { exp -> { onMaxExpenseClick(exp.id) } }
        )
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 使用实际字宽判断能否并排，大字号或长金额改为逐行显示。
        val measurer = rememberTextMeasurer()
        val type = MaterialTheme.typography
        val contentWidth = metrics.sumOf {
            maxOf(
                measurer.measure(it.label, type.labelMedium).size.width,
                measurer.measure(it.value, type.titleMedium).size.width
            )
        }
        val spacing = 8.dp
        val divider = 0.5.dp
        val gapsWidth = with(LocalDensity.current) {
            (spacing * 2 + divider).roundToPx() * (metrics.size - 1)
        }
        if (contentWidth + gapsWidth <= constraints.maxWidth) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                metrics.forEachIndexed { index, metric ->
                    if (index > 0) {
                        Box(Modifier.width(divider).height(28.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                    HeroMetricItem(metric, inline = false)
                }
            }
        } else {
            Column {
                metrics.forEach { HeroMetricItem(it, inline = true) }
            }
        }
    }
}

@Composable
private fun HeroMetricItem(metric: HeroMetric, inline: Boolean) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickableMod = if (metric.onClick != null) {
        Modifier
            .clip(MaterialTheme.shapes.small)
            .pressScaleEffect(interactionSource, pressedScale = 0.96f)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = metric.onClick
            )
    } else Modifier

    val modifier = Modifier.heightIn(min = 48.dp).then(clickableMod).padding(vertical = 4.dp)
    val label: @Composable () -> Unit = {
        Text(metric.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (inline) {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            label()
            Spacer(Modifier.width(8.dp))
            Text(
                metric.value,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f)
            )
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.Center) {
            label()
            Spacer(Modifier.height(2.dp))
            Text(metric.value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun StatsTrendSection(
    showComparison: Boolean,
    onShowComparison: (Boolean) -> Unit,
    summary: PeriodStatsSummary,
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
                    effectiveMode == TrendChartMode.HEATMAP -> "${transactionType.label}热力图"
                    periodType == StatsPeriodType.YEAR -> "月度${transactionType.label}趋势"
                    else -> "每日${transactionType.label}趋势"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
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
                        val previousOnly = mode == TrendChartMode.LINE && showComparison && selectedBucketIdx != null &&
                            activeBucket == null && selectedBucketIdx in summary.previousTrend.indices
                        val calloutTitle = if (previousOnly) "本期无对应日期" else activeBucket?.fullLabel
                            ?: if (maxBucket != null && maxBucket.amountMinor > 0L) {
                                "峰值 ${maxBucket.fullLabel}"
                            } else {
                                "${avgPrefix}参考"
                            }
                        val calloutValue = when {
                            previousOnly -> "—"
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
                            val visible = showComparison && summary.previousTrend.isNotEmpty()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("显示同期线", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                                if (summary.previousTrend.isEmpty()) {
                                    Text("同期暂无记录", style = MaterialTheme.typography.labelMedium)
                                }
                                Switch(checked = visible, onCheckedChange = onShowComparison,
                                    enabled = summary.previousTrend.isNotEmpty())
                            }
                            if (visible) {
                                val previous = selectedBucketIdx?.let { summary.previousTrend.getOrNull(it) }
                                val description = when {
                                    selectedBucketIdx == null -> "虚线 · ${summary.comparisonLabel}    点选图中日期核对差额"
                                    previous == null -> "同期无对应日期"
                                    else -> "${previous.fullLabel}  ${MoneyFormatters.formatAmount(previous.amountMinor, summary.currency)}" +
                                        if (activeBucket == null) "  ·  本期无对应日期"
                                        else "  ·  " + comparisonText(activeBucket.amountMinor - previous.amountMinor, summary.currency, transactionType)
                                }
                                Text(description, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelMedium)
                            }
                            InteractiveTrendLineChart(
                                current = summary.trendBuckets,
                                comparison = if (visible) summary.previousTrend else emptyList(),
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

internal fun comparisonText(delta: Long, currency: String, type: TransactionType): String {
    if (delta == 0L) return "与同期持平"
    val prefix = if (delta > 0L) "多" else "少"
    val verb = if (type == TransactionType.EXPENSE) "花" else "收"
    return "比同期$prefix$verb ${MoneyFormatters.formatAmount(abs(delta), currency)}"
}

@Composable
private fun PeriodComparison(summary: PeriodStatsSummary, onChange: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (summary.periodType == StatsPeriodType.MONTH) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("上月同期", "去年同期").forEachIndexed { index, label ->
                    FilterChip(selected = summary.comparisonLabel == label, onClick = { onChange(index == 1) },
                        label = { Text(label) })
                }
            }
        }
        Text(summary.comparisonDates, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (summary.comparableTotalMinor != summary.totalMinor) {
            Text("截至今天  ${MoneyFormatters.formatAmount(summary.comparableTotalMinor, summary.currency)}",
                style = MaterialTheme.typography.labelLarge)
        }
        val percent = summary.deltaPercent
        if (percent == null) {
            Text("同期暂无记录", style = MaterialTheme.typography.bodyMedium)
        } else {
            val change = comparisonText(summary.deltaMinor, summary.currency, summary.transactionType)
            val rate = if (summary.deltaMinor == 0L) "" else {
                val arrow = if (percent > 0) "↑" else "↓"
                "  " + arrow + String.format(java.util.Locale.US, "%.1f%%", abs(percent))
            }
            Text("${summary.comparisonLabel}  ${MoneyFormatters.formatAmount(summary.previousTotalMinor, summary.currency)}",
                style = MaterialTheme.typography.labelLarge)
            Text(change + rate, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
