package com.solstice.ledger.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.CategoryIconBadge
import com.solstice.ledger.core.design.expenseRowTitle
import com.solstice.ledger.core.model.*
import com.solstice.ledger.core.store.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

internal sealed interface FixedPanel {
    data object Overview : FixedPanel
    data class Review(val due: DueExpense) : FixedPanel
}

private val dateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日")
private fun FixedPlan.money() = MoneyFormatters.formatAmount(amount, currency)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FixedExpenseSheet(
    panel: FixedPanel,
    store: FixedExpenses,
    schedule: FixedSchedule,
    expenses: List<Expense>,
    selected: LocalDate,
    now: LocalDateTime,
    onAdd: () -> Unit,
    onEdit: (FixedPlan) -> Unit,
    onManage: () -> Unit,
    onPanel: (FixedPanel?) -> Unit,
    onDay: (LocalDate) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember(panel) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    fun runAction(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            } finally {
                busy = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onPanel(null) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !busy }),
        containerColor = colors.surfaceContainer
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
            val title = when (panel) {
                FixedPanel.Overview -> "${selected.year}年${selected.monthValue}月安排"
                is FixedPanel.Review -> panel.due.plan.title()
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { onPanel(null) }, enabled = !busy) { Icon(Icons.Rounded.Close, "关闭") }
            }
            if (error) Text("操作未完成，请重新打开核对", color = colors.error)
            when (panel) {
                FixedPanel.Overview -> {
                    val month = YearMonth.from(selected)
                    val pending = remember(month, schedule) { schedule.pending(month) }
                    val linked = remember(month, schedule, expenses) {
                        expenses.filter { it.id in schedule.posted && YearMonth.from(LedgerTimeFormatters.toLocalDate(it.occurredAt)) == month }
                    }
                    val skipped = remember(month, schedule) {
                        schedule.decisions.mapNotNull { dec ->
                            val date = LocalDate.ofEpochDay(dec.day)
                            if (dec.expenseId != null || YearMonth.from(date) != month) return@mapNotNull null
                            val plan = schedule.plans.find { it.id == dec.planId && it.occurs(date) } ?: return@mapNotNull null
                            dec to plan
                        }
                    }
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        if (pending.isEmpty() && linked.isEmpty() && skipped.isEmpty()) item {
                            Hint("${month.year}年${month.monthValue}月暂无固定支出")
                        }
                        items(pending) { due ->
                            val status = if (!due.isDue(now)) "计划" else "待确认"
                            PlanLine(due.plan.title(), "${due.date.dayOfMonth}日 · ${due.plan.scheduleLabel()} · $status", due.plan.money()) {
                                onPanel(FixedPanel.Review(due))
                            }
                        }
                        items(linked) { bill ->
                            val date = LedgerTimeFormatters.toLocalDate(bill.occurredAt)
                            PlanLine(expenseRowTitle(bill), "${date.dayOfMonth}日 · 已入账",
                                MoneyFormatters.formatAmount(bill.amountMinor, bill.currency)) { onDay(date) }
                        }
                        items(skipped) { (decision, plan) ->
                            PlanLine(plan.title(), "${LocalDate.ofEpochDay(decision.day).dayOfMonth}日 · 已跳过", "恢复") {
                                runAction { store.restore(decision) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onManage, modifier = Modifier.weight(1f)) { Text("全部计划") }
                        Button(onClick = onAdd, modifier = Modifier.weight(1f)) { Text("添加固定支出") }
                    }
                }
                is FixedPanel.Review -> {
                    val due = panel.due
                    val plan = due.plan
                    val matches = expenses.filter { it.id !in schedule.posted && due.matches(it) }
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(plan.money(), style = MaterialTheme.typography.headlineMedium)
                        Text("${due.date.format(dateFormat)} · ${plan.scheduleLabel()} · ${plan.secondary.ifBlank { plan.category }}")
                        if (plan.note.isNotBlank()) Text(plan.note, style = MaterialTheme.typography.bodyMedium)
                        if (due.isDue(now)) {
                            if (matches.isNotEmpty()) {
                                Hint("当天已有同金额支出，选择已有账单可避免重复入账。")
                                matches.forEach { bill ->
                                    PlanLine(expenseRowTitle(bill), LedgerTimeFormatters.formatTime(bill.occurredAt), "关联这笔") {
                                        runAction { store.resolve(due, existingId = bill.id); onDay(due.date) }
                                    }
                                }
                            } else Hint("确认后计入当天支出，不会发起扣款。")
                            Button(onClick = { runAction { store.resolve(due); onDay(due.date) } },
                                enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                                Text(if (matches.isEmpty()) "确认入账" else "仍然另记一笔")
                            }
                        } else Hint("尚未到期，不计入支出。到期后可在明细确认。")
                        OutlinedButton(onClick = { runAction { store.resolve(due, skip = true); onPanel(null) } },
                            enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("跳过这一次") }
                        TextButton(onClick = { onEdit(plan) },
                            enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("编辑计划") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PlanLine(name: String, detail: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value, style = MaterialTheme.typography.labelLarge)
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(17.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FixedExpenseScreen(
    schedule: FixedSchedule,
    now: LocalDateTime,
    month: YearMonth,
    onOverview: () -> Unit,
    onReview: (DueExpense) -> Unit,
    onEdit: (FixedPlan) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val plans = remember(schedule) {
        schedule.plans.map { plan -> plan to schedule.firstPending(plan)?.let { DueExpense(plan, it) } }
            .sortedWith(compareBy({ it.second?.date ?: LocalDate.MAX }, { it.first.time() }))
    }
    Column(modifier) {
        TopAppBar(
            title = { Text("固定支出") },
            actions = {
                TextButton(onClick = onAdd) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Text("添加")
                }
            }
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(onClick = onOverview, shape = MaterialTheme.shapes.large, color = colors.primaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CalendarMonth, null)
                        Spacer(Modifier.width(12.dp))
                        Text("${LedgerTimeFormatters.formatMonth(month)}安排", Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium)
                        Icon(Icons.Rounded.ChevronRight, null)
                    }
                }
            }
            if (plans.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Repeat, null, Modifier.size(44.dp), tint = colors.primary)
                    Text("还没有固定支出", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                    Hint("适合房租、通勤月卡和会员订阅，到期后确认入账。")
                    FilledTonalButton(onClick = onAdd) { Text("添加固定支出") }
                }
            }
            items(plans, key = { it.first.id }) { (plan, due) ->
                val ready = due?.isDue(now) == true
                Surface(
                    onClick = { if (due != null) onReview(due) else onEdit(plan) },
                    shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CategoryIconBadge(plan.category, plan.secondary, size = 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(plan.title(), style = MaterialTheme.typography.titleMedium)
                                Text(plan.scheduleLabel(), style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant)
                            }
                            Text(plan.money(), style = MaterialTheme.typography.titleMedium)
                        }
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val status = when {
                                due == null -> "已暂停"
                                ready -> "${due.date.format(dateFormat)} 待确认"
                                else -> "下次 ${due.date.format(dateFormat)}"
                            }
                            Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                color = if (ready) colors.primary else colors.onSurfaceVariant)
                            TextButton(onClick = { onEdit(plan) }) { Text("编辑") }
                            if (due != null && ready) {
                                FilledTonalButton(onClick = { onReview(due) }) { Text("核对") }
                            }
                        }
                    }
                }
            }
        }
    }
}
