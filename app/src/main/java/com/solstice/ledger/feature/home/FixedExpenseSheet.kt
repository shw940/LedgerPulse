package com.solstice.ledger.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.LedgerSegments
import com.solstice.ledger.core.design.expenseRowTitle
import com.solstice.ledger.core.model.*
import com.solstice.ledger.core.store.*
import com.solstice.ledger.feature.detail.CategoryPickerSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

internal sealed interface FixedPanel {
    data class Overview(val manage: Boolean = false) : FixedPanel
    data class Edit(val start: LocalDate, val plan: FixedPlan? = null, val draft: PendingExpenseDraft? = null) : FixedPanel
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
    today: LocalDate,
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
                is FixedPanel.Overview -> "固定支出"
                is FixedPanel.Edit -> if (panel.plan == null) "添加固定支出" else "编辑固定支出"
                is FixedPanel.Review -> panel.due.plan.name
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { onPanel(null) }, enabled = !busy) { Icon(Icons.Rounded.Close, "关闭") }
            }
            if (error) Text("操作未完成，请重新打开核对", color = colors.error)
            when (panel) {
                is FixedPanel.Overview -> {
                    val month = YearMonth.from(selected)
                    LedgerSegments(listOf("${month.monthValue}月安排", "管理计划"), if (panel.manage) 1 else 0,
                        colors.primary, Modifier.fillMaxWidth()) { onPanel(FixedPanel.Overview(it == 1)) }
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
                        if (panel.manage) {
                            if (schedule.plans.isEmpty()) item { Hint("添加会员月费、通勤周卡等，到期后确认入账。") }
                            items(schedule.plans, key = { it.id }) { plan ->
                                val first = schedule.firstPending(plan)
                                val status = when {
                                    first == null -> "已暂停"
                                    first <= today -> "${first.format(dateFormat)} 待确认"
                                    else -> "下次 ${first.format(dateFormat)}"
                                }
                                PlanLine(plan.name, "${plan.cycleLabel()} · $status", plan.money()) {
                                    onPanel(FixedPanel.Edit(plan.start(), plan))
                                }
                                if (first != null && first <= today) {
                                    TextButton(onClick = { onPanel(FixedPanel.Review(DueExpense(plan, first))) }) {
                                        Text("核对最早待确认的一期")
                                    }
                                }
                            }
                        } else {
                            if (pending.isEmpty() && linked.isEmpty() && skipped.isEmpty()) item {
                                Hint("${month.year}年${month.monthValue}月暂无固定支出")
                            }
                            items(pending) { due ->
                                val status = if (due.date > today) "计划" else "待确认"
                                PlanLine(due.plan.name, "${due.date.dayOfMonth}日 · ${due.plan.cycleLabel()} · $status", due.plan.money()) {
                                    onPanel(FixedPanel.Review(due))
                                }
                            }
                            items(linked) { bill ->
                                val date = LedgerTimeFormatters.toLocalDate(bill.occurredAt)
                                PlanLine(expenseRowTitle(bill), "${date.dayOfMonth}日 · 已入账",
                                    MoneyFormatters.formatAmount(bill.amountMinor, bill.currency)) { onDay(date) }
                            }
                            items(skipped) { (decision, plan) ->
                                PlanLine(plan.name, "${LocalDate.ofEpochDay(decision.day).dayOfMonth}日 · 已跳过", "恢复") {
                                    runAction { store.restore(decision) }
                                }
                            }
                        }
                    }
                    Button(onClick = { onPanel(FixedPanel.Edit(selected)) }, modifier = Modifier.fillMaxWidth()) {
                        Text("添加固定支出")
                    }
                }
                is FixedPanel.Edit -> {
                    PlanForm(panel, busy, today,
                        onSave = { plan -> runAction {
                            store.save(plan)
                            if (panel.plan == null) onDay(plan.start()) else onPanel(FixedPanel.Overview(true))
                        } },
                        onRemove = { plan -> runAction { store.remove(plan); onPanel(FixedPanel.Overview(true)) } }
                    )
                }
                is FixedPanel.Review -> {
                    val due = panel.due
                    val plan = due.plan
                    val matches = expenses.filter { it.id !in schedule.posted && due.matches(it) }
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(plan.money(), style = MaterialTheme.typography.headlineMedium)
                        Text("${due.date.format(dateFormat)} · ${plan.cycleLabel()} · ${plan.secondary.ifBlank { plan.category }}")
                        if (due.date <= today) {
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
                        TextButton(onClick = { onPanel(FixedPanel.Edit(plan.start(), plan)) },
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
private fun PlanForm(
    edit: FixedPanel.Edit,
    busy: Boolean,
    today: LocalDate,
    onSave: (FixedPlan) -> Unit,
    onRemove: (FixedPlan) -> Unit
) {
    val old = edit.plan
    val draft = edit.draft
    val currency = old?.currency ?: draft?.currency ?: "CNY"
    var name by rememberSaveable { mutableStateOf(old?.name ?: draft?.merchant.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf((old?.amount ?: draft?.amountMinor)?.takeIf { it > 0 }
        ?.let { MoneyFormatters.formatPlainNumber(it, currency) }.orEmpty()) }
    var period by rememberSaveable { mutableStateOf(old?.period ?: RepeatPeriod.MONTHLY) }
    var category by rememberSaveable { mutableStateOf(old?.category ?: draft?.categoryPrimary ?: "娱乐") }
    var secondary by rememberSaveable { mutableStateOf(old?.secondary ?: draft?.categorySecondary ?: "影音会员") }
    var start by rememberSaveable { mutableStateOf(edit.start) }
    var pickDate by remember { mutableStateOf(false) }
    var pickCategory by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val minor = MoneyFormatters.parseMajorToMinor(amount)
    val plan = FixedPlan(
        id = old?.id ?: 0, name = name.trim(), amount = minor ?: 0L, currency = currency,
        category = category, secondary = secondary, startDay = start.toEpochDay(), period = period,
        paused = old?.paused == true, activeFrom = if (old == null) start.toEpochDay() else today.toEpochDay()
    )
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { if (it.length <= 40) name = it }, label = { Text("名称") },
            placeholder = { Text("例如 停车月卡") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(amount, { if (it.matches(Regex("[0-9]{0,8}([.][0-9]{0,2})?"))) amount = it },
            label = { Text("金额（$currency）") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        LedgerSegments(RepeatPeriod.entries.map { it.label }, period.ordinal, MaterialTheme.colorScheme.primary,
            Modifier.fillMaxWidth()) { period = RepeatPeriod.entries[it] }
        PlanLine("起始日期", plan.cycleLabel(), start.format(dateFormat)) { pickDate = true }
        PlanLine("支出分类", category, secondary.ifBlank { category }) { pickCategory = true }
        if (!plan.paused) {
            val dates = plan.upcoming(maxOf(today, start)).take(3).joinToString("、") { "${it.monthValue}月${it.dayOfMonth}日" }
            Text("接下来三期  $dates", style = MaterialTheme.typography.bodySmall)
        }
        Hint(when {
            old != null -> "修改或暂停会替换尚未确认的安排。恢复时从当天继续，已入账的账单不变。"
            start < today -> "从起始日开始生成待确认安排，过去的日期也需手动确认。"
            else -> "到期后在明细确认入账。计划不会自动扣款。"
        })
        Button(onClick = { onSave(plan) }, enabled = !busy && name.isNotBlank() && minor != null,
            modifier = Modifier.fillMaxWidth()) { Text(if (old == null) "添加固定支出" else "保存修改") }
        if (old != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { onSave(old.copy(paused = !old.paused, activeFrom = today.toEpochDay())) },
                    enabled = !busy) { Text(if (old.paused) "恢复计划" else "暂停计划") }
                TextButton(onClick = { deleting = true }, enabled = !busy) {
                    Text("删除计划", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (pickCategory) CategoryPickerSheet(TransactionType.EXPENSE, category, secondary,
        onCommit = { p, s -> category = p; secondary = s }, onDismiss = { pickCategory = false })
    if (pickDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = start.toEpochDay() * 86_400_000L)
        DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { start = LocalDate.ofEpochDay(it / 86_400_000L) }
                pickDate = false
            }) { Text("确定") }
        }, dismissButton = { TextButton(onClick = { pickDate = false }) { Text("取消") } }) {
            DatePicker(picker)
        }
    }
    if (deleting && old != null) AlertDialog(onDismissRequest = { deleting = false },
        title = { Text("删除固定支出计划？") },
        text = { Text("删除「${old.name}」的重复安排，保留已入账的账单。") },
        confirmButton = { TextButton(onClick = { deleting = false; onRemove(old) }) { Text("删除计划") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } })
}
