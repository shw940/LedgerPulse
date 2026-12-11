package com.solstice.ledger.ui.components

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.ui.theme.LedgerMotion
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 全局共享的「当前查看月份」：明细页与统计页（月视图）共用，切到 11 月后进入统计仍是 11 月。
 * 仅内存态，冷启动回到本月。
 */
object LedgerPeriodState {
    val selectedMonth = mutableStateOf(YearMonth.now())
}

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
        text = prefix + format(anim.value.roundToLong()),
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
