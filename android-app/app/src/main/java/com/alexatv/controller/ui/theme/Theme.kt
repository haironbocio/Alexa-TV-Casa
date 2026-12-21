package com.alexatv.controller.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val TvBackground = Color(0xFF0B1020)
val TvSurface = Color(0xFF131C31)
val TvSurfaceVariant = Color(0xFF1C2944)
val TvOutline = Color(0xFF33476B)
val AlexaCyan = Color(0xFF22D3EE)
val AlexaBlue = Color(0xFF38BDF8)
val StatusGreen = Color(0xFF22C55E)
val StatusAmber = Color(0xFFF59E0B)
val StatusRed = Color(0xFFEF4444)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)

private val AlexaTvDarkColorScheme = darkColorScheme(
    primary = AlexaCyan,
    onPrimary = Color(0xFF04202C),
    primaryContainer = Color(0xFF0E3A4D),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = AlexaBlue,
    onSecondary = Color(0xFF072336),
    secondaryContainer = Color(0xFF16324F),
    onSecondaryContainer = Color(0xFFE0F2FE),
    background = TvBackground,
    onBackground = TextPrimary,
    surface = TvSurface,
    onSurface = TextPrimary,
    surfaceVariant = TvSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    outline = TvOutline,
    error = StatusRed,
    onError = Color.White
)

private val AlexaTvTypography = Typography(
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium
    )
)

@Composable
fun AlexaTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AlexaTvDarkColorScheme,
        typography = AlexaTvTypography,
        content = content
    )
}
