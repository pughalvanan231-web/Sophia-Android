package com.sophia.assistant.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val SophiaDarkColorScheme = darkColorScheme(
    primary = Color(0xFF4CC9F0),
    onPrimary = Color(0xFF04131B),
    secondary = Color(0xFF8B5CF6),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFF090D16),
    onBackground = Color(0xFFE6EDF7),
    surface = Color(0xFF121826),
    onSurface = Color(0xFFE6EDF7),
    surfaceVariant = Color(0xFF1B2336),
    onSurfaceVariant = Color(0xFF9FB0C8),
    error = Color(0xFFEF4444)
)

private val SophiaTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold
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
fun SophiaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SophiaDarkColorScheme,
        typography = SophiaTypography,
        content = content
    )
}
