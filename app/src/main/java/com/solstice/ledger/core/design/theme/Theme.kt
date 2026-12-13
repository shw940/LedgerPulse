package com.solstice.ledger.core.design.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.solstice.ledger.core.model.AppThemePalette

// 1. 清透金融蓝（默认）：微冷灰画布 + 纯白通透卡片 + Google 信托蓝主色 + 翠绿收入语义色
internal val FinanceBlue = Color(0xFF1A56DB)

private val FinanceBlueLightColors = lightColorScheme(
    primary = FinanceBlue,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBE7FF),
    onPrimaryContainer = Color(0xFF001A5C),

    secondary = Color(0xFF4B5C7B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0E9F8),
    onSecondaryContainer = Color(0xFF14223B),

    tertiary = Color(0xFF0D8A5E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD2F5E5),
    onTertiaryContainer = Color(0xFF002114),

    error = Color(0xFFD93025),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDE8E6),
    onErrorContainer = Color(0xFF5F110B),

    background = Color(0xFFF3F6FA),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFF3F6FA),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE4EBF5),
    onSurfaceVariant = Color(0xFF526077),
    outline = Color(0xFF7B89A1),
    outlineVariant = Color(0xFFDDE4EF),

    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFD),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFECF1F8),
    surfaceContainerHighest = Color(0xFFE1E8F2)
)

private val FinanceBlueDarkColors = darkColorScheme(
    primary = Color(0xFF82A8FF),
    onPrimary = Color(0xFF002B75),
    primaryContainer = Color(0xFF003FA3),
    onPrimaryContainer = Color(0xFFDBE7FF),

    secondary = Color(0xFFB5C5E4),
    onSecondary = Color(0xFF1F2F49),
    secondaryContainer = Color(0xFF344562),
    onSecondaryContainer = Color(0xFFE0E9F8),

    tertiary = Color(0xFF4CD9A0),
    onTertiary = Color(0xFF003824),
    tertiaryContainer = Color(0xFF005236),
    onTertiaryContainer = Color(0xFFD2F5E5),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF0F141C),
    onBackground = Color(0xFFE5EAF2),
    surface = Color(0xFF0F141C),
    onSurface = Color(0xFFE5EAF2),
    surfaceVariant = Color(0xFF283244),
    onSurfaceVariant = Color(0xFFA7B4C9),
    outline = Color(0xFF7D8BA3),
    outlineVariant = Color(0xFF2A3446),

    surfaceContainerLowest = Color(0xFF0B0F16),
    surfaceContainerLow = Color(0xFF141B25),
    surfaceContainer = Color(0xFF18202C),
    surfaceContainerHigh = Color(0xFF222C3C),
    surfaceContainerHighest = Color(0xFF2C384B)
)

// 2. 清记松石青：微青白画布 + 纯白通透卡片 + 深松青主色 + 暖琥珀收入色
private val PineTealLightColors = lightColorScheme(
    primary = Color(0xFF006B5D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC8F5EA),
    onPrimaryContainer = Color(0xFF00201B),

    secondary = Color(0xFF44635C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCEEE9),
    onSecondaryContainer = Color(0xFF09201B),

    tertiary = Color(0xFF9A5B00),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE8C2),
    onTertiaryContainer = Color(0xFF2B1700),

    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),

    background = Color(0xFFF2F7F5),
    onBackground = Color(0xFF131D1B),
    surface = Color(0xFFF2F7F5),
    onSurface = Color(0xFF131D1B),
    surfaceVariant = Color(0xFFDFECE7),
    onSurfaceVariant = Color(0xFF465954),
    outline = Color(0xFF6F827D),
    outlineVariant = Color(0xFFD6E3DE),

    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7FBF9),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE7F0EC),
    surfaceContainerHighest = Color(0xFFDAE6E1)
)

private val PineTealDarkColors = darkColorScheme(
    primary = Color(0xFF6EDAC5),
    onPrimary = Color(0xFF00372F),
    primaryContainer = Color(0xFF005045),
    onPrimaryContainer = Color(0xFF8BF6E0),

    secondary = Color(0xFFAECDC4),
    onSecondary = Color(0xFF193530),
    secondaryContainer = Color(0xFF2E4B45),
    onSecondaryContainer = Color(0xFFC9E9E0),

    tertiary = Color(0xFFF5BD4F),
    onTertiary = Color(0xFF422C00),
    tertiaryContainer = Color(0xFF5F4100),
    onTertiaryContainer = Color(0xFFFFDF9E),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF0E1413),
    onBackground = Color(0xFFDDE5E2),
    surface = Color(0xFF0E1413),
    onSurface = Color(0xFFDDE5E2),
    surfaceVariant = Color(0xFF2B3936),
    onSurfaceVariant = Color(0xFFA9BBB6),
    outline = Color(0xFF7B8E89),
    outlineVariant = Color(0xFF2A3835),

    surfaceContainerLowest = Color(0xFF090E0D),
    surfaceContainerLow = Color(0xFF131B19),
    surfaceContainer = Color(0xFF17201E),
    surfaceContainerHigh = Color(0xFF212D2A),
    surfaceContainerHighest = Color(0xFF2B3935)
)

// 3. 暖纸鼠尾草：柔暖米白纸感画布 + 奶白卡片 + 森林鼠尾草绿 + 陶土暖棕
private val WarmSageLightColors = lightColorScheme(
    primary = Color(0xFF355E44),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD5ECDC),
    onPrimaryContainer = Color(0xFF0E2416),

    secondary = Color(0xFF566258),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3EAE3),
    onSecondaryContainer = Color(0xFF18221A),

    tertiary = Color(0xFFA85629),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCE2D4),
    onTertiaryContainer = Color(0xFF351303),

    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),

    background = Color(0xFFF5F2EC),
    onBackground = Color(0xFF1C1C18),
    surface = Color(0xFFF5F2EC),
    onSurface = Color(0xFF1C1C18),
    surfaceVariant = Color(0xFFE7E2D8),
    onSurfaceVariant = Color(0xFF56544B),
    outline = Color(0xFF817E74),
    outlineVariant = Color(0xFFE0DBD0),

    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = Color(0xFFFAF8F3),
    surfaceContainer = Color(0xFFFFFDF9),
    surfaceContainerHigh = Color(0xFFECE8DF),
    surfaceContainerHighest = Color(0xFFE2DDD2)
)

private val WarmSageDarkColors = darkColorScheme(
    primary = Color(0xFF93D4A8),
    onPrimary = Color(0xFF0D3820),
    primaryContainer = Color(0xFF1E4F32),
    onPrimaryContainer = Color(0xFFD5ECDC),

    secondary = Color(0xFFBAC8BC),
    onSecondary = Color(0xFF253228),
    secondaryContainer = Color(0xFF3B493E),
    onSecondaryContainer = Color(0xFFE3EAE3),

    tertiary = Color(0xFFF0A678),
    onTertiary = Color(0xFF4A2008),
    tertiaryContainer = Color(0xFF6A3415),
    onTertiaryContainer = Color(0xFFFCE2D4),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF141411),
    onBackground = Color(0xFFE6E3DB),
    surface = Color(0xFF141411),
    onSurface = Color(0xFFE6E3DB),
    surfaceVariant = Color(0xFF32312B),
    onSurfaceVariant = Color(0xFFB5B2A8),
    outline = Color(0xFF87847A),
    outlineVariant = Color(0xFF32312B),

    surfaceContainerLowest = Color(0xFF0E0E0C),
    surfaceContainerLow = Color(0xFF191916),
    surfaceContainer = Color(0xFF1E1E1A),
    surfaceContainerHigh = Color(0xFF292923),
    surfaceContainerHighest = Color(0xFF34342D)
)

/** 供设置页主题色块预览使用（主色、辅色、画布色） */
data class PalettePreviewSwatch(
    val primary: Color,
    val tertiary: Color,
    val surface: Color
)

@Composable
fun previewSwatchFor(palette: AppThemePalette, darkTheme: Boolean = isSystemInDarkTheme()): PalettePreviewSwatch {
    val scheme = resolveColorScheme(palette = palette, darkTheme = darkTheme)
    return PalettePreviewSwatch(
        primary = scheme.primary,
        tertiary = scheme.tertiary,
        surface = scheme.surface
    )
}

@Composable
private fun resolveColorScheme(palette: AppThemePalette, darkTheme: Boolean): ColorScheme {
    return when (palette) {
        AppThemePalette.FINANCE_BLUE -> if (darkTheme) FinanceBlueDarkColors else FinanceBlueLightColors
        AppThemePalette.PINE_TEAL -> if (darkTheme) PineTealDarkColors else PineTealLightColors
        AppThemePalette.WARM_SAGE -> if (darkTheme) WarmSageDarkColors else WarmSageLightColors
        AppThemePalette.DYNAMIC -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (darkTheme) FinanceBlueDarkColors else FinanceBlueLightColors
            }
        }
    }
}

@Composable
fun LedgerExpressiveTheme(
    palette: AppThemePalette = AppThemePalette.FINANCE_BLUE,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = resolveColorScheme(palette = palette, darkTheme = darkTheme)

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ExpressiveTypography,
        shapes = ExpressiveShapes,
        content = content
    )
}
