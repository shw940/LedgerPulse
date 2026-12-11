package com.solstice.ledger.ui.stats

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.analytics.AnnualLedgerReport
import com.solstice.ledger.domain.analytics.MerchantStat
import com.solstice.ledger.domain.analytics.MonthlyLedgerRow
import com.solstice.ledger.domain.analytics.PrimaryCategoryStat
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.LedgerTimeFormatters
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.ui.components.CategoryIconBadge
import com.solstice.ledger.ui.components.pressScaleEffect
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.LedgerSemanticColors
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal sealed class StatsDrillDown {
    data class Category(
        val stat: PrimaryCategoryStat,
        val currency: String,
        val type: TransactionType
    ) : StatsDrillDown()

    data class Bucket(
        val title: String,
        val subtitle: String,
        val amountMinor: Long,
        val expenses: List<Expense>,
        val currency: String,
        val type: TransactionType,
        val singleDay: Boolean = false,
        val mixedTypes: Boolean = false
    ) : StatsDrillDown()

    data class Merchant(
        val stat: MerchantStat,
        val currency: String,
        val type: TransactionType
    ) : StatsDrillDown()
}

/**
 * 账单行标题去重规则：优先商户；商户为空或等于一级分类时改用二级分类，避免同一行重复显示分类名。
 */
internal fun statsExpenseRowTitle(expense: Expense): String {
    val merchant = expense.merchant.trim()
    val primary = expense.categoryPrimary.trim()
    val secondary = expense.categorySecondary.trim()
    return when {
        merchant.isNotEmpty() && merchant != primary -> merchant
        secondary.isNotEmpty() -> secondary
        primary.isNotEmpty() -> primary
        else -> "未分类"
    }
}

/**
 * 账单行副标题：「时间 · 支付方式」，支付方式为空时只显示时间。
 */
internal fun statsExpenseRowSubtitle(expense: Expense, withDate: Boolean = true): String {
    val time = if (withDate) {
        LedgerTimeFormatters.formatDateTime(expense.occurredAt)
    } else {
        LedgerTimeFormatters.formatTime(expense.occurredAt)
    }
    val method = expense.paymentMethodDisplay().trim()
    return if (method.isNotEmpty()) "$time · $method" else time
}

private fun formatSignedPlain(minor: Long): String {
    val absFormatted = MoneyFormatters.formatPlainNumber(abs(minor))
    return if (minor < 0L) "−$absFormatted" else absFormatted
}

@Composable
internal fun AnnualLedgerTableCard(
    report: AnnualLedgerReport,
    currentMonth: YearMonth,
    onMonthClick: (MonthlyLedgerRow) -> Unit
) {
    val incomeColor = LedgerSemanticColors.income()
    val expenseColor = LedgerSemanticColors.expense()
    val orderedRows = remember(report.months) { report.months.sortedBy { it.month } }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 表头
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "月份",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(0.62f)
                )
                Text(
                    text = "收入",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "支出",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "结余",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )

            orderedRows.forEachIndexed { idx, row ->
                val rowYm = YearMonth.of(report.year, row.month)
                val isCurrentMonth = rowYm == currentMonth
                val isFuture = rowYm.isAfter(currentMonth)
                val isEmpty = row.count == 0
                val canClick = !isFuture && row.count > 0

                val weight = if (isCurrentMonth) FontWeight.SemiBold else FontWeight.Normal
                val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (isFuture) 0.35f else 0.55f
                )
                val rowBg = if (isCurrentMonth) {
                    MaterialTheme.colorScheme.surfaceContainerLow
                } else {
                    Color.Transparent
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .background(rowBg)
                        .let { if (canClick) it.clickable { onMonthClick(row) } else it }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${row.month}月",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = weight,
                        color = when {
                            isFuture -> mutedColor
                            isCurrentMonth -> MaterialTheme.colorScheme.onSurface
                            isEmpty -> mutedColor
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        modifier = Modifier.weight(0.62f)
                    )
                    Text(
                        text = if (isFuture) "—" else MoneyFormatters.formatPlainNumber(row.incomeMinor),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = weight,
                        color = when {
                            isFuture -> mutedColor
                            row.incomeMinor > 0L -> incomeColor
                            else -> mutedColor
                        },
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (isFuture) "—" else MoneyFormatters.formatPlainNumber(row.expenseMinor),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = weight,
                        color = when {
                            isFuture -> mutedColor
                            row.expenseMinor > 0L -> expenseColor
                            else -> mutedColor
                        },
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (isFuture) "—" else formatSignedPlain(row.balanceMinor),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isCurrentMonth) FontWeight.SemiBold else FontWeight.Medium,
                        color = when {
                            isFuture || isEmpty -> mutedColor
                            else -> LedgerSemanticColors.balance(row.balanceMinor)
                        },
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (idx < orderedRows.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )

            // 年度合计行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "合计",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(0.62f)
                )
                Text(
                    text = MoneyFormatters.formatPlainNumber(report.totalIncomeMinor),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (report.totalIncomeMinor > 0L) incomeColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = MoneyFormatters.formatPlainNumber(report.totalExpenseMinor),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = expenseColor,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatSignedPlain(report.totalBalanceMinor),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = LedgerSemanticColors.balance(report.totalBalanceMinor),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun CategoryRankingListItem(
    stat: PrimaryCategoryStat,
    currency: String,
    transactionType: TransactionType,
    sliceColor: Color,
    isHighlighted: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val animatedProgress by animateFloatAsState(
        targetValue = stat.percentage.coerceIn(0.02f, 1f),
        animationSpec = tween(
            durationMillis = LedgerMotion.MEDIUM,
            easing = LedgerMotion.Emphasized
        ),
        label = "categoryProgress"
    )
    val rowBg by animateColorAsState(
        targetValue = if (isHighlighted) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            Color.Transparent
        },
        animationSpec = LedgerMotion.fadeSpec(),
        label = "categoryRowHighlight"
    )
    val amountColor = if (transactionType == TransactionType.INCOME) {
        LedgerSemanticColors.income()
    } else {
        LedgerSemanticColors.expense()
    }

    ListItem(
        modifier = Modifier
            .background(rowBg)
            .pressScaleEffect(interactionSource, pressedScale = 0.985f)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            CategoryIconBadge(
                primary = stat.primary,
                secondary = "",
                type = transactionType,
                size = 40.dp
            )
        },
        headlineContent = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(sliceColor)
                    )
                    Text(
                        text = stat.primary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${String.format(Locale.US, "%.1f", stat.percentage * 100f)}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val deltaPct = stat.deltaPercent
                    if (deltaPct != null && abs(deltaPct) >= 10f) {
                        val isUp = deltaPct > 0f
                        Text(
                            text = "${if (isUp) "↑" else "↓"}${abs(deltaPct).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = MoneyFormatters.formatAmount(stat.amountMinor, currency),
                    style = MaterialTheme.typography.titleMedium,
                    color = amountColor,
                    maxLines = 1
                )
            }
        },
        supportingContent = {
            Column(
                modifier = Modifier.padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "${stat.count} 笔",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                    color = sliceColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    gapSize = 0.dp,
                    drawStopIndicator = {}
                )
            }
        }
    )
}

@Composable
internal fun MerchantRankingListItem(
    stat: MerchantStat,
    currency: String,
    transactionType: TransactionType,
    progressColorProvider: () -> Color,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val animatedProgress by animateFloatAsState(
        targetValue = stat.percentage.coerceIn(0.02f, 1f),
        animationSpec = tween(
            durationMillis = LedgerMotion.MEDIUM,
            easing = LedgerMotion.Emphasized
        ),
        label = "merchantProgress"
    )
    val amountColor = if (transactionType == TransactionType.INCOME) {
        LedgerSemanticColors.income()
    } else {
        LedgerSemanticColors.expense()
    }

    ListItem(
        modifier = Modifier
            .pressScaleEffect(interactionSource, pressedScale = 0.985f)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            CategoryIconBadge(
                primary = stat.primaryCategory,
                secondary = "",
                type = transactionType,
                size = 40.dp
            )
        },
        headlineContent = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stat.merchant,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )
                Text(
                    text = MoneyFormatters.formatAmount(stat.amountMinor, currency),
                    style = MaterialTheme.typography.titleMedium,
                    color = amountColor,
                    maxLines = 1
                )
            }
        },
        supportingContent = {
            Column(
                modifier = Modifier.padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "${stat.count} 笔 · ${String.format(Locale.US, "%.1f", stat.percentage * 100f)}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                DeferredColorProgressIndicator(
                    progress = { animatedProgress },
                    colorProvider = progressColorProvider,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                )
            }
        }
    )
}

@Composable
private fun DeferredColorProgressIndicator(
    progress: () -> Float,
    colorProvider: () -> Color,
    modifier: Modifier = Modifier
) {
    LinearProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = colorProvider(),
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        gapSize = 0.dp,
        drawStopIndicator = {}
    )
}

@Composable
internal fun TopBillRankingListItem(
    rank: Int,
    expense: Expense,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isTop3 = rank <= 3
    val isIncome = expense.transactionType == TransactionType.INCOME
    val badgeBg = when {
        isTop3 && isIncome -> LedgerSemanticColors.incomeContainer()
        isTop3 -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val badgeFg = when {
        isTop3 && isIncome -> LedgerSemanticColors.income()
        isTop3 -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    ListItem(
        modifier = Modifier
            .pressScaleEffect(interactionSource, pressedScale = 0.985f)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$rank",
                    style = MaterialTheme.typography.labelLarge,
                    color = badgeFg
                )
            }
        },
        headlineContent = {
            Text(
                text = statsExpenseRowTitle(expense),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Text(
                text = statsExpenseRowSubtitle(expense, withDate = true),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            Text(
                text = MoneyFormatters.formatSignedAmount(
                    amountMinor = expense.amountMinor,
                    currency = expense.currency,
                    type = expense.transactionType
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (isIncome) LedgerSemanticColors.income() else LedgerSemanticColors.expense()
            )
        }
    )
}

@Composable
internal fun StatsDrillDownSheetContent(
    drillDown: StatsDrillDown,
    onExpenseClick: (Long) -> Unit
) {
    when (drillDown) {
        is StatsDrillDown.Category -> CategoryDrillDownSheet(
            stat = drillDown.stat,
            currency = drillDown.currency,
            type = drillDown.type,
            onExpenseClick = onExpenseClick
        )
        is StatsDrillDown.Bucket -> GenericDrillDownSheet(
            title = drillDown.title,
            subtitle = drillDown.subtitle,
            amountText = if (drillDown.mixedTypes) {
                MoneyFormatters.formatSignedBalance(drillDown.amountMinor, drillDown.currency)
            } else {
                MoneyFormatters.formatAmount(drillDown.amountMinor, drillDown.currency)
            },
            amountColor = when {
                drillDown.mixedTypes -> LedgerSemanticColors.balance(drillDown.amountMinor)
                drillDown.type == TransactionType.INCOME -> LedgerSemanticColors.income()
                else -> LedgerSemanticColors.expense()
            },
            expenses = drillDown.expenses,
            withDate = !drillDown.singleDay,
            onExpenseClick = onExpenseClick
        )
        is StatsDrillDown.Merchant -> GenericDrillDownSheet(
            title = drillDown.stat.merchant,
            subtitle = "${drillDown.stat.count} 笔 · 占 ${(drillDown.stat.percentage * 100f).roundToInt()}%",
            amountText = MoneyFormatters.formatAmount(drillDown.stat.amountMinor, drillDown.currency),
            amountColor = if (drillDown.type == TransactionType.INCOME) {
                LedgerSemanticColors.income()
            } else {
                LedgerSemanticColors.expense()
            },
            expenses = drillDown.stat.expenses,
            withDate = true,
            onExpenseClick = onExpenseClick
        )
    }
}

@Composable
private fun CategoryDrillDownSheet(
    stat: PrimaryCategoryStat,
    currency: String,
    type: TransactionType,
    onExpenseClick: (Long) -> Unit
) {
    val amountColor = if (type == TransactionType.INCOME) {
        LedgerSemanticColors.income()
    } else {
        LedgerSemanticColors.expense()
    }
    val secondarySummary = remember(stat.secondaries) {
        if (stat.secondaries.size <= 1) ""
        else stat.secondaries.take(4).joinToString(" · ") { sec ->
            "${sec.secondary} ${(sec.percentage * 100f).roundToInt()}%"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                CategoryIconBadge(stat.primary, "", type = type, size = 38.dp)
                Column {
                    Text(
                        text = stat.primary,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${stat.count} 笔 · 占 ${(stat.percentage * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = MoneyFormatters.formatAmount(stat.amountMinor, currency),
                style = MaterialTheme.typography.titleMedium,
                color = amountColor
            )
        }

        if (secondarySummary.isNotEmpty()) {
            Text(
                text = secondarySummary,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
        ) {
            items(stat.expenses, key = { it.id }) { exp ->
                DrillDownExpenseRow(
                    expense = exp,
                    withDate = true,
                    onClick = { onExpenseClick(exp.id) }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun GenericDrillDownSheet(
    title: String,
    subtitle: String,
    amountText: String,
    amountColor: Color,
    expenses: List<Expense>,
    withDate: Boolean,
    onExpenseClick: (Long) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = amountText,
                style = MaterialTheme.typography.titleMedium,
                color = amountColor
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
        ) {
            items(expenses, key = { it.id }) { exp ->
                DrillDownExpenseRow(
                    expense = exp,
                    withDate = withDate,
                    onClick = { onExpenseClick(exp.id) }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DrillDownExpenseRow(
    expense: Expense,
    withDate: Boolean,
    onClick: () -> Unit
) {
    val isIncome = expense.transactionType == TransactionType.INCOME
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            CategoryIconBadge(
                primary = expense.categoryPrimary,
                secondary = expense.categorySecondary,
                type = expense.transactionType,
                size = 38.dp
            )
        },
        headlineContent = {
            Text(
                text = statsExpenseRowTitle(expense),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Text(
                text = statsExpenseRowSubtitle(expense, withDate = withDate),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            Text(
                text = MoneyFormatters.formatSignedAmount(
                    amountMinor = expense.amountMinor,
                    currency = expense.currency,
                    type = expense.transactionType
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (isIncome) LedgerSemanticColors.income() else LedgerSemanticColors.expense()
            )
        }
    )
}
