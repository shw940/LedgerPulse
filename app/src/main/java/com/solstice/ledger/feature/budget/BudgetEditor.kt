package com.solstice.ledger.feature.budget

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.store.BudgetRule

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BudgetEditor(
    target: BudgetRule,
    onDismiss: () -> Unit,
    onSave: (BudgetRule) -> Unit,
    onInherit: () -> Unit
) {
    val currency = target.currency
    val month = LedgerTimeFormatters.formatMonth(target.month)
    var onlyMonth by rememberSaveable { mutableStateOf(target.onlyMonth) }
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val amount = if (target.amount == 0L) "" else MoneyFormatters.formatPlainNumber(target.amount, currency)
        mutableStateOf(TextFieldValue(amount, TextRange(0, amount.length)))
    }
    val amount = MoneyFormatters.parseMajorToMinor(input.text)
    val invalid = input.text.isNotEmpty() && amount == null
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
            Text(target.category?.let { it.secondary.ifEmpty { it.primary } + "预算" } ?: "月预算",
                style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = input,
                onValueChange = {
                    if (it.text.matches(Regex("[0-9]{0,17}([.][0-9]{0,2})?"))) input = it
                },
                label = { Text("预算金额（$currency）") },
                singleLine = true, isError = invalid,
                supportingText = if (invalid) ({ Text("请输入有效的正数") }) else null,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            Column(Modifier.selectableGroup().padding(vertical = 10.dp)) {
                for (single in listOf(true, false)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(onlyMonth == single, role = Role.RadioButton) { onlyMonth = single },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = onlyMonth == single, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Text(if (single) "仅$month" else "$month 及以后")
                    }
                }
            }
            Button(enabled = amount != null, modifier = Modifier.fillMaxWidth(), onClick = {
                onSave(target.copy(amount = requireNotNull(amount), onlyMonth = onlyMonth))
            }) { Text("保存") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (target.amount > 0) {
                    TextButton(onClick = { onSave(target.copy(amount = 0, onlyMonth = onlyMonth)) }) {
                        Text("清除预算", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (target.onlyMonth) TextButton(onClick = onInherit) { Text("恢复沿用") }
            }
        }
    }
}
