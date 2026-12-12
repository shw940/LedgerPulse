package com.solstice.ledger.feature.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.pressScaleEffect
import com.solstice.ledger.core.design.rememberLedgerHaptics
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MoneyFormatters
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class DonutSlice(
    val label: String,
    val amountMinor: Long,
    val percentage: Float,
    val count: Int,
    val color: Color,
    val categoryStat: PrimaryCategoryStat?,
    val expenses: List<Expense>
)

@Stable
private class AnimatedChartRatios(
    private val fromRatiosProvider: () -> List<Float>,
    private val toRatiosProvider: () -> List<Float>,
    private val fromAvgProvider: () -> Float,
    private val toAvgProvider: () -> Float,
    private val progressProvider: () -> Float
) {
    fun ratioAt(index: Int): Float {
        val t = progressProvider()
        val start = fromRatiosProvider().getOrElse(index) { 0f }
        val end = toRatiosProvider().getOrElse(index) { 0f }
        return start + (end - start) * t
    }

    val avgRatio: Float
        get() {
            val t = progressProvider()
            val start = fromAvgProvider()
            val end = toAvgProvider()
            return start + (end - start) * t
        }
}

@Composable
private fun rememberAnimatedChartRatios(
    buckets: List<TrendBucket>,
    averageMinor: Long,
    scaleMax: Long = 1L
): AnimatedChartRatios {
    val maxVal = maxOf(scaleMax, buckets.maxOfOrNull { it.amountMinor } ?: 0L)
    val targetRatios = remember(buckets, maxVal) {
        buckets.map { (it.amountMinor.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f) }
    }
    val targetAvgRatio = remember(averageMinor, maxVal) {
        if (averageMinor > 0L) (averageMinor.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f) else 0f
    }

    var fromRatios by remember { mutableStateOf(List(targetRatios.size) { 0f }) }
    var lastTargets by remember { mutableStateOf(List(targetRatios.size) { 0f }) }
    var fromAvg by remember { mutableFloatStateOf(0f) }
    var lastAvgTarget by remember { mutableFloatStateOf(0f) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(targetRatios, targetAvgRatio) {
        val t = progress.value
        val snapshot = if (lastTargets.isEmpty()) {
            List(targetRatios.size) { 0f }
        } else if (lastTargets.size == targetRatios.size) {
            List(targetRatios.size) { i ->
                val s = fromRatios.getOrElse(i) { 0f }
                val e = lastTargets.getOrElse(i) { 0f }
                s + (e - s) * t
            }
        } else {
            val oldLast = lastTargets.lastIndex.coerceAtLeast(1)
            val newLast = targetRatios.lastIndex.coerceAtLeast(1)
            List(targetRatios.size) { i ->
                val mapped = ((i.toFloat() / newLast) * oldLast).roundToInt().coerceIn(0, lastTargets.lastIndex)
                val s = fromRatios.getOrElse(mapped) { 0f }
                val e = lastTargets.getOrElse(mapped) { 0f }
                s + (e - s) * t
            }
        }
        fromRatios = snapshot
        lastTargets = targetRatios

        fromAvg = fromAvg + (lastAvgTarget - fromAvg) * t
        lastAvgTarget = targetAvgRatio

        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = LedgerMotion.MEDIUM,
                easing = LedgerMotion.Emphasized
            )
        )
    }

    return remember(targetRatios, targetAvgRatio) {
        AnimatedChartRatios(
            fromRatiosProvider = { fromRatios },
            toRatiosProvider = { targetRatios },
            fromAvgProvider = { fromAvg },
            toAvgProvider = { targetAvgRatio },
            progressProvider = { progress.value }
        )
    }
}

@Composable
private fun DeferredColorText(
    text: String,
    style: TextStyle,
    colorProvider: () -> Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    Text(
        text = text,
        style = style,
        fontWeight = fontWeight,
        color = colorProvider(),
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier
    )
}

@Composable
internal fun ChartCalloutBanner(
    title: String,
    valueText: String,
    accentColorProvider: () -> Color,
    canDrillDown: Boolean,
    onDrillDown: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickModifier = if (canDrillDown) {
        Modifier
            .pressScaleEffect(interactionSource, pressedScale = 0.98f)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onDrillDown
            )
    } else {
        Modifier
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .then(clickModifier)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .drawBehind { drawRect(accentColorProvider()) }
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (canDrillDown) {
                DeferredColorText(
                    text = "明细 ›",
                    style = MaterialTheme.typography.labelMedium,
                    colorProvider = accentColorProvider,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

@Composable
internal fun InteractiveTrendLineChart(
    current: List<TrendBucket>,
    comparison: List<TrendBucket>,
    selectedIdx: Int?,
    averageMinor: Long,
    lineColorProvider: () -> Color,
    onSelectIndex: (Int) -> Unit,
    onDrillDownIndex: (Int) -> Unit
) {
    // 短月没有的日期不补零，横轴按两期中较长的一期对齐。
    val buckets = remember(current, comparison) { current + comparison.drop(current.size) }
    val maxVal = (current.maxOfOrNull { it.amountMinor } ?: 0L).coerceAtLeast(1L)
    val scale = maxOf(maxVal, comparison.maxOfOrNull { it.amountMinor } ?: 0L)
    val animatedRatios = rememberAnimatedChartRatios(current, averageMinor, scale)
    val comparisonColor = MaterialTheme.colorScheme.tertiary
    val peakIndex = buckets.indexOfFirst { it.amountMinor == maxVal && it.amountMinor > 0L }
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val nodeSurface = MaterialTheme.colorScheme.surfaceContainer
    val density = LocalDensity.current
    val haptics = rememberLedgerHaptics()

    val areaPath = remember { Path() }
    val linePath = remember { Path() }
    val avgDashEffect = remember(density) {
        with(density) {
            PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f)
        }
    }
    val selectedDashEffect = remember(density) {
        with(density) {
            PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()), 0f)
        }
    }

    val selectedPosition = remember(buckets) { Animatable(0f) }
    val hadSelectionRef = remember(buckets) { booleanArrayOf(false) }

    LaunchedEffect(buckets, selectedIdx) {
        val target = selectedIdx
        if (target == null || target !in buckets.indices) {
            hadSelectionRef[0] = false
            return@LaunchedEffect
        }
        if (!hadSelectionRef[0]) {
            selectedPosition.snapTo(target.toFloat())
            hadSelectionRef[0] = true
        } else {
            selectedPosition.animateTo(
                targetValue = target.toFloat(),
                animationSpec = LedgerMotion.indicator
            )
        }
    }

    val currentSelectedIdx by rememberUpdatedState(selectedIdx)
    val currentOnSelect by rememberUpdatedState(onSelectIndex)
    val currentOnDrillDown by rememberUpdatedState(onDrillDownIndex)

    val labelIndices = remember(buckets.size) {
        when {
            buckets.size <= 7 -> buckets.indices.toSet()
            buckets.size == 12 -> setOf(0, 2, 5, 8, 11)
            else -> setOf(0, 6, 13, 20, buckets.lastIndex)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .pointerInput(buckets) {
                    detectTapGestures { offset ->
                        if (buckets.isEmpty()) return@detectTapGestures
                        val padX = 12.dp.toPx()
                        val usableWidth = (size.width - padX * 2f).coerceAtLeast(1f)
                        val step = if (buckets.size > 1) usableWidth / (buckets.size - 1) else usableWidth
                        val idx = ((offset.x - padX) / step).roundToInt().coerceIn(0, buckets.lastIndex)
                        if (currentSelectedIdx == idx && buckets[idx].expenses.isNotEmpty()) {
                            currentOnDrillDown(idx)
                        } else {
                            currentOnSelect(idx)
                        }
                    }
                }
                .pointerInput(buckets, haptics) {
                    fun indexForX(x: Float): Int {
                        val padX = 12.dp.toPx()
                        val usableWidth = (size.width - padX * 2f).coerceAtLeast(1f)
                        val step = if (buckets.size > 1) usableWidth / (buckets.size - 1) else usableWidth
                        return ((x - padX) / step).roundToInt().coerceIn(0, buckets.lastIndex)
                    }
                    var lastDragIdx: Int? = null
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (buckets.isEmpty()) return@detectHorizontalDragGestures
                            val idx = indexForX(offset.x)
                            lastDragIdx = idx
                            if (idx != currentSelectedIdx) {
                                haptics.tick()
                                currentOnSelect(idx)
                            }
                        },
                        onDragEnd = { lastDragIdx = null },
                        onDragCancel = { lastDragIdx = null }
                    ) { change, _ ->
                        if (buckets.isEmpty()) return@detectHorizontalDragGestures
                        val idx = indexForX(change.position.x)
                        if (idx != lastDragIdx) {
                            lastDragIdx = idx
                            haptics.tick()
                            currentOnSelect(idx)
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (buckets.isEmpty()) return@Canvas
                val lineColor = lineColorProvider()
                val padX = 12.dp.toPx()
                val padTop = 14.dp.toPx()
                val padBottom = 10.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val usableH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                val step = if (buckets.size > 1) usableW / (buckets.size - 1) else 0f

                drawLine(
                    color = gridColor.copy(alpha = 0.45f),
                    start = Offset(padX, padTop),
                    end = Offset(size.width - padX, padTop),
                    strokeWidth = 1.dp.toPx()
                )
                drawLine(
                    color = gridColor.copy(alpha = 0.7f),
                    start = Offset(padX, padTop + usableH),
                    end = Offset(size.width - padX, padTop + usableH),
                    strokeWidth = 1.dp.toPx()
                )

                val avgRatio = animatedRatios.avgRatio
                if (avgRatio > 0f) {
                    val avgY = padTop + usableH * (1f - avgRatio.coerceIn(0f, 1f))
                    drawLine(
                        color = gridColor,
                        start = Offset(padX, avgY),
                        end = Offset(size.width - padX, avgY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = avgDashEffect
                    )
                }

                var prior: Offset? = null
                comparison.forEachIndexed { index, bucket ->
                    val point = Offset(padX + index * step, padTop + usableH * (1f - bucket.amountMinor.toFloat() / scale))
                    prior?.let { drawLine(comparisonColor, it, point, 2.dp.toPx(), pathEffect = avgDashEffect) }
                    drawCircle(comparisonColor, if (index == selectedIdx) 4.dp.toPx() else 2.dp.toPx(), point)
                    prior = point
                }
                val points = current.indices.map { idx ->
                    val x = if (buckets.size == 1) size.width / 2f else padX + idx * step
                    val ratio = animatedRatios.ratioAt(idx).coerceIn(0f, 1f)
                    val y = padTop + usableH * (1f - ratio)
                    Offset(x, y)
                }

                val selectedCenter = if (selectedIdx != null && selectedIdx in points.indices) {
                    val animPos = selectedPosition.value
                    val selPos = (if (hadSelectionRef[0]) animPos else selectedIdx.toFloat())
                        .coerceIn(0f, points.lastIndex.toFloat())
                    val selX = if (buckets.size == 1) size.width / 2f else padX + selPos * step
                    val lo = floor(selPos).toInt().coerceIn(0, points.lastIndex)
                    val hi = ceil(selPos).toInt().coerceIn(0, points.lastIndex)
                    val frac = (selPos - lo).coerceIn(0f, 1f)
                    val selY = points[lo].y + (points[hi].y - points[lo].y) * frac
                    Offset(selX, selY)
                } else {
                    null
                }

                if (selectedCenter != null) {
                    drawLine(
                        color = lineColor.copy(alpha = 0.45f),
                        start = Offset(selectedCenter.x, padTop),
                        end = Offset(selectedCenter.x, padTop + usableH),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = selectedDashEffect
                    )
                }

                if (points.size >= 2) {
                    areaPath.reset()
                    areaPath.moveTo(points.first().x, padTop + usableH)
                    points.forEach { p -> areaPath.lineTo(p.x, p.y) }
                    areaPath.lineTo(points.last().x, padTop + usableH)
                    areaPath.close()
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(lineColor.copy(alpha = 0.16f), Color.Transparent),
                            startY = padTop,
                            endY = padTop + usableH
                        )
                    )

                    linePath.reset()
                    linePath.moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        linePath.lineTo(points[i].x, points[i].y)
                    }
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(
                            width = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }

                val compactMode = buckets.size > 14
                points.forEachIndexed { idx, pt ->
                    val amount = buckets[idx].amountMinor
                    val isPeak = idx == peakIndex
                    if (isPeak) {
                        drawCircle(color = lineColor, radius = 4.5.dp.toPx(), center = pt)
                        drawCircle(color = nodeSurface, radius = 2.dp.toPx(), center = pt)
                    } else if (amount > 0L) {
                        drawCircle(color = lineColor, radius = if (compactMode) 2.8.dp.toPx() else 3.5.dp.toPx(), center = pt)
                        drawCircle(color = nodeSurface, radius = 1.4.dp.toPx(), center = pt)
                    } else if (!compactMode) {
                        drawCircle(color = gridColor, radius = 2.5.dp.toPx(), center = pt)
                        drawCircle(color = nodeSurface, radius = 1.2.dp.toPx(), center = pt)
                    }
                }

                if (selectedCenter != null) {
                    drawCircle(color = lineColor.copy(alpha = 0.22f), radius = 9.dp.toPx(), center = selectedCenter)
                    drawCircle(color = lineColor, radius = 5.dp.toPx(), center = selectedCenter)
                    drawCircle(color = nodeSurface, radius = 2.2.dp.toPx(), center = selectedCenter)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            buckets.forEachIndexed { idx, bucket ->
                if (idx in labelIndices) {
                    if (idx == selectedIdx) {
                        DeferredColorText(
                            text = bucket.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            colorProvider = lineColorProvider,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Text(
                            text = bucket.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun InteractiveTrendBarChart(
    buckets: List<TrendBucket>,
    selectedIdx: Int?,
    averageMinor: Long,
    barColorProvider: () -> Color,
    onSelectIndex: (Int) -> Unit,
    onDrillDownIndex: (Int) -> Unit
) {
    val animatedRatios = rememberAnimatedChartRatios(buckets = buckets, averageMinor = averageMinor)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val emptyBarColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val density = LocalDensity.current
    val haptics = rememberLedgerHaptics()

    val avgDashEffect = remember(density) {
        with(density) {
            PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f)
        }
    }
    val unselectedAlphaState = animateFloatAsState(
        targetValue = if (selectedIdx != null) 0.34f else 0.85f,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "barUnselectedAlpha"
    )

    val currentSelectedIdx by rememberUpdatedState(selectedIdx)
    val currentOnSelect by rememberUpdatedState(onSelectIndex)
    val currentOnDrillDown by rememberUpdatedState(onDrillDownIndex)

    val labelIndices = remember(buckets.size) {
        when {
            buckets.size <= 7 -> buckets.indices.toSet()
            buckets.size == 12 -> setOf(0, 2, 5, 8, 11)
            else -> setOf(0, 6, 13, 20, buckets.lastIndex)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .pointerInput(buckets) {
                    detectTapGestures { offset ->
                        if (buckets.isEmpty()) return@detectTapGestures
                        val padX = 6.dp.toPx()
                        val usableWidth = (size.width - padX * 2f).coerceAtLeast(1f)
                        val slot = usableWidth / buckets.size
                        val idx = ((offset.x - padX) / slot).toInt().coerceIn(0, buckets.lastIndex)
                        if (currentSelectedIdx == idx && buckets[idx].expenses.isNotEmpty()) {
                            currentOnDrillDown(idx)
                        } else {
                            currentOnSelect(idx)
                        }
                    }
                }
                .pointerInput(buckets, haptics) {
                    fun indexForX(x: Float): Int {
                        val padX = 6.dp.toPx()
                        val usableWidth = (size.width - padX * 2f).coerceAtLeast(1f)
                        val slot = usableWidth / buckets.size
                        return ((x - padX) / slot).toInt().coerceIn(0, buckets.lastIndex)
                    }
                    var lastDragIdx: Int? = null
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (buckets.isEmpty()) return@detectHorizontalDragGestures
                            val idx = indexForX(offset.x)
                            lastDragIdx = idx
                            if (idx != currentSelectedIdx) {
                                haptics.tick()
                                currentOnSelect(idx)
                            }
                        },
                        onDragEnd = { lastDragIdx = null },
                        onDragCancel = { lastDragIdx = null }
                    ) { change, _ ->
                        if (buckets.isEmpty()) return@detectHorizontalDragGestures
                        val idx = indexForX(change.position.x)
                        if (idx != lastDragIdx) {
                            lastDragIdx = idx
                            haptics.tick()
                            currentOnSelect(idx)
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (buckets.isEmpty()) return@Canvas
                val barColor = barColorProvider()
                val unselectedAlpha = unselectedAlphaState.value
                val padX = 6.dp.toPx()
                val padTop = 12.dp.toPx()
                val padBottom = 6.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val usableH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                val slot = usableW / buckets.size
                val barW = (slot * if (buckets.size > 15) 0.62f else 0.46f).coerceIn(4.dp.toPx(), 24.dp.toPx())
                val radius = (barW / 2f).coerceAtMost(6.dp.toPx())

                drawLine(
                    color = gridColor.copy(alpha = 0.7f),
                    start = Offset(padX, padTop + usableH),
                    end = Offset(size.width - padX, padTop + usableH),
                    strokeWidth = 1.dp.toPx()
                )

                val avgRatio = animatedRatios.avgRatio
                if (avgRatio > 0f) {
                    val avgY = padTop + usableH * (1f - avgRatio.coerceIn(0f, 1f))
                    drawLine(
                        color = gridColor,
                        start = Offset(padX, avgY),
                        end = Offset(size.width - padX, avgY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = avgDashEffect
                    )
                }

                val minH = 3.dp.toPx()
                buckets.forEachIndexed { idx, bucket ->
                    val centerX = padX + idx * slot + slot / 2f
                    val left = centerX - barW / 2f
                    val isSelected = idx == selectedIdx
                    val animatedRatio = animatedRatios.ratioAt(idx).coerceIn(0f, 1f)
                    if (bucket.amountMinor > 0L || animatedRatio > 0.005f) {
                        val barH = (usableH * animatedRatio).coerceAtLeast(minH)
                        val top = padTop + usableH - barH
                        val color = if (isSelected) {
                            barColor
                        } else {
                            barColor.copy(alpha = unselectedAlpha)
                        }
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(left, top),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(radius, radius)
                        )
                    } else {
                        drawRoundRect(
                            color = if (isSelected) barColor.copy(alpha = 0.45f) else emptyBarColor,
                            topLeft = Offset(left, padTop + usableH - minH),
                            size = Size(barW, minH),
                            cornerRadius = CornerRadius(minH / 2f, minH / 2f)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            buckets.forEachIndexed { idx, bucket ->
                if (idx in labelIndices) {
                    if (idx == selectedIdx) {
                        DeferredColorText(
                            text = bucket.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            colorProvider = barColorProvider,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Text(
                            text = bucket.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MonthCalendarHeatmap(
    days: List<CalendarHeatmapDay>,
    startOffset: Int,
    selectedIdx: Int?,
    accentColorProvider: () -> Color,
    onAccentColor: Color,
    onSelectDay: (Int) -> Unit
) {
    val weekHeaders = listOf("一", "二", "三", "四", "五", "六", "日")
    val totalCells = startOffset + days.size
    val rows = (totalCells + 6) / 7
    val surfaceContainerHigh = MaterialTheme.colorScheme.surfaceContainerHigh

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            weekHeaders.forEach { h ->
                Text(
                    text = h,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        for (r in 0 until rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (c in 0 until 7) {
                    val cellIdx = r * 7 + c
                    val dayIdx = cellIdx - startOffset
                    val day = days.getOrNull(dayIdx)
                    if (day == null) {
                        Spacer(modifier = Modifier.weight(1f).aspectRatio(1.1f))
                    } else {
                        val isSelected = dayIdx == selectedIdx
                        val hasSpend = day.amountMinor > 0L
                        val baseBgColor = if (day.isFuture && !hasSpend) {
                            surfaceContainerHigh.copy(alpha = 0.45f)
                        } else {
                            surfaceContainerHigh
                        }
                        val targetAccentAlpha = when {
                            !hasSpend -> 0f
                            day.intensity >= 0.75f -> 1f
                            day.intensity >= 0.45f -> 0.65f
                            day.intensity >= 0.22f -> 0.36f
                            else -> 0.20f
                        }
                        val lastSpendAlphaRef = remember { floatArrayOf(if (hasSpend) targetAccentAlpha else 0.20f) }
                        if (hasSpend) {
                            lastSpendAlphaRef[0] = targetAccentAlpha
                        }
                        val fillFractionState = animateFloatAsState(
                            targetValue = if (hasSpend) 1f else 0f,
                            animationSpec = LedgerMotion.fadeSpec(),
                            label = "heatmapCellFill"
                        )
                        val accentAlphaState = animateFloatAsState(
                            targetValue = lastSpendAlphaRef[0],
                            animationSpec = LedgerMotion.fadeSpec(),
                            label = "heatmapCellAlpha"
                        )
                        val borderColor by animateColorAsState(
                            targetValue = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                            animationSpec = LedgerMotion.fadeSpec(),
                            label = "heatmapCellBorder"
                        )
                        val fgColor = when {
                            hasSpend && day.intensity >= 0.45f -> onAccentColor
                            day.isFuture -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1.1f)
                                .clip(RoundedCornerShape(8.dp))
                                .drawBehind {
                                    val fillFraction = fillFractionState.value
                                    val color = if (fillFraction <= 0.001f) {
                                        baseBgColor
                                    } else {
                                        lerp(
                                            baseBgColor,
                                            accentColorProvider().copy(alpha = accentAlphaState.value),
                                            fillFraction
                                        )
                                    }
                                    drawRect(color)
                                }
                                .border(1.5.dp, borderColor, RoundedCornerShape(8.dp))
                                .clickable { onSelectDay(dayIdx) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${day.dayOfMonth}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (hasSpend) FontWeight.Medium else FontWeight.Normal,
                                color = fgColor
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "低",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            listOf(0f, 0.22f, 0.45f, 0.72f, 1f).forEach { alpha ->
                Box(
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .size(10.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .drawBehind {
                            drawRect(if (alpha == 0f) surfaceContainerHigh else accentColorProvider().copy(alpha = alpha))
                        }
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = "高",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun InteractiveCategoryDonutChart(
    slices: List<DonutSlice>,
    selectedIdx: Int?,
    totalMinor: Long,
    totalCategoryCount: Int,
    currency: String,
    typeLabel: String,
    amountColorProvider: () -> Color,
    onSliceTap: (Int) -> Unit,
    onCenterClick: () -> Unit
) {
    val activeSlice = selectedIdx?.let { slices.getOrNull(it) }
    val gapDeg = if (slices.size > 1) 2.5f else 0f

    // 计算目标起始角与扫掠角（规范化总和为 360°）
    val targetAngles = remember(slices) {
        val rawSweeps = slices.map { (it.percentage * 360f).coerceAtLeast(2f) }
        val sum = rawSweeps.sum().coerceAtLeast(1f)
        val scale = 360f / sum
        var acc = -90f
        rawSweeps.map { raw ->
            val sweep = raw * scale
            val start = acc
            acc += sweep
            start to sweep
        }
    }

    var fromAngles by remember { mutableStateOf(List(targetAngles.size) { -90f to 0f }) }
    var lastTargetAngles by remember { mutableStateOf(List(targetAngles.size) { -90f to 0f }) }
    val angleProgress = remember { Animatable(0f) }

    LaunchedEffect(targetAngles) {
        val t = angleProgress.value
        val snapshot = List(targetAngles.size) { i ->
            val sPair = fromAngles.getOrElse(i) { 270f to 0f }
            val ePair = lastTargetAngles.getOrElse(i) { 270f to 0f }
            val curStart = sPair.first + (ePair.first - sPair.first) * t
            val curSweep = sPair.second + (ePair.second - sPair.second) * t
            curStart to curSweep
        }
        fromAngles = snapshot
        lastTargetAngles = targetAngles
        angleProgress.snapTo(0f)
        angleProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = LedgerMotion.MEDIUM,
                easing = LedgerMotion.Emphasized
            )
        )
    }

    // 选中扇区外扩采用 LedgerMotion.indicator 弹簧，最多 6 块扇区
    val selectionFactors = List(6) { slot ->
        animateFloatAsState(
            targetValue = if (selectedIdx == slot) 1f else 0f,
            animationSpec = LedgerMotion.indicator,
            label = "donutExpand_$slot"
        )
    }
    val anySelectedFactor by animateFloatAsState(
        targetValue = if (selectedIdx != null) 1f else 0f,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "donutDimFactor"
    )

    val currentOnSliceTap by rememberUpdatedState(onSliceTap)
    val currentOnCenterClick by rememberUpdatedState(onCenterClick)

    Box(
        modifier = Modifier.size(196.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(slices, targetAngles) {
                    detectTapGestures { offset ->
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = offset.x - cx
                        val dy = offset.y - cy
                        val dist = hypot(dx, dy)
                        val innerR = size.width * 0.27f
                        val outerR = size.width * 0.50f
                        if (dist < innerR) {
                            currentOnCenterClick()
                            return@detectTapGestures
                        }
                        if (dist <= outerR && slices.isNotEmpty()) {
                            var deg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat() + 90f
                            if (deg < 0f) deg += 360f
                            var acc = 0f
                            for (i in targetAngles.indices) {
                                val sweep = targetAngles[i].second
                                if (deg in acc..(acc + sweep)) {
                                    currentOnSliceTap(i)
                                    break
                                }
                                acc += sweep
                            }
                        }
                    }
                }
        ) {
            val baseStroke = 22.dp.toPx()
            val selectedStroke = 28.dp.toPx()
            val maxLift = 4.dp.toPx()
            val inset = selectedStroke / 2f + maxLift + 2.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val baseTopLeft = Offset(inset, inset)
            val t = angleProgress.value

            slices.forEachIndexed { idx, slice ->
                val fromPair = fromAngles.getOrElse(idx) { -90f to 0f }
                val toPair = targetAngles.getOrElse(idx) { -90f to 0f }
                val rawStart = fromPair.first + (toPair.first - fromPair.first) * t
                val rawSweep = (fromPair.second + (toPair.second - fromPair.second) * t).coerceAtLeast(0f)
                if (rawSweep <= 0.1f) return@forEachIndexed

                val drawSweep = (rawSweep - gapDeg).coerceAtLeast(0.8f)
                val drawStart = rawStart + gapDeg / 2f
                val selFactor = selectionFactors.getOrNull(idx)?.value ?: 0f

                val midRad = (drawStart + drawSweep / 2f) * PI / 180.0
                val lift = maxLift * selFactor
                val shift = Offset(
                    x = (cos(midRad) * lift).toFloat(),
                    y = (sin(midRad) * lift).toFloat()
                )
                val strokeW = baseStroke + (selectedStroke - baseStroke) * selFactor
                val alpha = (1f - anySelectedFactor * (1f - selFactor) * 0.65f).coerceIn(0.35f, 1f)

                drawArc(
                    color = slice.color.copy(alpha = slice.color.alpha * alpha),
                    startAngle = drawStart,
                    sweepAngle = drawSweep,
                    useCenter = false,
                    topLeft = baseTopLeft + shift,
                    size = arcSize,
                    style = Stroke(
                        width = strokeW,
                        cap = StrokeCap.Butt
                    )
                )
            }
        }

        AnimatedContent(
            targetState = activeSlice,
            transitionSpec = {
                fadeIn(LedgerMotion.fadeSpec()) togetherWith fadeOut(LedgerMotion.fadeSpec())
            },
            label = "donutCenter"
        ) { slice ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .padding(horizontal = 38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onCenterClick)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Text(
                    text = slice?.label ?: typeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                DeferredColorText(
                    text = MoneyFormatters.formatAmount(slice?.amountMinor ?: totalMinor, currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    colorProvider = amountColorProvider,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (slice != null) {
                    Text(
                        text = "${String.format(Locale.US, "%.1f", slice.percentage * 100f)}% · 明细 ›",
                        style = MaterialTheme.typography.labelMedium,
                        color = slice.color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "共 ${totalCategoryCount} 类",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
