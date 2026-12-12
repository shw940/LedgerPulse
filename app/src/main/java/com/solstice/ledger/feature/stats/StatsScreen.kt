package com.solstice.ledger.feature.stats

import androidx.activity.compose.BackHandler
import com.solstice.ledger.core.design.LedgerSegments
import com.solstice.ledger.core.design.LedgerTotal
import com.solstice.ledger.core.design.SettingsButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.MonthPickerSheet
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth

internal const val STATS_MOTION_MS = 190

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsScreen(
    selectedMonth: YearMonth,
    onSelectMonth: (YearMonth) -> Unit,
    expenses: List<Expense>,
    onExpenseClick: (Long) -> Unit,
    onAddExpense: (TransactionType) -> Unit,
    onOpenSettings: () -> Unit,
    settingsBadge: Boolean,
    modifier: Modifier = Modifier
) {
    val today = LocalDate.now()
    var type by rememberSaveable { mutableStateOf(TransactionType.EXPENSE) }
    var overviewPeriod by rememberSaveable { mutableStateOf(StatsPeriodType.MONTH) }
    var currency by rememberSaveable { mutableStateOf("CNY") }
    var showPicker by remember { mutableStateOf(false) }
    val overview = rememberSaveable(selectedMonth, saver = StatsPeriodSelection.saver(selectedMonth, today)) {
        StatsPeriodSelection(selectedMonth, today)
    }
    val overviewOffset = overview.offset(overviewPeriod, today)
    val overviewSummary = remember(expenses, type, overviewPeriod, overviewOffset, currency, today) {
        ExpenseAnalytics.compute(expenses, overviewPeriod, overviewOffset, currency, type, today)
    }
    val overviewList = rememberSaveable(type, overviewSummary.periodLabel, overviewSummary.currency,
        saver = LazyListState.Saver) { LazyListState() }
    val overviewPoint = rememberSaveable(type, overviewSummary.periodLabel, overviewSummary.currency) {
        mutableStateOf<Int?>(null)
    }

    // 分类仅切换统计范围。保留总览的日期、曲线选择和滚动位置，不替换导航条目。
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    val category = focus
    val onBack = { focus = null }
    BackHandler(enabled = category != null) { onBack() }
    val selection: StatsPeriodSelection
    val period: StatsPeriodType
    val changePeriod: (StatsPeriodType) -> Unit
    val changeMonth: (YearMonth) -> Unit
    val listState: LazyListState
    val chartPoint: MutableState<Int?>
    val summary: PeriodStatsSummary
    if (category != null) {
        var month by rememberSaveable { mutableStateOf(selectedMonth) }
        var detailPeriod by rememberSaveable { mutableStateOf(overviewPeriod) }
        val lockedCurrency = rememberSaveable { overviewSummary.currency }
        selection = rememberSaveable(month, saver = StatsPeriodSelection.saver(month, today)) {
            if (month == selectedMonth) StatsPeriodSelection(month, today, overview.weekStart, overview.year)
            else StatsPeriodSelection(month, today)
        }
        period = detailPeriod
        changePeriod = { detailPeriod = it }
        changeMonth = { month = it }
        val offset = selection.offset(period, today)
        // 刚点入时只需重算已分组的该类账单，跨期再读取全部流水。
        val source = if (period == overviewPeriod && offset == overviewOffset && lockedCurrency == overviewSummary.currency) {
            overviewSummary.categories.firstOrNull { it.primary == category }?.expenses.orEmpty()
        } else expenses
        summary = remember(source, type, period, offset, lockedCurrency, today, category) {
            ExpenseAnalytics.compute(source, period, offset, lockedCurrency, type, today, primary = category)
        }
        listState = rememberSaveable(summary.periodLabel, saver = LazyListState.Saver) { LazyListState() }
        chartPoint = rememberSaveable(summary.periodLabel) { mutableStateOf<Int?>(null) }
    } else {
        selection = overview
        period = overviewPeriod
        changePeriod = { overviewPeriod = it }
        changeMonth = onSelectMonth
        summary = overviewSummary
        listState = overviewList
        chartPoint = overviewPoint
    }
    val offset = selection.offset(period, today)
    // 显式捕获当前日期状态与回调，避免局部函数引用在切换周期后仍调用旧月份的选择器。
    val select: (Int) -> Unit = { value -> selection.select(period, value, today, changeMonth) }
    val key = summary.periodLabel
    var secondary by rememberSaveable(category, key) { mutableStateOf<String?>(null) }
    var byTime by rememberSaveable(category) { mutableStateOf(false) }
    var openBucket by remember(category, type, key, summary.currency) { mutableStateOf<Int?>(null) }
    val detail = if (category != null) summary.categories.singleOrNull() else null
    val selected = secondary?.takeIf { sub -> detail?.secondaries?.any { it.secondary == sub } == true }
    val bills = remember(detail, selected, byTime) { detail?.bills(selected, byTime).orEmpty() }

    val scheme = MaterialTheme.colorScheme
    val accent = if (type == TransactionType.INCOME) LedgerSemanticColors.income() else scheme.primary
    val tint = lerp(scheme.surfaceContainer, accent, .085f)
    val overviewModifier = Modifier.fillMaxWidth()
        .background(Brush.verticalGradient(listOf(tint, scheme.surfaceContainer)))
    Column(
        modifier.fillMaxSize().background(scheme.surfaceContainer)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
    ) {
        StatsHeader(
            summary, category, accent, tint, onBack,
            onType = { type = it }, onCurrency = { currency = it }, onPeriod = changePeriod,
            hasCurrencyMenu = overviewSummary.availableCurrencies.size > 1,
            settingsBadge = settingsBadge, onOpenSettings = onOpenSettings,
            onPick = { showPicker = true }, onSelect = select, offset = offset
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentPadding = PaddingValues(bottom = 26.dp)
        ) {
            if (summary.expenseCount == 0) {
                item(key = "empty") {
                    val latest = remember(expenses, type, period, today, category) {
                        if (category == null) ExpenseAnalytics.latestPeriodOffset(expenses, period, type, today) else null
                    }
                    EmptyPeriod(summary, category, latest, onBack, onAddExpense, select, overviewModifier)
                }
            } else {
                item(key = "trend") {
                    Column(
                        overviewModifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        StatsTotal(summary)
                        StatsLineChart(summary, accent, chartPoint) { openBucket = it }
                    }
                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = .45f))
                }
                if (category == null) {
                    item(key = "rankHeading") { RankingHeading(summary.categories.size) }
                    items(summary.categories, key = { "category:" + it.primary }) { stat ->
                        CategoryRankRow(stat, summary, Modifier.animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(), fadeOutSpec = LedgerMotion.fadeSpec(90)
                        )) { focus = stat.primary }
                    }
                } else if (detail != null) {
                    item(key = "billHeading") {
                        BillControls(
                            detail, type, accent, byTime, selected,
                            onSort = { byTime = it }, onSelect = { secondary = it }
                        )
                    }
                    items(bills, key = { it.id }) { bill ->
                        BillRow(
                            bill, summary.totalMinor, accent,
                            Modifier.animateItem(
                                fadeInSpec = LedgerMotion.fadeSpec(), fadeOutSpec = LedgerMotion.fadeSpec(90),
                                placementSpec = LedgerMotion.enterSpec(STATS_MOTION_MS)
                            )
                        ) { onExpenseClick(bill.id) }
                    }
                }
            }
        }
    }

    if (showPicker) {
        val dismiss = { showPicker = false }
        when (period) {
            StatsPeriodType.WEEK -> WeekPickerSheet(
                selection.weekStart, today, { select(ExpenseAnalytics.weekOffsetForDate(it, today)) }, dismiss
            )
            StatsPeriodType.MONTH -> MonthPickerSheet(selection.month, YearMonth.from(today), changeMonth, dismiss)
            StatsPeriodType.YEAR -> YearPickerSheet(selection.year, today.year, { select(it - today.year) }, dismiss)
        }
    }
    openBucket?.let { index ->
        val bucket = summary.trendBuckets.getOrNull(index)
        if (bucket != null && bucket.expenses.isNotEmpty()) {
            ModalBottomSheet(onDismissRequest = { openBucket = null }) {
                BucketBills(bucket, summary.currency) { id ->
                    openBucket = null
                    onExpenseClick(id)
                }
            }
        }
    }
}

@Composable
private fun StatsHeader(
    summary: PeriodStatsSummary,
    category: String?,
    accent: Color,
    tint: Color,
    onBack: () -> Unit,
    hasCurrencyMenu: Boolean,
    settingsBadge: Boolean,
    onOpenSettings: () -> Unit,
    onType: (TransactionType) -> Unit,
    onCurrency: (String) -> Unit,
    onPeriod: (StatsPeriodType) -> Unit,
    onPick: () -> Unit,
    onSelect: (Int) -> Unit,
    offset: Int
) {
    val scheme = MaterialTheme.colorScheme
    val period = summary.periodType
    // 先铺满状态栏背景，仅让控件避开系统栏和屏幕挖孔。
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(tint)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        val scale = LocalDensity.current.fontScale
        val showCurrency = category == null && hasCurrencyMenu
        val desiredWidth = (105.dp + 144.dp + if (hasCurrencyMenu) 94.dp else 0.dp) * scale.coerceAtLeast(1f)
        val compact = maxWidth < desiredWidth + 48.dp
        val tabs: @Composable () -> Unit = {
            LedgerSegments(
                labels = StatsPeriodType.entries.map { it.label },
                selected = period.ordinal,
                accent = accent,
                modifier = if (compact) Modifier.fillMaxWidth() else Modifier.width(144.dp * scale.coerceAtLeast(1f))
            ) { onPeriod(StatsPeriodType.entries[it]) }
        }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (category != null) {
                    IconButton(onClick = { onBack() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回统计页")
                    }
                    Text(
                        category, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    ChoiceMenu(
                        label = summary.transactionType.label,
                        choices = TransactionType.entries.map { it.label },
                        onSelect = { onType(TransactionType.entries[it]) }
                    )
                    Spacer(Modifier.weight(1f))
                }
                if (showCurrency) {
                    ChoiceMenu(
                        label = MoneyFormatters.currencyChipLabel(summary.currency),
                        choices = summary.availableCurrencies.map { MoneyFormatters.currencyChipLabel(it) },
                        onSelect = { onCurrency(summary.availableCurrencies[it]) },
                        small = true
                    )
                }
                if (!compact) tabs()
                SettingsButton(settingsBadge, onOpenSettings)
            }
            if (compact) tabs()
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = if (offset != 0) 48.dp else 0.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 两侧留出等宽触控区，日期始终居中。长周区间随系统字号自然换行。
                    IconButton(onClick = { onSelect(offset - 1) }) {
                        Icon(Icons.Rounded.ChevronLeft, "上一${period.label}", tint = scheme.onSurfaceVariant)
                    }
                    val label = when (period) {
                        StatsPeriodType.WEEK -> "选择周"
                        StatsPeriodType.MONTH -> "选择月份"
                        StatsPeriodType.YEAR -> "选择年份"
                    }
                    BoxWithConstraints(
                        Modifier.weight(1f, fill = false).clip(RoundedCornerShape(16.dp))
                            .clickable(role = Role.Button, onClickLabel = label, onClick = onPick)
                            .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val style = MaterialTheme.typography.titleMedium
                        val measure = rememberTextMeasurer()
                        val wrap = period == StatsPeriodType.WEEK &&
                            measure.measure(summary.periodLabel, style).size.width > constraints.maxWidth
                        Text(
                            if (wrap) summary.periodLabel.replace(" – ", " –\n") else summary.periodLabel,
                            textAlign = TextAlign.Center, style = style
                        )
                    }
                    IconButton(onClick = { onSelect(offset + 1) }, enabled = offset < 0) {
                        Icon(Icons.Rounded.ChevronRight, "下一${period.label}")
                    }
                }
                if (offset != 0) {
                    IconButton(onClick = { onSelect(0) }, modifier = Modifier.align(Alignment.CenterEnd)) {
                        Icon(Icons.Rounded.Today, "回到${period.currentLabel}", tint = accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceMenu(label: String, choices: List<String>, onSelect: (Int) -> Unit, small: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { expanded = true }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label, fontWeight = FontWeight.SemiBold,
                style = if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge
            )
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEachIndexed { i, title ->
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = { expanded = false; onSelect(i) }
                )
            }
        }
    }
}

@Composable
private fun StatsTotal(summary: PeriodStatsSummary) {
    val average = MoneyFormatters.formatAmount(summary.trendAverageMinor, summary.currency)
    val unit = if (summary.periodType == StatsPeriodType.YEAR) "月均" else "日均"
    LedgerTotal(summary.totalMinor, summary.currency, centered = true)
    Text(
        "$unit $average   ·   ${summary.expenseCount} 笔",
        modifier = Modifier.padding(top = 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center
    )
}

@Composable
private fun EmptyPeriod(
    summary: PeriodStatsSummary,
    category: String?,
    latest: Int?,
    onBack: () -> Unit,
    onAddExpense: (TransactionType) -> Unit,
    onSelect: (Int) -> Unit,
    modifier: Modifier
) {
    val name = category.orEmpty() + summary.transactionType.label
    Column(
        modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.ShowChart, null, modifier = Modifier.size(36.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Text("该${summary.periodType.label}暂无$name", style = MaterialTheme.typography.titleMedium)
        when {
            category != null -> TextButton(onClick = { onBack() }) { Text("返回统计页") }
            latest != null -> FilledTonalButton(onClick = { onSelect(latest) }) { Text("查看最近一期") }
            else -> FilledTonalButton(onClick = { onAddExpense(summary.transactionType) }) { Text("记一笔$name") }
        }
    }
}
