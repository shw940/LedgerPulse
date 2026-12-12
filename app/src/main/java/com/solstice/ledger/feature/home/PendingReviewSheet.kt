package com.solstice.ledger.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.expenseRowTitle
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import kotlin.math.abs

internal val TransactionEvidence.isRefund: Boolean
    get() = transactionType == TransactionType.INCOME && categoryPrimary == "退款"

private enum class AmountChoice(val label: String) {
    KEEP("保留原金额"), REPLACE("采用新金额"), CUSTOM("手动填写")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PendingReviewSheet(
    evidence: TransactionEvidence,
    expenses: List<Expense>,
    readSources: suspend (Long) -> List<String>,
    onDismiss: () -> Unit,
    onMerge: (Expense, Long?) -> Unit,
    onSeparate: () -> Unit,
    onIgnore: () -> Unit
) {
    val refund = evidence.isRefund
    var query by remember(evidence.id) { mutableStateOf("") }
    val eligible = remember(expenses, evidence) {
        val bills = expenses.filter { bill ->
            !bill.isRefunded && bill.transactionType == TransactionType.EXPENSE && bill.currency == evidence.currency &&
                (!refund || bill.amountMinor >= evidence.amountMinor)
        }
        if (refund) bills.sortedByDescending { it.id in evidence.candidateExpenseIds }
        else bills.filter { it.id in evidence.candidateExpenseIds }.ifEmpty { bills }
    }
    val search = refund || eligible.none { it.id in evidence.candidateExpenseIds }
    val filtered = remember(eligible, query) {
        if (query.isBlank()) eligible else eligible.filter {
            expenseRowTitle(it).contains(query.trim(), true) || it.merchant.contains(query.trim(), true) ||
                LedgerTimeFormatters.formatFullDateTime(it.occurredAt).contains(query.trim())
        }
    }
    var selected by remember(evidence.id) { mutableStateOf(if (search) null else eligible.singleOrNull()) }
    val target = selected
    val sources by produceState(emptyList<String>(), target?.id) {
        value = target?.let { readSources(it.id) }.orEmpty()
    }
    var choice by remember(target) { mutableStateOf(AmountChoice.KEEP) }
    var input by remember(target) { mutableStateOf("") }
    fun money(value: Long) = MoneyFormatters.formatAmount(value, evidence.currency)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().imePadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(if (refund) "核对退款" else "核对支出", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${evidence.merchant.ifBlank { evidence.sourceAppName }}  ·  ${money(evidence.amountMinor)}",
                            style = MaterialTheme.typography.titleMedium)
                        Text("${evidence.sourceAppName}  ·  ${LedgerTimeFormatters.formatFullDateTime(evidence.occurredAt)}",
                            style = MaterialTheme.typography.bodySmall)
                        if (evidence.aiReason.isNotBlank()) Text(evidence.aiReason, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (target == null) {
                item {
                    Text(if (refund) "选择要抵扣的原支出" else "选择要合并的账单", style = MaterialTheme.typography.titleMedium)
                    if (search) {
                        if (refund) Text("仅显示同币种且剩余实付足够的支出", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(query, { query = it }, label = { Text("搜索商户或日期") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Row {
                        TextButton(onClick = onIgnore) { Text("忽略") }
                        if (!refund) TextButton(onClick = onSeparate) { Text("另记一笔") }
                    }
                }
                if (filtered.isEmpty()) item { Text("没有符合条件的原支出，可稍后处理") }
                items(filtered, key = { it.id }) { bill ->
                    ListItem(
                        headlineContent = { Text(expenseRowTitle(bill)) },
                        supportingContent = { Text(LedgerTimeFormatters.formatFullDateTime(bill.occurredAt)) },
                        trailingContent = { Text(money(bill.amountMinor)) },
                        modifier = Modifier.clickable { selected = bill }
                    )
                }
            } else {
                val different = target.amountMinor != evidence.amountMinor
                val finalAmount = when {
                    refund -> target.amountMinor - evidence.amountMinor
                    choice == AmountChoice.KEEP -> target.amountMinor
                    choice == AmountChoice.REPLACE -> evidence.amountMinor
                    else -> MoneyFormatters.parseMajorToMinor(input)
                }
                item {
                    Text("原支出  ·  ${expenseRowTitle(target)}  ${money(target.amountMinor)}",
                        style = MaterialTheme.typography.titleMedium)
                    Text(listOf(LedgerTimeFormatters.formatFullDateTime(target.occurredAt), sources.joinToString("、"), target.paymentMethodDisplay())
                        .filter { it.isNotBlank() }.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
                    if (refund || eligible.size > 1) TextButton(onClick = { selected = null }) { Text("重选原支出") }
                    if (different && !refund) {
                        Text("金额相差 ${money(abs(target.amountMinor - evidence.amountMinor))}",
                            color = MaterialTheme.colorScheme.primary)
                        AmountChoice.entries.forEach { option ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(choice == option, role = Role.RadioButton, onClick = { choice = option }),
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(choice == option, onClick = null)
                                Spacer(Modifier.width(12.dp))
                                Text(option.label, Modifier.weight(1f))
                                if (option != AmountChoice.CUSTOM) {
                                    Text(money(if (option == AmountChoice.KEEP) target.amountMinor else evidence.amountMinor))
                                }
                            }
                        }
                        if (choice == AmountChoice.CUSTOM) OutlinedTextField(
                            value = input,
                            onValueChange = { if (it.matches(Regex("""\d{0,16}(\.\d{0,2})?"""))) input = it },
                            label = { Text("实际支出（${target.currency}）") },
                            isError = input.isNotBlank() && finalAmount == null, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                item {
                    if (finalAmount != null) {
                        Text(if (refund && finalAmount == 0L) "将全额冲销这笔支出"
                            else "处理后仅计一笔支出 ${money(finalAmount)}", style = MaterialTheme.typography.titleMedium)
                    }
                    Button(
                        onClick = { onMerge(target, finalAmount.takeIf { !refund && different }) },
                        enabled = finalAmount != null,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (refund) "确认抵扣" else "确认合并") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = onIgnore) { Text("忽略新凭证") }
                        if (!refund) TextButton(onClick = onSeparate) { Text("另记一笔") }
                    }
                    if (!refund && different && Long.MAX_VALUE - target.amountMinor >= evidence.amountMinor) {
                        Text("另记一笔后共两笔支出 ${money(target.amountMinor + evidence.amountMinor)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
