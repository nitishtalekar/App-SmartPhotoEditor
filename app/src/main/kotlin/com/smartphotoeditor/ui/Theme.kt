package com.smartphotoeditor.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Surfaces are strictly neutral (R = G = B) so the chrome never biases colour judgement.
 * The one accent, a leaf green, is reserved for selection, "this has been changed" and the
 * primary action.
 */

/** The area directly around the photograph. */
val LocalCanvasColor = staticCompositionLocalOf { Color(0xFF0A0A0A) }

object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 16.dp
    val l = 24.dp
    val xl = 40.dp
}

private val Dark = darkColorScheme(
    primary = Color(0xFF69DB7C),
    onPrimary = Color(0xFF062B10),
    primaryContainer = Color(0xFF1F4228),
    onPrimaryContainer = Color(0xFFCDF3D4),
    secondary = Color(0xFFD0D0D0),
    onSecondary = Color(0xFF1C1C1C),
    secondaryContainer = Color(0xFF1F4228),
    onSecondaryContainer = Color(0xFFCDF3D4),
    background = Color(0xFF0E0E0E),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF171717),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF262626),
    onSurfaceVariant = Color(0xFFA3A3A3),
    surfaceTint = Color(0xFF171717),
    surfaceContainerLowest = Color(0xFF0C0C0C),
    surfaceContainerLow = Color(0xFF1B1B1B),
    surfaceContainer = Color(0xFF202020),
    surfaceContainerHigh = Color(0xFF272727),
    surfaceContainerHighest = Color(0xFF313131),
    outline = Color(0xFF6E6E6E),
    outlineVariant = Color(0xFF2E2E2E),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF2B0000),
)

private val Light = lightColorScheme(
    primary = Color(0xFF1D7A34),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F0DB),
    onPrimaryContainer = Color(0xFF0C3D18),
    secondary = Color(0xFF3D3D3D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6F0DB),
    onSecondaryContainer = Color(0xFF0C3D18),
    background = Color(0xFFF3F3F3),
    onBackground = Color(0xFF171717),
    surface = Color.White,
    onSurface = Color(0xFF171717),
    surfaceVariant = Color(0xFFE9E9E9),
    onSurfaceVariant = Color(0xFF5C5C5C),
    surfaceTint = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFAFAFA),
    surfaceContainer = Color(0xFFF4F4F4),
    surfaceContainerHigh = Color(0xFFEEEEEE),
    surfaceContainerHighest = Color(0xFFE6E6E6),
    outline = Color(0xFF7A7A7A),
    outlineVariant = Color(0xFFE2E2E2),
    error = Color(0xFFB3261E),
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, fontFeatureSettings = "tnum")

private val Type = Typography(
    headlineMedium = style(32, 38, FontWeight.SemiBold).copy(letterSpacing = (-0.5).sp),
    titleLarge = style(22, 28, FontWeight.SemiBold),
    titleMedium = style(16, 22, FontWeight.SemiBold),
    bodyLarge = style(16, 24),
    bodyMedium = style(14, 20),
    bodySmall = style(12, 16),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 14, FontWeight.Medium),
)

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PhotoEditorTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalCanvasColor provides if (dark) Color(0xFF0A0A0A) else Color(0xFFE9E9E9)) {
        MaterialTheme(if (dark) Dark else Light, Corners, Type, content)
    }
}
