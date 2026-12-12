package com.solstice.ledger.core.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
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

/** 首次显示直接用目标金额。 */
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

/** 时间前进时从右滑入，回退时从左滑入。 */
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
            val slide = slideInHorizontally(LedgerMotion.swapInSpec()) { w -> dir * w / 5 }
            (LedgerMotion.swapIn + slide) togetherWith LedgerMotion.swapOut using
                SizeTransform { _, _ -> LedgerMotion.sizeChange }
        },
        label = "directionalSlide"
    ) { value -> content(value) }
}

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

internal fun AnimatedContentTransitionScope<*>.swapContent(): ContentTransform =
    LedgerMotion.swapIn togetherWith LedgerMotion.swapOut using SizeTransform { _, _ -> LedgerMotion.sizeChange }

internal val SharedAxisSlide = 30.dp

internal fun slideAndFadeIn(distance: Int) =
    LedgerMotion.swapIn + slideInHorizontally(LedgerMotion.swapInSpec()) { distance }

internal fun sharedAxisX(forward: Boolean, slideDistance: Int): ContentTransform =
    slideAndFadeIn(if (forward) slideDistance else -slideDistance) togetherWith LedgerMotion.swapOut
