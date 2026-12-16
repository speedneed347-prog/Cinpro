package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class CineProSemanticColors(
    val tallyRed: Color = TallyCrimson,
    val amberAccent: Color = CinemaAmber,
    val opticalCyan: Color = OpticalCyan,
    val scopeGreen: Color = ScopeEmerald,
    val scopeYellow: Color = ScopeYellow,
    val scopeBlue: Color = ScopeBlue,
    val hudPanel: Color = Color(0xCC0D1119),
    val hudBorder: Color = Color(0xFF283144)
)

val LocalCineProColors = staticCompositionLocalOf { CineProSemanticColors() }

private val CineProDarkColorScheme = darkColorScheme(
    primary = CinemaAmber,
    onPrimary = Color(0xFF140D00),
    primaryContainer = CinemaAmberContainer,
    onPrimaryContainer = Color(0xFFFFD89C),
    secondary = OpticalCyan,
    onSecondary = Color(0xFF001F25),
    secondaryContainer = OpticalCyanContainer,
    onSecondaryContainer = Color(0xFFB5F4FF),
    tertiary = ScopeEmerald,
    onTertiary = Color(0xFF00210C),
    error = TallyCrimson,
    onError = Color.White,
    errorContainer = TallyCrimsonContainer,
    onErrorContainer = Color(0xFFFFDAD6),
    background = CinemaObsidian,
    onBackground = TungstenWhite,
    surface = CinemaCarbon,
    onSurface = TungstenWhite,
    surfaceVariant = CinemaSlate,
    onSurfaceVariant = MistGrey,
    surfaceContainerLow = CinemaCarbon,
    surfaceContainer = CinemaSlate,
    surfaceContainerHigh = CinemaSlateHigh,
    outline = CinemaBorder,
    outlineVariant = Color(0xFF1F2636)
)

private val CineProShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun CineProTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalCineProColors provides CineProSemanticColors()) {
        MaterialTheme(
            colorScheme = CineProDarkColorScheme,
            typography = CineProTypography,
            shapes = CineProShapes,
            content = content
        )
    }
}
