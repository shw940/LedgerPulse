package com.solstice.ledger.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import com.solstice.ledger.core.design.expenseRowTitle
import com.solstice.ledger.core.model.*
import com.solstice.ledger.core.store.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FixedExpenseSheet(
    due: DueExpense,
    store: FixedExpenses,
    schedule: FixedSchedule,
    expenses: List<Expense>,
    now: LocalDateTime,
    onEdit: (FixedPlan) -> Unit,
    onDismiss: () -> Unit,
    onDay: (LocalDate) -> Unit
) {
    val plan = due.plan
    val matches = remember(due, schedule, expenses) {
        schedule.candidates(due, expenses).toList()
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember(due) { mutableStateOf(false) }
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
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !busy }),
        containerColor = colors.surfaceContainer
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(plan.title(), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onDismiss, enabled = !busy) { Icon(Icons.Rounded.Close, "关闭") }
            }
            if (error) Text("操作未完成，请重新打开核对", color = colors.error)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(MoneyFormatters.formatAmount(plan.amount, plan.currency), style = MaterialTheme.typography.headlineMedium)
                Text("${due.date.format(fixedDateFormat)} · ${plan.scheduleLabel()} · ${plan.secondary.ifBlank { plan.category }}")
                if (plan.note.isNotBlank()) Text(plan.note, style = MaterialTheme.typography.bodyMedium)
                if (due.isDue(now)) {
                    if (matches.isNotEmpty()) {
                        Hint("当天有同金额支出，关联后不会重复记账。")
                        matches.forEach { bill ->
                            PlanLine(expenseRowTitle(bill), "${LedgerTimeFormatters.formatTime(bill.occurredAt)} · ${bill.categoryDisplay()}", "关联这笔") {
                                runAction { store.resolve(due, existingId = bill.id); onDay(due.date) }
                            }
                        }
                    } else Hint("确认后入账，不会扣款。")
                    Button(onClick = { runAction { store.resolve(due); onDay(due.date) } },
                        enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (matches.isEmpty()) "确认入账" else "仍然另记一笔")
                    }
                } else Hint("到期后可确认入账。")
                OutlinedButton(onClick = { runAction { store.resolve(due, skip = true); onDismiss() } },
                    enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("跳过这一次") }
                TextButton(onClick = { onEdit(plan) },
                    enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("编辑计划") }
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
