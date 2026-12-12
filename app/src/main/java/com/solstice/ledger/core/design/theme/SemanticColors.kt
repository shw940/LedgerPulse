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

/** 收入用绿色，支出和结余用正文色。红色留给超支和错误。 */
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

    /** 向主题色偏转最多 15°，保留收支颜色的含义。 */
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
