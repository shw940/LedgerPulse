package com.solstice.ledger.core.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.model.MoneyFormatters
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 金额滚动数字：数值变化时 400ms 从旧值平滑滚到新值（切月、记账后总额变化时提供因果反馈）。
 * 首次出现不滚动，避免进页面就「数钱」的装饰感。
 */
@Composable
fun AnimatedMoneyText(
    amountMinor: Long,
    currency: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    prefix: String = "",
    format: (Long) -> String = { MoneyFormatters.formatAmount(it, currency) }
) {
    val anim = remember { Animatable(amountMinor.toFloat()) }
    LaunchedEffect(amountMinor) {
        if (abs(anim.value - amountMinor.toFloat()) < 0.5f) {
            anim.snapTo(amountMinor.toFloat())
        } else {
            anim.animateTo(amountMinor.toFloat(), tween(LedgerMotion.MONEY_ROLL, easing = LedgerMotion.Emphasized))
        }
    }
    Text(
        text = prefix + format(if (anim.isRunning) anim.value.roundToLong() else amountMinor),
        style = style,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/**
 * 月份/周期标题切换：向后翻从右滑入、向前翻从左滑入，表达时间方向。
 */
@Composable
fun <T : Comparable<T>> DirectionalSlideContent(
    target: T,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit
) {
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        transitionSpec = {
            val forward = targetState > initialState
            val dir = if (forward) 1 else -1
            (slideInHorizontally(LedgerMotion.enterSpec()) { w -> dir * w / 5 } +
                fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM))) togetherWith
                (slideOutHorizontally(LedgerMotion.exitSpec()) { w -> -dir * w / 5 } +
                    fadeOut(LedgerMotion.fadeSpec())) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
        },
        label = "directionalSlide"
    ) { value -> content(value) }
}

/**
 * 轻按压缩放反馈（默认 0.96x，无回弹），用于卡片、宫格、可点击行。
 * 用法：`val src = remember { MutableInteractionSource() }`，
 * `Modifier.pressScaleEffect(src).clickable(interactionSource = src, indication = ripple()) { ... }`
 */
@Composable
fun Modifier.pressScaleEffect(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = LedgerMotion.press,
        label = "pressScale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 共享轴 X：前进时新页从右侧滑入、旧页向左淡出；后退反之。首次引导步骤切换使用。 */
internal fun sharedAxisX(forward: Boolean, slideDistance: Int): ContentTransform {
    val direction = if (forward) 1 else -1
    return (
        slideInHorizontally(LedgerMotion.enterSpec()) { slideDistance * direction } +
            fadeIn(LedgerMotion.enterSpec())
        ) togetherWith (
        slideOutHorizontally(LedgerMotion.enterSpec()) { -slideDistance * direction } +
            fadeOut(LedgerMotion.exitSpec())
        )
}

internal val SharedAxisSlide = 30.dp
