package com.solstice.ledger.feature.stats

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.CategoryIconBadge
import com.solstice.ledger.core.design.LedgerSegments
import com.solstice.ledger.core.design.ExpenseRowTimeFormat
import com.solstice.ledger.core.design.categoryAccentColors
import com.solstice.ledger.core.design.expenseRowSubtitle
import com.solstice.ledger.core.design.expenseRowTitle
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import java.util.Locale

private fun percent(fraction: Float) = String.format(Locale.CHINA, "%.1f%%", fraction * 100)

@Composable
internal fun RankingHeading(count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("分类排行", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("$count 个分类", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun CategoryRankRow(
    category: PrimaryCategoryStat,
    summary: PeriodStatsSummary,
    modifier: Modifier,
    onClick: () -> Unit
) {
    RankRow(
        title = category.primary, amount = MoneyFormatters.formatAmount(category.amountMinor, summary.currency),
        primary = category.primary, type = summary.transactionType, share = category.percentage,
        accent = categoryAccentColors(category.primary, summary.transactionType).second,
        modifier = modifier, onClick = onClick
    )
}

@Composable
internal fun BillRow(
    expense: Expense,
    total: Long,
    accent: Color,
    modifier: Modifier,
    onClick: () -> Unit
) {
    RankRow(
        title = expenseRowTitle(expense),
        amount = MoneyFormatters.formatSignedAmount(expense.amountMinor, expense.currency, expense.transactionType),
        primary = expense.primaryName, secondary = expense.categorySecondary, type = expense.transactionType,
        share = ExpenseAnalytics.share(expense.amountMinor, total), accent = accent, modifier = modifier,
        subtitle = expenseRowSubtitle(expense, ExpenseRowTimeFormat.CHINESE_DATE_TIME) +
            if (expense.secondaryName == expenseRowTitle(expense)) "" else " · ${expense.secondaryName}",
        onClick = onClick
    )
}

@Composable
private fun RankRow(
    title: String,
    amount: String,
    primary: String,
    type: TransactionType,
    share: Float,
    accent: Color,
    modifier: Modifier,
    onClick: () -> Unit,
    secondary: String = "",
    subtitle: String? = null
) {
    val colors = MaterialTheme.colorScheme
    val fraction by animateFloatAsState(share, LedgerMotion.enterSpec(STATS_MOTION_MS), label = "statsShare")
    Row(
        modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CategoryIconBadge(primary, secondary, type, size = 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = maxWidth < (125 + amount.length * 9).dp * LocalDensity.current.fontScale
                val value: @Composable () -> Unit = {
                    Text(amount, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                percent(share), Modifier.padding(horizontal = 8.dp),
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                            )
                        }
                        if (!stacked) value()
                    }
                    if (stacked) Box(Modifier.align(Alignment.End)) { value() }
                }
            }
            if (subtitle == null) Box(
                Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                    .background(colors.onSurface.copy(alpha = .08f))
            ) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f))
                        .background(accent, RoundedCornerShape(2.dp))
                )
            }
            if (subtitle != null) {
                Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BillControls(
    category: PrimaryCategoryStat,
    type: TransactionType,
    accent: Color,
    byTime: Boolean,
    selected: String?,
    onSort: (Boolean) -> Unit,
    onSelect: (String?) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "${type.label}明细", Modifier.align(Alignment.CenterVertically),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
            )
            LedgerSegments(
                listOf("按金额", "按时间"), if (byTime) 1 else 0, accent,
                Modifier.width(132.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
            ) { onSort(it == 1) }
        }
        if (category.secondaries.size > 1) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SecondaryOption("全部", selected == null, accent) { onSelect(null) }
                category.secondaries.forEach { stat ->
                    SecondaryOption(
                        "${stat.secondary} ${percent(stat.percentage)}", selected == stat.secondary, accent
                    ) { onSelect(stat.secondary) }
                }
            }
        }
    }
}

@Composable
private fun SecondaryOption(text: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.clip(RoundedCornerShape(12.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            modifier = Modifier
                .background(
                    if (selected) accent.copy(alpha = .12f) else colors.onSurface.copy(alpha = .05f),
                    RoundedCornerShape(10.dp)
                ).padding(horizontal = 10.dp, vertical = 7.dp),
            color = if (selected) accent else colors.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
internal fun BucketBills(bucket: TrendBucket, currency: String, onExpenseClick: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Text(
            "${bucket.fullLabel}  ·  ${MoneyFormatters.formatAmount(bucket.amountMinor, currency)}",
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center
        )
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 20.dp)) {
            items(bucket.expenses, key = { it.id }) { expense ->
                BillRow(expense, bucket.amountMinor, MaterialTheme.colorScheme.primary, Modifier) {
                    onExpenseClick(expense.id)
                }
            }
        }
    }
}
