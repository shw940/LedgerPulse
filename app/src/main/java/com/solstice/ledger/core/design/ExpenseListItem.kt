package com.solstice.ledger.core.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType

@Composable
internal fun ExpenseListItem(
    expense: Expense,
    fixed: Boolean = false,
    withDate: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val titleStyle = if (withDate) typography.titleMedium else typography.titleSmall
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            CategoryIconBadge(
                expense.categoryPrimary, expense.categorySecondary, expense.transactionType,
                size = if (withDate) 40.dp else 36.dp
            )
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    expenseRowTitle(expense), Modifier.weight(1f, fill = false),
                    style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (fixed) Icon(Icons.Rounded.EventRepeat, "定期支出", Modifier.size(15.dp), tint = colors.primary)
                MultiEvidenceBadge(count = expense.evidenceCount)
            }
        },
        supportingContent = {
            Text(
                expenseRowSubtitle(expense, withDate),
                style = if (withDate) typography.bodyMedium else typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            Text(
                MoneyFormatters.formatSignedAmount(expense.amountMinor, expense.currency, expense.transactionType),
                style = titleStyle,
                fontWeight = if (withDate) titleStyle.fontWeight else FontWeight.SemiBold,
                color = if (expense.transactionType == TransactionType.INCOME) LedgerSemanticColors.income() else colors.onSurface
            )
        }
    )
}
