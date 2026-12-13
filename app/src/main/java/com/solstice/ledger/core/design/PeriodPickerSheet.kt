package com.solstice.ledger.core.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.LedgerTimeFormatters
import java.time.YearMonth

@Composable
internal fun MonthNavigator(month: YearMonth, onChange: (YearMonth) -> Unit) {
    val lastMonth = YearMonth.of(2100, 12)
    var picking by remember { mutableStateOf(false) }
    PickerHeader(
        title = LedgerTimeFormatters.formatMonth(month),
        pageUnit = "月",
        canGoNext = month < lastMonth,
        onPrev = { if (month > YearMonth.of(1, 1)) onChange(month.minusMonths(1)) },
        onNext = { onChange(month.plusMonths(1)) },
        onTitleClick = { picking = true }
    )
    if (picking) {
        MonthPickerSheet(month, lastMonth, onChange, onDismiss = { picking = false })
    }
}

@Composable
internal fun MonthPickerSheet(
    selected: YearMonth,
    maxMonth: YearMonth,
    onSelect: (YearMonth) -> Unit,
    onDismiss: () -> Unit
) {
    PeriodPickerSheet(selected, onSelect, onDismiss) { month, select ->
        MonthPickerGrid(month, maxMonth, select)
    }
}

/** 周历内也可浏览这个宫格，浏览月份不提交到明细页。 */
@Composable
internal fun MonthPickerGrid(selected: YearMonth, maxMonth: YearMonth, onSelect: (YearMonth) -> Unit) {
    var year by remember { mutableIntStateOf(selected.year) }
    val currentMonth = YearMonth.now()
    PickerHeader(
        title = "${year}年",
        pageUnit = "年",
        canGoNext = year < maxMonth.year,
        onPrev = { year-- },
        onNext = { year++ }
    )
    DirectionalSlideContent(target = year) { y ->
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..12).chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { m ->
                        val month = YearMonth.of(y, m)
                        PickerCell(
                            selected = month == selected,
                            isCurrent = month == currentMonth,
                            enabled = month <= maxMonth,
                            onClick = { onSelect(month) },
                            modifier = Modifier.weight(1f)
                        ) { color ->
                            Text(
                                text = "${m}月",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (month == selected) FontWeight.Medium else FontWeight.Normal,
                                color = color
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 只在点选并收起抽屉后提交，翻页和取消都不改变外层状态。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T : Any> PeriodPickerSheet(
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable (T, (T) -> Unit) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<T?>(null) }

    fun finishSelection() {
        val result = pending
        pending = null
        result?.let(onSelect)
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = ::finishSelection, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content(pending ?: selected) { value ->
                if (pending == null) {
                    pending = value
                    scope.hideSheetThen(sheetState, ::finishSelection)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
internal fun PickerHeader(
    title: String,
    pageUnit: String,
    canGoNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onTitleClick: (() -> Unit)? = null
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrev) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一$pageUnit")
        }
        val action = if (onTitleClick == null) Modifier else Modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = "切换月份", onClick = onTitleClick)
        Row(
            modifier = Modifier.weight(1f).then(action).heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false),
                textAlign = TextAlign.Center
            )
            if (onTitleClick != null) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        IconButton(onClick = onNext, enabled = canGoNext) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = "下一$pageUnit")
        }
    }
}

@Composable
internal fun PickerCell(
    selected: Boolean,
    isCurrent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.(Color) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (selected) scheme.primary else Color.Transparent,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "periodCellBg"
    )
    val fg by animateColorAsState(
        targetValue = when {
            selected -> scheme.onPrimary
            !enabled -> scheme.onSurface.copy(alpha = 0.38f)
            isCurrent -> scheme.primary
            else -> scheme.onSurface
        },
        animationSpec = LedgerMotion.fadeSpec(),
        label = "periodCellText"
    )
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(bg)
            .then(
                if (isCurrent && !selected) {
                    Modifier.border(BorderStroke(1.dp, scheme.primary), CircleShape)
                } else {
                    Modifier
                }
            )
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) { content(fg) }
}
