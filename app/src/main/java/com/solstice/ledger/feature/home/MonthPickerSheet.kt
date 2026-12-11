package com.solstice.ledger.feature.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.DirectionalSlideContent
import com.solstice.ledger.core.design.hideSheetThen
import com.solstice.ledger.core.design.theme.LedgerMotion
import java.time.YearMonth

/**
 * 月份选择抽屉：年份翻页 + 4×3 月份宫格。选中月实心 primary，本月描边，未来月份不可选。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MonthPickerSheet(
    selected: YearMonth,
    maxMonth: YearMonth,
    onSelect: (YearMonth) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var year by remember { mutableIntStateOf(selected.year) }
    var pendingSelection by remember { mutableStateOf<YearMonth?>(null) }

    fun finishSelection() {
        val month = pendingSelection
        pendingSelection = null
        month?.let(onSelect)
        onDismiss()
    }

    fun select(month: YearMonth) {
        pendingSelection = month
        scope.hideSheetThen(sheetState, ::finishSelection)
    }

    ModalBottomSheet(
        onDismissRequest = ::finishSelection,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { year -= 1 }) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一年")
                }
                DirectionalSlideContent(
                    target = year,
                    modifier = Modifier.weight(1f)
                ) { y ->
                    Text(
                        text = "${y}年",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
                IconButton(
                    onClick = { year += 1 },
                    enabled = year < maxMonth.year
                ) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "下一年")
                }
            }

            DirectionalSlideContent(target = year) { y ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..12).chunked(4).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            row.forEach { m ->
                                val ym = YearMonth.of(y, m)
                                MonthCell(
                                    label = "${m}月",
                                    selected = ym == (pendingSelection ?: selected),
                                    isCurrent = ym == YearMonth.now(),
                                    enabled = ym <= maxMonth,
                                    onClick = { select(ym) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun MonthCell(
    label: String,
    selected: Boolean,
    isCurrent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (selected) scheme.primary else Color.Transparent,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "monthCellBg"
    )
    val fg by animateColorAsState(
        targetValue = when {
            selected -> scheme.onPrimary
            !enabled -> scheme.onSurface.copy(alpha = 0.38f)
            isCurrent -> scheme.primary
            else -> scheme.onSurface
        },
        animationSpec = LedgerMotion.fadeSpec(),
        label = "monthCellText"
    )
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(bg)
            .then(
                if (isCurrent && !selected) {
                    Modifier.border(BorderStroke(1.dp, scheme.primary), CircleShape)
                } else {
                    Modifier
                }
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = fg
        )
    }
}
