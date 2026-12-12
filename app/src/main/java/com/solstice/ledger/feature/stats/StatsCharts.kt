package com.solstice.ledger.feature.stats

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.MoneyFormatters
import kotlin.math.roundToInt

private val plotInset = 12.dp

internal fun trendIndex(x: Float, width: Float, inset: Float, last: Int): Int {
    val t = ((x - inset) / (width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
    return (t * last).roundToInt()
}

// 以横轴相对位置采样，避免 7、28–31 和 12 个点之间切换时错位。
internal fun trendValue(heights: List<Float>, position: Float): Float {
    val at = position.coerceIn(0f, 1f) * heights.lastIndex
    val i = at.toInt()
    val next = heights[(i + 1).coerceAtMost(heights.lastIndex)]
    return heights[i] + (next - heights[i]) * (at - i)
}

@Composable
internal fun StatsLineChart(summary: PeriodStatsSummary, accent: Color, point: MutableState<Int?>, onOpen: (Int) -> Unit) {
    val buckets = summary.trendBuckets
    if (buckets.isEmpty()) return
    val hasRecords = summary.expenseCount > 0
    val last = buckets.lastIndex
    val peak = buckets.indices.maxBy { buckets[it].amountMinor }
    var selection by point
    val selected = selection?.coerceIn(0, last) ?: peak
    val bucket = buckets[selected]
    val amount = MoneyFormatters.formatAmount(bucket.amountMinor, summary.currency)
    val label = "${bucket.fullLabel}  ·  $amount"
    val currentIndex by rememberUpdatedState(selected)
    val open by rememberUpdatedState(onOpen)
    val colors = MaterialTheme.colorScheme
    val line = remember(buckets) {
        val max = buckets[peak].amountMinor.coerceAtLeast(1)
        buckets.map { it.amountMinor.toFloat() / max }
    }
    var previous by remember(hasRecords) { mutableStateOf(line) }
    var target by remember(hasRecords) { mutableStateOf(line) }
    val progress = remember(hasRecords) { Animatable(1f) }
    LaunchedEffect(line) {
        if (line != target) {
            previous = target.mapIndexed { i, y ->
                val from = trendValue(previous, i.toFloat() / target.lastIndex)
                from + (y - from) * progress.value
            }
            target = line
            progress.snapTo(0f)
            progress.animateTo(1f, LedgerMotion.enterSpec(STATS_MOTION_MS))
        }
    }

    val chart = Modifier.fillMaxWidth().height(102.dp).semantics {
        contentDescription = "${summary.periodLabel}${summary.transactionType.label}趋势"
        if (!hasRecords) stateDescription = "0 笔"
    }
    val plot = if (hasRecords) {
        TrendLabel(label, selected, last, accent, bucket.expenses.isNotEmpty()) { onOpen(selected) }
        chart
            .semantics {
                stateDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(selected.toFloat(), 0f..last.toFloat(), last - 1)
                setProgress { value ->
                    selection = value.roundToInt().coerceIn(0, last)
                    true
                }
                if (bucket.expenses.isNotEmpty()) onClick("查看该时段账单") { onOpen(selected); true }
            }
            .pointerInput(buckets, point) {
                detectTapGestures { position ->
                    val index = trendIndex(position.x, size.width.toFloat(), plotInset.toPx(), last)
                    if (index == currentIndex && buckets[index].expenses.isNotEmpty()) open(index)
                    else selection = index
                }
            }
            .pointerInput(buckets, point) {
                detectHorizontalDragGestures(
                    onDragStart = { selection = trendIndex(it.x, size.width.toFloat(), plotInset.toPx(), last) }
                ) { change, _ ->
                    selection = trendIndex(change.position.x, size.width.toFloat(), plotInset.toPx(), last)
                }
            }
    } else {
        // 保留金额标签的位置，翻到没有账单的周期时坐标轴不跳动。
        Spacer(Modifier.height(48.dp))
        chart
    }

    Canvas(plot) {
        val pad = plotInset.toPx()
        val width = (size.width - pad * 2).coerceAtLeast(1f)
        val bottom = size.height - 10.dp.toPx()
        val height = bottom - 9.dp.toPx()
        val t = progress.value
        fun point(fraction: Float): Offset {
            val a = trendValue(previous, fraction)
            val b = trendValue(target, fraction)
            return Offset(pad + width * fraction, bottom - height * (a + (b - a) * t))
        }
        repeat(3) { i ->
            val y = bottom - height * i / 2f
            drawLine(colors.outlineVariant.copy(alpha = .48f), Offset(pad, y), Offset(pad + width, y), .8.dp.toPx())
        }

        val path = Path()
        // 合并新旧折点，过渡不丢失原曲线的峰值。静止时只画当前周期。
        val positions = target.indices.map { it.toFloat() / target.lastIndex }
        val knots = if (t < 1f && previous.size != target.size) {
            (positions + previous.indices.map { it.toFloat() / previous.lastIndex }).distinct().sorted()
        } else positions
        knots.forEachIndexed { i, position ->
            val p = point(position)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, accent, style = Stroke(2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        path.lineTo(pad + width, bottom)
        path.lineTo(pad, bottom)
        path.close()
        drawPath(path, Brush.verticalGradient(listOf(accent.copy(alpha = .2f), accent.copy(alpha = .01f))))

        if (hasRecords) {
            val focus = point(selected.toFloat() / last)
            drawLine(
                accent.copy(alpha = .45f), focus, Offset(focus.x, bottom), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            )
            drawCircle(accent.copy(alpha = .14f), 9.dp.toPx(), focus)
            drawCircle(colors.surface, 6.dp.toPx(), focus)
            drawCircle(accent, 4.dp.toPx(), focus)
        }
    }
    TrendLabels(summary.periodType, buckets)
}

@Composable
private fun TrendLabel(
    label: String,
    selected: Int,
    last: Int,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    // 依据标签实测宽度钳制位置，确保点击区域与边缘处的文字一致。
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Box(
                Modifier.clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled, onClickLabel = "查看账单", onClick = onClick)
                    .heightIn(min = 48.dp), contentAlignment = Alignment.Center
            ) {
                Text(
                    label, Modifier.background(accent.copy(alpha = .1f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    color = accent, style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
                )
            }
        }
    ) { children, constraints ->
        val placeable = children.single().measure(constraints.copy(minWidth = 0))
        val width = constraints.maxWidth
        val inset = plotInset.roundToPx()
        val center = inset + (width - 2 * inset) * selected / last
        val left = (center - placeable.width / 2).coerceIn(0, width - placeable.width)
        layout(width, placeable.height) { placeable.place(left, 0) }
    }
}

@Composable
private fun TrendLabels(period: StatsPeriodType, buckets: List<TrendBucket>) {
    val last = buckets.lastIndex
    val maxTicks = when (period) {
        StatsPeriodType.WEEK -> 7
        StatsPeriodType.MONTH -> 6
        StatsPeriodType.YEAR -> 5
    }
    Layout(
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).clearAndSetSemantics {},
        content = {
            buckets.forEach { bucket ->
                Text(
                    if (period == StatsPeriodType.WEEK) bucket.shortLabel.removePrefix("周") else bucket.shortLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                )
            }
        }
    ) { measurables, constraints ->
        val labels = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val width = constraints.maxWidth
        val pad = plotInset.roundToPx()
        val gap = 6.dp.roundToPx()
        fun left(i: Int): Int {
            val x = pad + (width - 2 * pad) * i / last
            return (x - labels[i].width / 2).coerceIn(0, width - labels[i].width)
        }
        // 先实测文字，再均匀减少刻度，窄屏与大字号下都保留首尾日期。
        val ticks = (maxTicks - 1 downTo 1).firstNotNullOf { steps ->
            val indices = (0..steps).map { (it * last.toFloat() / steps).roundToInt() }
            indices.takeIf { steps == 1 || indices.zipWithNext().all { (a, b) ->
                left(a) + labels[a].width + gap <= left(b)
            } }
        }
        layout(width, labels.maxOf { it.height }) {
            ticks.forEach { labels[it].place(left(it), 0) }
        }
    }
}
