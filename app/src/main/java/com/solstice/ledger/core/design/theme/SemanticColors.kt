package com.solstice.ledger.core.design.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.min

/**
 * 全局收支语义色（与主题解耦，任何主题/动态色下含义一致）：
 * - 收入：经主色调和的翠绿（不再使用 tertiary，避免动态紫色主题下收入变玫红）
 * - 支出与结余：onSurface 中性色，负结余只靠「−」号表达
 * - 红色（error）仅用于「超出预算 / 失败」等真正需要警示的场景
 */
object LedgerSemanticColors {

    @Composable
    @ReadOnlyComposable
    fun isDarkSurface(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    @Composable
    @ReadOnlyComposable
    fun income(): Color {
        val base = if (isDarkSurface()) Color(0xFF5BD6A2) else Color(0xFF0B8457)
        return harmonize(base, MaterialTheme.colorScheme.primary)
    }

    @Composable
    @ReadOnlyComposable
    fun incomeContainer(): Color {
        val base = if (isDarkSurface()) Color(0xFF123526) else Color(0xFFDDF5E9)
        return harmonize(base, MaterialTheme.colorScheme.primary)
    }

    @Composable
    @ReadOnlyComposable
    fun expense(): Color = MaterialTheme.colorScheme.onSurface

    @Composable
    @ReadOnlyComposable
    fun balance(@Suppress("UNUSED_PARAMETER") balanceMinor: Long): Color = MaterialTheme.colorScheme.onSurface

    @Composable
    @ReadOnlyComposable
    fun warning(): Color = MaterialTheme.colorScheme.error

    /**
     * 轻量版 Material Color Harmonization：把语义色色相向主题主色最多旋转 15°，
     * 使分类色 / 收入绿在蓝、青、绿、紫等任意主题下都不突兀，同时保持色彩辨识度。
     */
    fun harmonize(design: Color, source: Color, maxRotationDeg: Float = 15f): Color {
        val dHsl = FloatArray(3)
        val sHsl = FloatArray(3)
        ColorUtils.colorToHSL(design.toArgb(), dHsl)
        ColorUtils.colorToHSL(source.toArgb(), sHsl)
        if (sHsl[1] < 0.08f) return design // 主色接近灰色时不调和
        val diff = ((sHsl[0] - dHsl[0] + 540f) % 360f) - 180f
        val rotation = min(abs(diff) * 0.5f, maxRotationDeg) * if (diff >= 0f) 1f else -1f
        dHsl[0] = (dHsl[0] + rotation + 360f) % 360f
        return Color(ColorUtils.HSLToColor(dHsl)).copy(alpha = design.alpha)
    }
}
