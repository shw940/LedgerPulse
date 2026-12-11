package com.solstice.ledger.feature.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.solstice.ledger.core.model.MoneyFormatters

/** 月度总预算设置对话框（从原总览页迁移）。保存 0 表示清除预算。 */
@Composable
internal fun BudgetEditDialog(
    initialMinor: Long,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit
) {
    var input by remember {
        mutableStateOf(if (initialMinor > 0L) MoneyFormatters.formatPlainNumber(initialMinor) else "")
    }
    var errorMsg by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("月预算") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    errorMsg = ""
                },
                label = { Text("每月预算（元）") },
                placeholder = { Text("例如 3000") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = errorMsg.isNotBlank(),
                supportingText = if (errorMsg.isNotBlank()) {
                    { Text(errorMsg) }
                } else null,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (input.isBlank()) {
                        onSave(0L)
                        return@TextButton
                    }
                    val minor = MoneyFormatters.parseMajorToMinor(input)
                    if (minor == null) {
                        errorMsg = "请输入大于 0 的金额"
                    } else {
                        onSave(minor)
                    }
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            Row {
                if (initialMinor > 0L) {
                    TextButton(onClick = { onSave(0L) }) {
                        Text("清除预算")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        }
    )
}
