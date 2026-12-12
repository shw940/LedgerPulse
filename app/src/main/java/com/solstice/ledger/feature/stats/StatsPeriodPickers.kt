package com.solstice.ledger.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.DirectionalSlideContent
import com.solstice.ledger.core.design.MonthPickerGrid
import com.solstice.ledger.core.design.PeriodPickerSheet
import com.solstice.ledger.core.design.PickerCell
import com.solstice.ledger.core.design.PickerHeader
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val spokenDate = DateTimeFormatter.ofPattern("yyyy年M月d日")

@Composable
internal fun WeekPickerSheet(
    selected: LocalDate,
    today: LocalDate,
    onSelect: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val currentMonth = YearMonth.from(today)
    // 跨月周优先在包含至少四天的月份显示，本周则显示今天所在月。
    var month by remember {
        mutableStateOf(if (selected == today.with(DayOfWeek.MONDAY)) currentMonth else YearMonth.from(selected.plusDays(3)))
    }
    var pickingMonth by remember { mutableStateOf(false) }

    PeriodPickerSheet(selected, onSelect, onDismiss) { weekStart, select ->
        if (pickingMonth) {
            MonthPickerGrid(month, currentMonth) {
                month = it
                pickingMonth = false
            }
        } else {
            PickerHeader(
                title = "${month.year}年${month.monthValue}月",
                pageUnit = "月",
                canGoNext = month < currentMonth,
                onPrev = { month = month.minusMonths(1) },
                onNext = { month = month.plusMonths(1) },
                onTitleClick = { pickingMonth = true }
            )
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                "一二三四五六日".forEach { day ->
                    Text(
                        text = day.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center
                    )
                }
            }
            DirectionalSlideContent(target = month) { page ->
                WeekGrid(page, weekStart, today, select)
            }
        }
    }
}

@Composable
private fun WeekGrid(month: YearMonth, selected: LocalDate, today: LocalDate, onSelect: (LocalDate) -> Unit) {
    val currentWeek = today.with(DayOfWeek.MONDAY)
    val weeks = remember(month) { calendarWeekStarts(month) }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        weeks.forEach { monday ->
            val label = "${monday.format(spokenDate)}至${monday.plusDays(6).format(spokenDate)}"
            PickerCell(
                selected = monday == selected,
                isCurrent = monday == currentWeek,
                enabled = monday <= currentWeek,
                onClick = { onSelect(monday) },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }
            ) { color ->
                repeat(7) { index ->
                    val day = monday.plusDays(index.toLong())
                    val outsideMonth = day.month != month.month
                    Text(
                        text = day.dayOfMonth.toString(),
                        color = if (outsideMonth && monday != selected) color.copy(alpha = color.alpha * 0.6f) else color,
                        fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).clearAndSetSemantics {}
                    )
                }
            }
        }
    }
}

@Composable
internal fun YearPickerSheet(
    selected: Int,
    currentYear: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var endYear by remember { mutableIntStateOf(yearPageEnd(selected, currentYear)) }
    PeriodPickerSheet(selected, onSelect, onDismiss) { selectedYear, select ->
        PickerHeader(
            title = "${endYear - YEARS_PER_PAGE + 1} – ${endYear}年",
            pageUnit = "页",
            canGoNext = endYear < currentYear,
            onPrev = { endYear -= YEARS_PER_PAGE },
            onNext = { endYear += YEARS_PER_PAGE }
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 204.dp * LocalDensity.current.fontScale) 2 else 3
            DirectionalSlideContent(target = endYear) { end ->
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (end - YEARS_PER_PAGE + 1..end).chunked(columns).forEach { years ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            years.forEach { year ->
                                PickerCell(
                                    selected = year == selectedYear,
                                    isCurrent = year == currentYear,
                                    enabled = year <= currentYear,
                                    onClick = { select(year) },
                                    modifier = Modifier.weight(1f)
                                ) { color ->
                                    Text(
                                        text = year.toString(),
                                        color = color,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (year == selectedYear) FontWeight.Medium else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
