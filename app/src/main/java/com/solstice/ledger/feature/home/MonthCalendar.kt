package com.solstice.ledger.feature.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.store.DueExpense
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

@Composable
private fun fixedInk() = if (MaterialTheme.colorScheme.surfaceContainer.luminance() < .5f)
    Color(0xFFFFBC70) else Color(0xFFA55408)

@Composable
private fun MarkDot(color: Color) {
    Box(Modifier.size(5.dp).background(color, CircleShape))
}

@Composable
internal fun MonthCalendar(
    selected: LocalDate,
    today: LocalDate,
    recorded: Set<LocalDate>,
    fixed: Set<LocalDate>,
    onSelect: (LocalDate) -> Unit,
    onOpenFixed: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val dot = colors.onSurfaceVariant.copy(alpha = .68f)
    val month = YearMonth.from(selected)
    val offset = month.atDay(1).dayOfWeek.value - 1
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(Modifier.padding(vertical = 6.dp)) {
            "一二三四五六日".forEach { weekday ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(weekday.toString(), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        }
        repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                repeat(7) { col ->
                    val number = week * 7 + col + 1 - offset
                    if (number !in 1..month.lengthOfMonth()) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val date = month.atDay(number)
                        val chosen = date == selected
                        val hasBill = date in recorded
                        val hasPlan = date in fixed
                        val bg by animateColorAsState(if (chosen) colors.primary else Color.Transparent,
                            LedgerMotion.fadeSpec(), label = "calendarSelection")
                        val ink = when {
                            chosen -> colors.onPrimary
                            date == today -> colors.primary
                            else -> colors.onSurface
                        }
                        val label = buildString {
                            append("${date.monthValue}月${number}日")
                            if (date == today) append("，今天")
                            if (hasBill) append("，有账单")
                            if (hasPlan) append("，固定支出")
                        }
                        Box(Modifier.weight(1f).semantics { contentDescription = label }
                            .clip(shape).selectable(chosen, role = Role.Button) { onSelect(date) },
                            contentAlignment = Alignment.Center) {
                            Column(
                                modifier = Modifier.padding(1.dp).widthIn(max = 43.dp).fillMaxWidth().heightIn(min = 43.dp)
                                    .background(bg, shape)
                                    .then(if (date == today && !chosen) Modifier.border(1.dp, colors.primary, shape) else Modifier)
                                    .padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                            ) {
                                Text(number.toString(), style = MaterialTheme.typography.bodyMedium, color = ink,
                                    fontWeight = if (chosen || date == today) FontWeight.Bold else FontWeight.Medium)
                                Row(Modifier.height(14.dp), horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    if (hasBill) MarkDot(if (chosen) ink else dot)
                                    if (hasPlan) Icon(Icons.Rounded.Repeat, null, Modifier.size(14.dp),
                                        tint = if (chosen) ink else fixedInk())
                                }
                            }
                        }
                    }
                }
            }
        }
        val showToday = selected != today && month == YearMonth.from(today)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showToday && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f) {
                Spacer(Modifier.width(58.dp))
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                MarkDot(dot)
                Text("有账单", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Spacer(Modifier.width(5.dp))
                Row(Modifier.clip(shape).clickable(onClick = onOpenFixed).heightIn(min = 44.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Repeat, null, Modifier.size(15.dp), tint = fixedInk())
                    Spacer(Modifier.width(4.dp))
                    Text("固定支出", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                }
            }
            if (showToday) {
                TextButton(onClick = { onSelect(today) }, modifier = Modifier.widthIn(min = 58.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp)) { Text("今天", style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

@Composable
internal fun FixedExpenseRow(due: DueExpense, now: LocalDateTime, onClick: () -> Unit) {
    val ink = fixedInk()
    val plan = due.plan
    val status = if (!due.isDue(now)) "计划" else "待确认"
    ListItem(
        modifier = Modifier.padding(horizontal = 4.dp).clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(Modifier.size(36.dp).background(ink.copy(alpha = .1f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Repeat, null, Modifier.size(19.dp), tint = ink)
            }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(plan.title(), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
                Text(status, Modifier.background(ink.copy(alpha = .10f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = ink)
            }
        },
        supportingContent = { Text("${plan.scheduleLabel()} · 未计入支出", style = MaterialTheme.typography.bodySmall) },
        trailingContent = { Text(MoneyFormatters.formatAmount(plan.amount, plan.currency), color = ink,
            style = MaterialTheme.typography.titleSmall) }
    )
}
