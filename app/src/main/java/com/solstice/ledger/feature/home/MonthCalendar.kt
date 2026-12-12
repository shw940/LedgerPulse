package com.solstice.ledger.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.store.DueExpense
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

@Composable
private fun fixedInk() = if (MaterialTheme.colorScheme.surfaceContainer.luminance() < .5f)
    Color(0xFFFFBC70) else Color(0xFFA55408)

@Composable
internal fun MonthCalendar(
    selected: LocalDate,
    today: LocalDate,
    days: Map<LocalDate, CalendarDay>,
    onSelect: (LocalDate) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shades = remember(colors.primary, colors.surfaceContainer) {
        val weights = if (colors.surfaceContainer.luminance() < .5f) {
            listOf(.16f, .28f, .41f, .94f)
        } else {
            listOf(.19f, .34f, .54f, .94f)
        }
        weights.map { colors.primary.copy(alpha = it).compositeOver(colors.surfaceContainer) }
    }
    val month = YearMonth.from(selected)
    val offset = month.atDay(1).dayOfWeek.value - 1
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(vertical = 6.dp)) {
            "一二三四五六日".forEach { weekday ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(weekday.toString(), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        }
        repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
            Row(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                repeat(7) { col ->
                    val number = week * 7 + col + 1 - offset
                    if (number !in 1..month.lengthOfMonth()) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val date = month.atDay(number)
                        DayCell(
                            date, date == selected, date == today, days[date] ?: CalendarDay(),
                            shades, Modifier.weight(1f)
                        ) { onSelect(date) }
                    }
                }
            }
        }
        val returnLabel = when {
            selected == today -> null
            month == YearMonth.from(today) -> "今天"
            else -> "回本月"
        }
        CalendarLegend(shades, returnLabel) { onSelect(today) }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    selected: Boolean,
    today: Boolean,
    day: CalendarDay,
    shades: List<Color>,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val fill = shades.getOrNull(day.heat - 1) ?: Color.Transparent
    val label = buildString {
        append("${date.monthValue}月${date.dayOfMonth}日")
        if (today) append("，今天")
        if (day.hasBill) append("，有账单")
        if (day.heat > 0) append("，支出热度${day.heat}级")
        day.fixed?.let { append("，定期支出${it.label}") }
    }
    val outline = when {
        selected -> Modifier.border(2.5.dp, colors.primary, shape)
        today -> Modifier.border(1.dp, colors.primary, shape)
        else -> Modifier
    }
    Box(
        modifier.semantics { contentDescription = label }.clip(RoundedCornerShape(8.dp))
            .selectable(selected, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.padding(1.dp).widthIn(max = 54.dp).fillMaxWidth()) {
            Box(
                Modifier.fillMaxWidth().then(outline).padding(3.5.dp).heightIn(min = 39.dp)
                    .background(fill, RoundedCornerShape(10.dp)).padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    date.dayOfMonth.toString(), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected || today) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        day.heat == shades.size -> colors.onPrimary
                        day.heat == 0 && (today || selected) -> colors.primary
                        else -> colors.onSurface
                    }
                )
            }
            if (day.fixed != null) {
                Icon(
                    Icons.Rounded.EventRepeat, contentDescription = null,
                    modifier = Modifier.align(Alignment.TopEnd).size(17.dp)
                        .background(if (day.heat == 0 && !selected && !today) Color.Transparent else colors.surfaceContainer, CircleShape)
                        .padding(1.5.dp),
                    tint = when (day.fixed) {
                        FixedMark.DUE -> fixedInk()
                        FixedMark.UPCOMING -> colors.onSurfaceVariant
                        FixedMark.POSTED -> colors.onSurfaceVariant.copy(alpha = .78f)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarLegend(shades: List<Color>, returnLabel: String?, onToday: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = MaterialTheme.typography.labelMedium
    BoxWithConstraints(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
        val center = maxWidth >= 110.dp + 204.dp * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (returnLabel != null && center) Spacer(Modifier.width(54.dp))
            FlowRow(
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("支出少", style = label, color = colors.onSurfaceVariant)
                    shades.forEach { Box(Modifier.size(12.dp).background(it, RoundedCornerShape(3.dp))) }
                    Text("多", style = label, color = colors.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.EventRepeat, null, Modifier.size(16.dp), tint = fixedInk())
                    Text("定期支出", style = label, color = colors.onSurfaceVariant)
                }
            }
            if (returnLabel != null) {
                TextButton(onClick = onToday, modifier = Modifier.widthIn(min = 54.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp)) { Text(returnLabel, style = label) }
            }
        }
    }
}

@Composable
internal fun FixedExpenseRow(due: DueExpense, now: LocalDateTime, onClick: () -> Unit) {
    val ready = due.isDue(now)
    val ink = if (ready) fixedInk() else MaterialTheme.colorScheme.onSurfaceVariant
    val plan = due.plan
    val status = if (ready) "待确认" else "未到期"
    ListItem(
        modifier = Modifier.padding(horizontal = 4.dp).clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(Modifier.size(36.dp).background(ink.copy(alpha = .1f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.EventRepeat, null, Modifier.size(19.dp), tint = ink)
            }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(plan.title(), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
                Text(status, Modifier.background(ink.copy(alpha = .10f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = ink)
            }
        },
        supportingContent = { Text("${plan.scheduleLabel()} · 未入账", style = MaterialTheme.typography.bodySmall) },
        trailingContent = { Text(MoneyFormatters.formatAmount(plan.amount, plan.currency), color = ink,
            style = MaterialTheme.typography.titleSmall) }
    )
}
