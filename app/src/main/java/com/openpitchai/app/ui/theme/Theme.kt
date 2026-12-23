package com.openpitchai.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val DayScheme = lightColorScheme(
    primary = DayAccent,
    onPrimary = Color.White,
    primaryContainer = DayAccentSoft,
    onPrimaryContainer = DayAccentInk,
    secondary = DayInk,
    onSecondary = Color.White,
    secondaryContainer = DaySurfaceLow,
    onSecondaryContainer = DayInk,
    background = DayBackground,
    onBackground = DayInk,
    surface = DaySurface,
    onSurface = DayInk,
    surfaceVariant = DaySurfaceLow,
    onSurfaceVariant = DayInkMuted,
    surfaceContainerLowest = DaySurface,
    surfaceContainerLow = DayBackground,
    surfaceContainer = DaySurfaceLow,
    surfaceContainerHigh = DaySurfaceHigh,
    surfaceContainerHighest = DaySurfaceHigh,
    surfaceTint = Color.Transparent,
    outline = DayHairlineStrong,
    outlineVariant = DayHairline,
    error = DayDanger,
    onError = Color.White,
    errorContainer = DayDangerSoft,
    onErrorContainer = Color(0xFF7F1D1D),
    inverseSurface = DayInk,
    inverseOnSurface = Color.White,
    inversePrimary = NightAccent,
    scrim = Color(0xFF0F172A)
)

private val NightScheme = darkColorScheme(
    primary = NightAccent,
    onPrimary = Color(0xFF032536),
    primaryContainer = NightAccentSoft,
    onPrimaryContainer = NightAccentInk,
    secondary = NightInk,
    onSecondary = NightBackground,
    secondaryContainer = NightSurfaceHigh,
    onSecondaryContainer = NightInk,
    background = NightBackground,
    onBackground = NightInk,
    surface = NightSurface,
    onSurface = NightInk,
    surfaceVariant = NightSurfaceHigh,
    onSurfaceVariant = NightInkMuted,
    surfaceContainerLowest = NightBackground,
    surfaceContainerLow = NightSurfaceLow,
    surfaceContainer = NightSurface,
    surfaceContainerHigh = NightSurfaceHigh,
    surfaceContainerHighest = NightSurfaceHigh,
    surfaceTint = Color.Transparent,
    outline = NightHairlineStrong,
    outlineVariant = NightHairline,
    error = NightDanger,
    onError = Color(0xFF3B0A0A),
    errorContainer = NightDangerSoft,
    onErrorContainer = Color(0xFFFECACA),
    inverseSurface = NightInk,
    inverseOnSurface = NightBackground,
    inversePrimary = DayAccent,
    scrim = Color.Black
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** Extra roles Material 3 has no slot for. */
@Immutable
data class StudioColors(
    val night: Boolean,
    val hairline: Color,
    val danger: Color,
    val dangerSoft: Color,
    val chip: Color,
    val chipSelected: Color,
    val onChipSelected: Color,
    val pill: Color,
    val pillShadow: Color
)

private val DayStudio = StudioColors(
    night = false, hairline = DayHairline, danger = DayDanger, dangerSoft = DayDangerSoft,
    chip = DaySurfaceLow, chipSelected = DayInk, onChipSelected = Color.White,
    pill = DaySurface, pillShadow = Color(0x330F172A)
)
private val NightStudio = StudioColors(
    night = true, hairline = NightHairline, danger = NightDanger, dangerSoft = NightDangerSoft,
    chip = NightSurfaceHigh, chipSelected = NightInk, onChipSelected = NightBackground,
    pill = NightSurfaceHigh, pillShadow = Color(0x99000000)
)

val LocalStudio = staticCompositionLocalOf { DayStudio }

/** Flat Daylight Studio / Night Studio colours; no dynamic colour so the board looks the same on every device. */
@Composable
fun OpenPitchAITheme(darkTheme: Boolean = false, content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    CompositionLocalProvider(LocalStudio provides if (darkTheme) NightStudio else DayStudio) {
        MaterialTheme(
            colorScheme = if (darkTheme) NightScheme else DayScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content
        )
    }
}
