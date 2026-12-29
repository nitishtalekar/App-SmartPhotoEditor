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
 * The one accent, a darkroom safelight amber, is reserved for "this has been changed" and
 * the primary action.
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
    primary = Color(0xFFE8A33D),
    onPrimary = Color(0xFF1F1400),
    primaryContainer = Color(0xFF3A3A3A),
    onPrimaryContainer = Color(0xFFF2F2F2),
    secondary = Color(0xFFD0D0D0),
    onSecondary = Color(0xFF1C1C1C),
    secondaryContainer = Color(0xFF333333),
    onSecondaryContainer = Color(0xFFF2F2F2),
    background = Color(0xFF101010),
    onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF161616),
    onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF262626),
    onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceTint = Color(0xFF161616),
    surfaceContainerLowest = Color(0xFF0C0C0C),
    surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF1E1E1E),
    surfaceContainerHigh = Color(0xFF262626),
    surfaceContainerHighest = Color(0xFF303030),
    outline = Color(0xFF6E6E6E),
    outlineVariant = Color(0xFF303030),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF2B0000),
)

private val Light = lightColorScheme(
    primary = Color(0xFF885200),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDADADA),
    onPrimaryContainer = Color(0xFF141414),
    secondary = Color(0xFF3D3D3D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDFDFDF),
    onSecondaryContainer = Color(0xFF141414),
    background = Color(0xFFF4F4F4),
    onBackground = Color(0xFF191919),
    surface = Color(0xFFFCFCFC),
    onSurface = Color(0xFF191919),
    surfaceVariant = Color(0xFFE7E7E7),
    onSurfaceVariant = Color(0xFF555555),
    surfaceTint = Color(0xFFFCFCFC),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7F7),
    surfaceContainer = Color(0xFFF0F0F0),
    surfaceContainerHigh = Color(0xFFEAEAEA),
    surfaceContainerHighest = Color(0xFFE3E3E3),
    outline = Color(0xFF777777),
    outlineVariant = Color(0xFFD4D4D4),
    error = Color(0xFFB3261E),
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, fontFeatureSettings = "tnum")

private val Type = Typography(
    headlineMedium = style(28, 34, FontWeight.Light),
    titleLarge = style(20, 26, FontWeight.Medium),
    titleMedium = style(16, 22, FontWeight.Medium),
    bodyLarge = style(16, 24),
    bodyMedium = style(14, 20),
    bodySmall = style(12, 16),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 14, FontWeight.Medium),
)

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

@Composable
fun PhotoEditorTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalCanvasColor provides if (dark) Color(0xFF0A0A0A) else Color(0xFFE4E4E4)) {
        MaterialTheme(if (dark) Dark else Light, Corners, Type, content)
    }
}
