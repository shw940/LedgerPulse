package com.solstice.ledger.core.design.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * 清记统一动效规范（对齐 MD3 Motion：Emphasized / Standard 缓动 + 短中长时长）。
 * 原则：天天点的操作即时响应，动效只用于解释「从哪来、到哪去、发生了什么」；不做装饰性漂浮/晃动。
 */
object LedgerMotion {
    /** MD3 Emphasized：进入、展开、页面级转场 */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    /** MD3 Standard：组件内状态切换（颜色、选中态、数值） */
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    const val SHORT = 150
    const val MEDIUM = 300
    const val LONG = 450
    /** 金额数字滚动（AnimatedMoneyText） */
    const val MONEY_ROLL = 420

    fun <T> fadeSpec(duration: Int = SHORT): FiniteAnimationSpec<T> = tween(duration, easing = Standard)
    fun <T> enterSpec(duration: Int = MEDIUM): FiniteAnimationSpec<T> = tween(duration, easing = EmphasizedDecelerate)
    fun <T> exitSpec(duration: Int = SHORT): FiniteAnimationSpec<T> = tween(duration, easing = EmphasizedAccelerate)

    /** 行高亮：等待 SHORT 后在 LONG 内淡出（撤销、合并、字段保存后的定位提示） */
    fun <T> highlightFadeSpec(): FiniteAnimationSpec<T> =
        tween(LONG, delayMillis = SHORT, easing = Standard)

    /** 列表项增删 / 位置变化（LazyColumn animateItem 使用） */
    val itemPlacement: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )
    val sizeChange: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    /** 按压缩放：轻微、无回弹 */
    val press: FiniteAnimationSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessHigh
    )

    /** 选中态指示器滑动（分段、Tab、磁吸） */
    val indicator: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessMediumLow
    )

    /** 记一笔二级分类浮卡形变：展开 / 收起 */
    val morphOpen: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.76f,
        stiffness = 420f
    )
    val morphClose: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.92f,
        stiffness = 560f
    )

    /** 列表错峰入场：单项弹簧 + 每项间隔 */
    val staggerItem: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.72f,
        stiffness = Spring.StiffnessMedium
    )
    const val STAGGER_STEP_MS = 16
}
