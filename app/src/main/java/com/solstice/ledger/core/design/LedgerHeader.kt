package com.solstice.ledger.core.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.MoneyFormatters

@Composable
internal fun SettingsButton(badge: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        BadgedBox(badge = { if (badge) Badge() }) {
            Icon(Icons.Rounded.Tune, "设置", Modifier.size(22.dp))
        }
    }
}

/** 保持金额精确到分。按实际字宽适配长金额，不用浮点数做金额插值。 */
@Composable
internal fun LedgerTotal(amount: Long, currency: String, centered: Boolean = false) {
    val symbol = MoneyFormatters.currencySymbol(currency)
    val number = MoneyFormatters.formatPlainNumber(amount, currency)
    val integer = number.substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
    val fraction = number.removePrefix(number.substringBefore('.'))
    val base = if (centered) 36.sp else 40.sp
    val style = MaterialTheme.typography.displaySmall.copy(
        fontSize = base, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", letterSpacing = (-.5).sp
    )
    BoxWithConstraints(
        Modifier.fillMaxWidth(),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart
    ) {
        val width = rememberTextMeasurer().measure(symbol + integer + fraction, style).size.width
        val size = base * (constraints.maxWidth.toFloat() / width.coerceAtLeast(1)).coerceAtMost(1f)
        Text(buildAnnotatedString {
            withStyle(SpanStyle(fontSize = size * .64f, fontWeight = FontWeight.Medium)) { append(symbol) }
            append(integer)
            withStyle(SpanStyle(fontSize = size * .75f)) { append(fraction) }
        }, style = style.copy(fontSize = size), maxLines = 1)
    }
}

@Composable
internal fun LedgerSegments(
    labels: List<String>,
    selected: Int,
    accent: Color,
    modifier: Modifier,
    onSelect: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val position by animateFloatAsState(
        selected.toFloat(), LedgerMotion.enterSpec(190), label = "segmentSelection"
    )
    BoxWithConstraints(modifier) {
        val width = maxWidth / labels.size
        Box(
            Modifier.matchParentSize().padding(vertical = 5.dp)
                .background(colors.onSurface.copy(alpha = .065f), RoundedCornerShape(16.dp))
        )
        Box(
            Modifier.matchParentSize().padding(vertical = 8.dp)
        ) {
            Box(
                Modifier.offset { IntOffset((width * position).roundToPx(), 0) }.width(width).fillMaxHeight().padding(horizontal = 3.dp)
                    .background(colors.surfaceContainer, RoundedCornerShape(12.dp))
            )
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            labels.forEachIndexed { index, text ->
                Text(
                    text,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .selectable(index == selected, role = Role.Tab) { onSelect(index) }
                        .heightIn(min = 48.dp).padding(vertical = 10.dp)
                        .wrapContentHeight(Alignment.CenterVertically),
                    style = if (labels.size == 3) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected == index) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected == index) accent else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
