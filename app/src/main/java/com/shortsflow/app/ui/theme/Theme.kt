package com.shortsflow.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val ShortsCrimson = Color(0xFFFF2D55)
val ShortsCrimsonContainer = Color(0xFF4A0E1E)
val ShortsSurfaceDark = Color(0xFF0B0B0E)
val ShortsSurfaceElevated = Color(0xFF16161C)
val ShortsSurfaceCard = Color(0xFF1E1E26)
val ShortsTextPrimary = Color(0xFFF5F5F7)
val ShortsTextSecondary = Color(0xFFA0A0AE)
val ShortsOutline = Color(0xFF2D2D3A)

private val ShortsDarkColorScheme = darkColorScheme(
    primary = ShortsCrimson,
    onPrimary = Color.White,
    primaryContainer = ShortsCrimsonContainer,
    onPrimaryContainer = Color(0xFFFFD9E0),
    secondary = Color(0xFF64D2FF),
    onSecondary = Color(0xFF00202C),
    background = ShortsSurfaceDark,
    onBackground = ShortsTextPrimary,
    surface = ShortsSurfaceDark,
    onSurface = ShortsTextPrimary,
    surfaceVariant = ShortsSurfaceElevated,
    onSurfaceVariant = ShortsTextSecondary,
    surfaceContainer = ShortsSurfaceElevated,
    surfaceContainerHigh = ShortsSurfaceCard,
    outline = ShortsOutline
)

private val ShortsTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun ShortsFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ShortsDarkColorScheme,
        typography = ShortsTypography,
        content = content
    )
}
