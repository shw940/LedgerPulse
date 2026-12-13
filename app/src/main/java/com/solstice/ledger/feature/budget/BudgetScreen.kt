package com.solstice.ledger.feature.budget

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.SubdirectoryArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.*
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.*
import com.solstice.ledger.core.store.*
import com.solstice.ledger.feature.detail.CategoryPickerSheet
import java.time.LocalDateTime
import java.time.YearMonth

@Composable
internal fun BudgetStatus.color(): Color = when (this) {
    BudgetStatus.AVAILABLE -> MaterialTheme.colorScheme.primary
    BudgetStatus.FORECAST -> if (LedgerSemanticColors.isDarkSurface()) Color(0xFFFFBC70) else Color(0xFFA55408)
    BudgetStatus.OVER -> MaterialTheme.colorScheme.error
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BudgetScreen(
    book: BudgetBook,
    expenses: List<Expense>,
    schedule: FixedSchedule,
    now: LocalDateTime,
    month: YearMonth,
    currency: String,
    onMonth: (YearMonth) -> Unit,
    onCurrency: (String) -> Unit,
    onChange: ((BudgetBook) -> BudgetBook) -> Unit,
    onReview: (DueExpense) -> Unit,
    modifier: Modifier = Modifier
) {
    val today = now.toLocalDate()
    val current = YearMonth.from(today)
    val editable = month >= current
    val limits = remember(book, month, currency) { book.limits(month, currency) }
    val summary = remember(month, today, currency, limits, expenses, schedule) {
        budgetSummary(month, today, currency, limits, expenses, schedule.pending(month))
    }
    val categories = remember(limits) {
        limits.categories.keys.sortedWith(compareBy({ it.primary }, { it.secondary }))
    }
    val colors = MaterialTheme.colorScheme
    var pickingCurrency by remember { mutableStateOf(false) }
    var pickingCategory by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<BudgetRule?>(null) }
    fun edit(category: BudgetCategory?) {
        val amount = if (category == null) limits.total else limits.categories[category]
        editing = BudgetRule(month, currency, category, amount ?: 0L, book.hasOverride(month, currency, category))
    }

    Column(modifier.fillMaxSize().background(colors.surface)) {
        TopAppBar(
            title = { Text("预算") },
            actions = {
                if (month != current) TextButton(onClick = { onMonth(current) }) { Text("本月") }
                Box {
                    TextButton(onClick = { pickingCurrency = true }) {
                        Text(MoneyFormatters.currencyChipLabel(currency))
                        Icon(Icons.Rounded.ArrowDropDown, "切换币种")
                    }
                    if (pickingCurrency) {
                        val codes = buildSet {
                            addAll(book.currencies)
                            expenses.mapTo(this) { it.currency.budgetCurrency() }
                            schedule.plans.mapTo(this) { it.currency.budgetCurrency() }
                        }
                        CurrencyDropdownMenu(true, currency, onCurrency, codes) { pickingCurrency = false }
                    }
                }
            }
        )
        val content = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth()
        Box(content.padding(horizontal = 6.dp)) { MonthNavigator(month, onMonth) }
        val listState = rememberLazyListState()
        LazyColumn(content.weight(1f), state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 18.dp)) {
            item {
                BudgetOverview(summary, currency, when {
                    month < current -> "预算剩余"
                    month > current -> "预计可支配"
                    else -> "本月可支配"
                }, editable) { edit(null) }
            }
            if (editable || categories.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("分类预算", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        if (editable) TextButton(onClick = { pickingCategory = true }) { Text("添加分类") }
                    }
                }
                items(categories, key = { "limit/${it.primary}/${it.secondary}" }) { category ->
                    val nested = category.secondary.isNotEmpty() &&
                        BudgetCategory(category.primary) in limits.categories
                    CategoryBudgetRow(category, summary.categories.getValue(category), currency, nested,
                        groupShape(category == categories.first(), category == categories.last()), editable) {
                        edit(category)
                    }
                }
            }
            if (summary.pending.isNotEmpty()) {
                item {
                    Text("定期支出预留", Modifier.padding(top = 18.dp, bottom = 10.dp),
                        style = MaterialTheme.typography.titleSmall)
                }
                items(summary.pending, key = { "due/${it.plan.id}/${it.date}" }) { due ->
                    val ready = due.isDue(now)
                    val hasMatch = ready && remember(due, expenses, schedule) {
                        schedule.candidates(due, expenses).any()
                    }
                    ReservedPayment(due, ready, hasMatch,
                        groupShape(due == summary.pending.first(), due == summary.pending.last())) { onReview(due) }
                }
            }
        }
    }
    if (pickingCategory) CategoryPickerSheet(
        TransactionType.EXPENSE, "", "", onCommit = { p, s -> edit(BudgetCategory(p, s)) },
        onDismiss = { pickingCategory = false }, includeChildren = true
    )
    editing?.let { target ->
        BudgetEditor(target, onDismiss = { editing = null }, onSave = { rule ->
            onChange { it.update(rule) }
            editing = null
        }, onInherit = {
            onChange { it.inherit(target.month, target.currency, target.category) }
            editing = null
        })
    }
}

@Composable
private fun BudgetOverview(
    summary: BudgetSummary, currency: String, availableLabel: String, editable: Boolean, onEdit: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val total = summary.total
    fun money(value: Long) = MoneyFormatters.formatAmount(value, currency)
    val color = total?.status?.color() ?: colors.primary
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
            .background(if (LedgerSemanticColors.isDarkSurface()) colors.surfaceContainerHigh else colors.primaryContainer.copy(alpha = .58f))
            .then(if (editable) Modifier.clickable(onClickLabel = "修改月预算", onClick = onEdit) else Modifier)
            .padding(16.dp)
    ) {
        val amounts = buildList {
            if (total != null) add("月预算" to money(total.limit))
            add("已入账" to money(summary.spent))
            if (summary.daysLeft > 0) add("已预留" to money(summary.reserved))
        }
        val style = MaterialTheme.typography.titleSmall
        val measure = rememberTextMeasurer()
        val stacked = maxWidth < 244.dp * LocalDensity.current.fontScale || amounts.any { (_, value) ->
            measure.measure(value, style).size.width + with(LocalDensity.current) { 8.dp.roundToPx() } >
                constraints.maxWidth / amounts.size
        }
        Column {
            if (total == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (editable) "设置月预算" else "未设置月预算", Modifier.weight(1f),
                        color = if (editable) color else colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium)
                    if (editable) Icon(Icons.Rounded.ChevronRight, null, tint = color)
                }
            } else {
                val daily = summary.daily?.takeUnless { total.status == BudgetStatus.OVER }?.let { "每日可用 " + money(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val label = if (total.status == BudgetStatus.AVAILABLE) availableLabel else total.status.label
                    Text(label, Modifier.weight(1f), color = color, style = style)
                    if (!stacked && daily != null) Text(daily, style = MaterialTheme.typography.bodyMedium)
                    if (editable) Icon(Icons.Rounded.Edit, null, Modifier.padding(start = 8.dp).size(16.dp), tint = color)
                }
                Spacer(Modifier.height(4.dp))
                CompositionLocalProvider(LocalContentColor provides color) { LedgerTotal(total.displayAmount, currency) }
                if (stacked && daily != null) Text(daily, style = MaterialTheme.typography.bodyMedium)
                if (total.status == BudgetStatus.OVER && total.reserved > 0) {
                    Text("含预留预计超支 ${money(-total.remaining)}", style = MaterialTheme.typography.bodySmall)
                }
                BudgetTrack(total, color)
            }
            Spacer(Modifier.height(14.dp))
            if (stacked) {
                amounts.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        Text(value, style = style)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    amounts.forEachIndexed { index, (label, value) ->
                        val align = when (index) {
                            0 -> Alignment.Start
                            amounts.lastIndex -> Alignment.End
                            else -> Alignment.CenterHorizontally
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = align) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            Text(value, style = style)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BudgetTrack(total: BudgetBalance, color: Color) {
    Canvas(Modifier.fillMaxWidth().padding(top = 12.dp).height(7.dp)
        .clip(MaterialTheme.shapes.small).background(color.copy(alpha = .12f))) {
        val paid = size.width * (total.spent.toFloat() / total.limit).coerceAtMost(1f)
        val end = (paid + size.width * (total.reserved.toFloat() / total.limit)).coerceAtMost(size.width)
        drawRect(color, size = Size(paid, size.height))
        clipRect(left = paid, right = end) {
            var x = paid - size.height
            while (x < end) {
                drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), 2.dp.toPx())
                x += 5.dp.toPx()
            }
        }
    }
}

@Composable
private fun groupShape(first: Boolean, last: Boolean): Shape {
    val corner = MaterialTheme.shapes.large.topStart
    val square = CornerSize(0.dp)
    val top = if (first) corner else square
    val bottom = if (last) corner else square
    return MaterialTheme.shapes.large.copy(top, top, bottom, bottom)
}

@Composable
private fun CategoryBudgetRow(
    key: BudgetCategory, balance: BudgetBalance, currency: String, nested: Boolean,
    shape: Shape, editable: Boolean, onEdit: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    fun money(value: Long) = MoneyFormatters.formatAmount(value, currency)
    Row(Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainer)
        .then(if (editable) Modifier.clickable(onClickLabel = "修改分类预算", onClick = onEdit) else Modifier)
        .padding(start = if (nested) 28.dp else 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (nested) Icon(Icons.Rounded.SubdirectoryArrowRight, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
        else CategoryIconBadge(key.primary, key.secondary, size = 32.dp)
        val label = if (balance.status == BudgetStatus.AVAILABLE) "剩余" else balance.status.label
        val result = "$label ${money(balance.displayAmount)}"
        val detail = "${money(balance.spent)} / ${money(balance.limit)}"
        val ink = if (balance.status == BudgetStatus.AVAILABLE) colors.onSurface else balance.status.color()
        val style = MaterialTheme.typography.titleSmall
        val sub = MaterialTheme.typography.bodySmall
        BoxWithConstraints(Modifier.weight(1f)) {
            val measure = rememberTextMeasurer()
            val stacked = measure.measure(result, style).size.width + measure.measure(detail, sub).size.width +
                with(LocalDensity.current) { 10.dp.roundToPx() } > constraints.maxWidth
            Column {
                Row(Modifier.fillMaxWidth()) {
                    Text(key.secondary.ifEmpty { key.primary }, Modifier.weight(1f), style = style)
                    if (!stacked) Text(result, style = style, color = ink)
                }
                Text(detail, style = sub, color = colors.onSurfaceVariant)
                if (balance.reserved > 0) Text("已预留 ${money(balance.reserved)}", style = sub, color = colors.onSurfaceVariant)
                if (stacked) Text(result, style = style, color = ink)
            }
        }
    }
}

@Composable
private fun ReservedPayment(
    due: DueExpense, ready: Boolean, hasMatch: Boolean,
    shape: Shape, onReview: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainer)
        .clickable(onClick = onReview).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CategoryIconBadge(due.plan.category, due.plan.secondary, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(due.plan.title(), style = MaterialTheme.typography.titleSmall)
            Text("${due.date.monthValue}月${due.date.dayOfMonth}日 ${due.plan.time() ?: ""}".trim(),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (ready) Text(if (hasMatch) "有同额账单待核对" else "待核对",
                style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
        Text(MoneyFormatters.formatAmount(due.plan.amount, due.plan.currency),
            Modifier.widthIn(max = 124.dp), style = MaterialTheme.typography.titleSmall)
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
    }
}
