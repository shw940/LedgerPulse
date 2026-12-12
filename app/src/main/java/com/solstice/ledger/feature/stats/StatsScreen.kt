package com.solstice.ledger.feature.stats

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.MonthPickerSheet
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth

internal data class CategoryTarget(
    val primary: String,
    val currency: String,
    val type: TransactionType,
    val period: StatsPeriodType,
    val month: YearMonth,
    val week: LocalDate,
    val year: Int
)

internal const val STATS_MOTION_MS = 230

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsScreen(
    selectedMonth: YearMonth,
    onSelectMonth: (YearMonth) -> Unit,
    expenses: List<Expense>,
    onExpenseClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onCategoryClick: ((CategoryTarget) -> Unit)? = null,
    onAddExpense: ((TransactionType) -> Unit)? = null,
    category: CategoryTarget? = null,
    onBack: (() -> Unit)? = null
) {
    val today = LocalDate.now()
    var type by rememberSaveable { mutableStateOf(category?.type ?: TransactionType.EXPENSE) }
    var period by rememberSaveable { mutableStateOf(category?.period ?: StatsPeriodType.MONTH) }
    var currency by rememberSaveable { mutableStateOf(category?.currency ?: "CNY") }
    var showPicker by remember { mutableStateOf(false) }
    val selection = rememberSaveable(selectedMonth, saver = StatsPeriodSelection.saver(selectedMonth, today)) {
        val initial = category?.takeIf { it.month == selectedMonth }
        StatsPeriodSelection(selectedMonth, today, initial?.week, initial?.year)
    }
    val offset = selection.offset(period, today)
    fun select(value: Int) = selection.select(period, value, today, onSelectMonth)

    val summary = remember(expenses, type, period, offset, currency, today, category) {
        ExpenseAnalytics.compute(expenses, period, offset, currency, type, today, primary = category?.primary)
    }
    val key = summary.periodLabel
    val listState = rememberSaveable(type, key, summary.currency, saver = LazyListState.Saver) { LazyListState() }
    var secondary by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var byTime by rememberSaveable { mutableStateOf(false) }
    var openBucket by remember(type, key, summary.currency) { mutableStateOf<Int?>(null) }
    val detail = if (category != null) summary.categories.singleOrNull() else null
    val selected = secondary?.takeIf { sub -> detail?.secondaries?.any { it.secondary == sub } == true }
    val bills = remember(detail, selected, byTime) { detail?.bills(selected, byTime).orEmpty() }

    val scheme = MaterialTheme.colorScheme
    val accent = if (type == TransactionType.INCOME) LedgerSemanticColors.income() else scheme.primary
    val tint = lerp(scheme.surfaceContainer, accent, 0.055f)
    Column(
        modifier.fillMaxSize().background(scheme.surfaceContainer).windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        StatsHeader(
            summary, category, accent, tint, onBack,
            onType = { type = it }, onCurrency = { currency = it }, onPeriod = { period = it },
            onPick = { showPicker = true }, onSelect = ::select, offset = offset
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 26.dp)
        ) {
            if (summary.expenseCount == 0) {
                item(key = "empty") {
                    val latest = remember(expenses, type, period, today) {
                        if (category == null) ExpenseAnalytics.latestPeriodOffset(expenses, period, type, today) else null
                    }
                    EmptyPeriod(summary, category, latest, onBack, onAddExpense, ::select)
                }
            } else {
                item(key = "trend") {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(tint, scheme.surfaceContainer)))
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        StatsTotal(summary)
                        Spacer(Modifier.height(12.dp))
                        StatsLineChart(summary, accent) { openBucket = it }
                    }
                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = .45f))
                }
                if (category == null) {
                    item(key = "rankHeading") { RankingHeading(summary.categories.size) }
                    items(summary.categories, key = { "category:" + it.primary }) { stat ->
                        CategoryRankRow(stat, summary, Modifier.animateItem()) {
                            onCategoryClick?.invoke(
                                CategoryTarget(stat.primary, summary.currency, type, period, selectedMonth, selection.weekStart, selection.year)
                            )
                        }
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
                            Modifier.animateItem(placementSpec = LedgerMotion.enterSpec(STATS_MOTION_MS))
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
            StatsPeriodType.MONTH -> MonthPickerSheet(selectedMonth, YearMonth.from(today), onSelectMonth, dismiss)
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
    category: CategoryTarget?,
    accent: Color,
    tint: Color,
    onBack: (() -> Unit)?,
    onType: (TransactionType) -> Unit,
    onCurrency: (String) -> Unit,
    onPeriod: (StatsPeriodType) -> Unit,
    onPick: () -> Unit,
    onSelect: (Int) -> Unit,
    offset: Int
) {
    val scheme = MaterialTheme.colorScheme
    val period = summary.periodType
    BoxWithConstraints(Modifier.fillMaxWidth().background(tint).padding(horizontal = 12.dp, vertical = 4.dp)) {
        val scale = LocalDensity.current.fontScale
        val showCurrency = category == null && summary.availableCurrencies.size > 1
        val leadingWidth = if (category == null) 84.dp else 100.dp
        val desiredWidth = (leadingWidth + 156.dp + if (showCurrency) 94.dp else 0.dp) * scale.coerceAtLeast(1f)
        val compact = maxWidth < desiredWidth + if (offset != 0) 48.dp else 0.dp
        val tabs: @Composable () -> Unit = {
            StatsSegments(
                labels = StatsPeriodType.entries.map { it.label },
                selected = period.ordinal,
                accent = accent,
                modifier = if (compact) Modifier.fillMaxWidth() else Modifier.width(156.dp * scale.coerceAtLeast(1f))
            ) { onPeriod(StatsPeriodType.entries[it]) }
        }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (category != null) {
                    IconButton(onClick = { onBack?.invoke() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回统计页")
                    }
                    Text(
                        category.primary, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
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
                if (offset != 0) {
                    IconButton(onClick = { onSelect(0) }) {
                        Icon(Icons.Rounded.Today, "回到${period.currentLabel}", tint = accent)
                    }
                }
                if (!compact) tabs()
            }
            if (compact) tabs()
            Row(
                modifier = Modifier.fillMaxWidth(),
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
internal fun StatsSegments(
    labels: List<String>,
    selected: Int,
    accent: Color,
    modifier: Modifier,
    onSelect: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val position by animateFloatAsState(
        selected.toFloat(), LedgerMotion.enterSpec(STATS_MOTION_MS), label = "statsSelection"
    )
    BoxWithConstraints(modifier) {
        val width = maxWidth / labels.size
        Box(
            Modifier.matchParentSize().padding(vertical = 5.dp)
                .background(colors.onSurface.copy(alpha = .065f), RoundedCornerShape(16.dp))
        )
        Box(
            Modifier.matchParentSize().padding(vertical = 8.dp)
        ) {
            Box(
                Modifier.offset { IntOffset((width * position).roundToPx(), 0) }.width(width).fillMaxHeight().padding(horizontal = 3.dp)
                    .background(colors.surfaceContainer, RoundedCornerShape(12.dp))
            )
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            labels.forEachIndexed { index, text ->
                Text(
                    text,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .selectable(index == selected, role = Role.Tab) { onSelect(index) }
                        .heightIn(min = 48.dp).padding(vertical = 10.dp)
                        .wrapContentHeight(Alignment.CenterVertically),
                    style = if (labels.size == 3) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected == index) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected == index) accent else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun StatsTotal(summary: PeriodStatsSummary) {
    val amount = MoneyFormatters.formatAmount(summary.totalMinor, summary.currency)
    val average = MoneyFormatters.formatAmount(summary.trendAverageMinor, summary.currency)
    val unit = if (summary.periodType == StatsPeriodType.YEAR) "月均" else "日均"
    Text(
        amount, fontWeight = FontWeight.SemiBold,
        style = if (amount.length < 12) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineMedium,
        textAlign = TextAlign.Center
    )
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
    category: CategoryTarget?,
    latest: Int?,
    onBack: (() -> Unit)?,
    onAddExpense: ((TransactionType) -> Unit)?,
    onSelect: (Int) -> Unit
) {
    val name = category?.primary.orEmpty() + summary.transactionType.label
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.ShowChart, null, modifier = Modifier.size(36.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Text("该${summary.periodType.label}暂无$name", style = MaterialTheme.typography.titleMedium)
        when {
            category != null -> TextButton(onClick = { onBack?.invoke() }) { Text("返回统计页") }
            latest != null -> FilledTonalButton(onClick = { onSelect(latest) }) { Text("查看最近一期") }
            else -> FilledTonalButton(onClick = { onAddExpense?.invoke(summary.transactionType) }) { Text("记一笔$name") }
        }
    }
}
