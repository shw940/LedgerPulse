package com.solstice.ledger.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.CategoryIconBadge
import com.solstice.ledger.core.design.LedgerSegments
import com.solstice.ledger.core.design.MonthPickerSheet
import com.solstice.ledger.core.design.PickerHeader
import com.solstice.ledger.core.design.expenseRowTitle
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.store.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val lastMonth = YearMonth.of(2100, 12)
private val shortDate = DateTimeFormatter.ofPattern("M月d日")
internal val fixedDateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FixedExpenseScreen(
    schedule: FixedSchedule,
    now: LocalDateTime,
    month: YearMonth,
    expenses: List<Expense>,
    onMonthChange: (YearMonth) -> Unit,
    onReview: (DueExpense) -> Unit,
    onEdit: (FixedPlan) -> Unit,
    onAdd: () -> Unit,
    onExpenseClick: (Long) -> Unit,
    onRestore: (FixedDecision) -> Unit,
    modifier: Modifier = Modifier
) {
    val empty = schedule.plans.isEmpty()
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("固定支出") },
            actions = {
                if (!empty) TextButton(onClick = onAdd) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("添加")
                }
            }
        )
        Column(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth()
                .weight(1f).padding(horizontal = 16.dp)
        ) content@{
            if (empty) {
                EmptyPlans(onAdd)
                return@content
            }
            var manage by rememberSaveable { mutableStateOf(false) }
            LedgerSegments(
                labels = listOf("月度安排", "全部计划"),
                selected = if (manage) 1 else 0,
                accent = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth()
            ) { manage = it == 1 }

            if (manage) {
                PlanList(schedule, now, onEdit)
            } else {
                ScheduleMonth(month, onMonthChange)
                MonthList(schedule, now, month, expenses, onReview, onExpenseClick, onRestore)
            }
        }
    }
}

@Composable
private fun EmptyPlans(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1f))
        Text("还没有固定支出", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text("到期后手动确认，不会自动扣款。", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加固定支出")
        }
        Spacer(Modifier.weight(2f))
    }
}

@Composable
private fun ScheduleMonth(month: YearMonth, onChange: (YearMonth) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    PickerHeader(
        title = LedgerTimeFormatters.formatMonth(month),
        pageUnit = "月",
        canGoNext = month < lastMonth,
        onPrev = { if (month > YearMonth.of(1, 1)) onChange(month.minusMonths(1)) },
        onNext = { onChange(month.plusMonths(1)) },
        onTitleClick = { picking = true }
    )
    if (picking) {
        MonthPickerSheet(month, lastMonth, onChange, onDismiss = { picking = false })
    }
}

@Composable
private fun MonthList(
    schedule: FixedSchedule,
    now: LocalDateTime,
    month: YearMonth,
    expenses: List<Expense>,
    onReview: (DueExpense) -> Unit,
    onExpenseClick: (Long) -> Unit,
    onRestore: (FixedDecision) -> Unit
) {
    val pending = remember(schedule, month) {
        schedule.pending(month).sortedWith(compareBy({ it.date }, { it.plan.startMinute }))
    }
    val (ready, upcoming) = remember(pending, now) { pending.partition { it.isDue(now) } }
    val posted = remember(schedule, month, expenses) {
        val (start, end) = LedgerTimeFormatters.monthRangeMillis(month)
        expenses.filter { it.id in schedule.posted && it.occurredAt in start until end }
            .sortedByDescending { it.occurredAt }
    }
    val skipped = remember(schedule, month) {
        val plans = schedule.plans.associateBy { it.id }
        schedule.decisions.mapNotNull { decision ->
            if (decision.expenseId != null) return@mapNotNull null
            val date = LocalDate.ofEpochDay(decision.day)
            val plan = plans[decision.planId] ?: return@mapNotNull null
            if (YearMonth.from(date) == month && plan.occurs(date)) decision to plan else null
        }.sortedBy { it.first.day }
    }

    key(month) {
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pending.isEmpty() && posted.isEmpty() && skipped.isEmpty()) {
                item {
                    Text("这个月没有固定支出", Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center)
                }
            }
            dueSection("待确认", ready, "核对", onReview)
            dueSection("未到期", upcoming, "查看", onReview)
            if (posted.isNotEmpty()) {
                item { SectionTitle("已入账", posted.size) }
                items(posted, key = { "bill_${it.id}" }) { bill ->
                    FixedRow(
                        expenseRowTitle(bill), LedgerTimeFormatters.toLocalDate(bill.occurredAt).format(shortDate),
                        bill.categoryPrimary, bill.categorySecondary, MoneyFormatters.formatAmount(bill.amountMinor, bill.currency),
                        action = "查看账单", onClick = { onExpenseClick(bill.id) }
                    )
                }
            }
            if (skipped.isNotEmpty()) {
                item { SectionTitle("已跳过", skipped.size) }
                items(skipped, key = { "skip_${it.first.planId}_${it.first.day}" }) { (decision, plan) ->
                    PlanRow(plan, LocalDate.ofEpochDay(decision.day).format(shortDate), "恢复") { onRestore(decision) }
                }
            }
        }
    }
}

private fun LazyListScope.dueSection(
    title: String,
    entries: List<DueExpense>,
    action: String,
    onReview: (DueExpense) -> Unit
) {
    if (entries.isEmpty()) return
    item { SectionTitle(title, entries.size) }
    items(entries, key = { "due_${it.plan.id}_${it.date}" }) { due ->
        val detail = listOfNotNull(due.date.format(shortDate), due.plan.time()?.toString()).joinToString(" · ")
        PlanRow(due.plan, detail, action) { onReview(due) }
    }
}

@Composable
private fun SectionTitle(label: String, count: Int) {
    Row(Modifier.padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(8.dp))
        Text("${count} 笔", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlanList(schedule: FixedSchedule, now: LocalDateTime, onEdit: (FixedPlan) -> Unit) {
    val plans = remember(schedule) {
        schedule.plans.map { plan -> plan to schedule.firstPending(plan)?.let { DueExpense(plan, it) } }
            .sortedWith(compareBy({ it.second?.date ?: LocalDate.MAX }, { it.first.startMinute }))
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(plans, key = { it.first.id }) { (plan, due) ->
            val status = if (due == null) {
                "已暂停"
            } else {
                val date = due.date.format(if (due.date.year == now.year) shortDate else fixedDateFormat)
                if (due.isDue(now)) "$date 待确认" else "下次 $date"
            }
            PlanRow(plan, "${plan.scheduleLabel()}\n$status", "编辑", onClick = { onEdit(plan) })
        }
    }
}

@Composable
private fun PlanRow(plan: FixedPlan, detail: String, action: String, onClick: () -> Unit) {
    FixedRow(plan.title(), detail, plan.category, plan.secondary, MoneyFormatters.formatAmount(plan.amount, plan.currency),
        action, onClick)
}

@Composable
private fun FixedRow(
    title: String,
    detail: String,
    primary: String,
    secondary: String,
    amount: String,
    action: String,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryIconBadge(primary, secondary, size = 38.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(amount, style = MaterialTheme.typography.titleMedium)
                Text(action, style = MaterialTheme.typography.labelLarge, color = colors.primary)
            }
        }
    }
}
