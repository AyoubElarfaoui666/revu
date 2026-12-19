package org.rivu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

object RivuTokens {
    val Red = Color(0xFFFF0033) // ux:ignore — YouTube-style progress red
    val ActionRed = Color(0xFFC80000) // ux:ignore — canonical token definition
    val DarkRed = Color(0xFFFF0033) // ux:ignore — canonical token definition
    val White = Color.White
    val Ink = Color(0xFF0F0F0F) // ux:ignore — canonical token definition
    val Muted = Color(0xFF606060) // ux:ignore — canonical token definition
    val Night = Color(0xFF0F0F0F) // ux:ignore — canonical token definition
    val NightSurface = Color(0xFF212121) // ux:ignore — canonical token definition
    val NightChip = Color(0xFF272727) // ux:ignore — canonical token definition
    val NightText = Color(0xFFF1F1F1) // ux:ignore — canonical token definition
    val NightMuted = Color(0xFFAAAAAA) // ux:ignore — canonical token definition
    val Chip = Color(0xFFF2F2F2) // ux:ignore — canonical token definition
    val NightDivider = Color(0xFF3F3F3F) // ux:ignore — canonical token definition
    val Divider = Color(0xFFE5E5E5) // ux:ignore — canonical token definition
    val Scrim = Color(0xB3000000) // ux:ignore — canonical token definition
    val SpaceSmall = 8.dp
    val SpaceMedium = 16.dp
    val SpaceLarge = 24.dp
    val Touch = 48.dp
    val Icon = 24.dp
    val Avatar = 36.dp
    val Corner = 12.dp
}
private val DarkColors = darkColorScheme(
    primary = RivuTokens.NightText, onPrimary = RivuTokens.Ink,
    background = RivuTokens.Night, onBackground = RivuTokens.NightText,
    surface = RivuTokens.Night, onSurface = RivuTokens.NightText,
    surfaceVariant = RivuTokens.NightChip, onSurfaceVariant = RivuTokens.NightMuted,
    outlineVariant = RivuTokens.NightDivider, secondaryContainer = RivuTokens.NightChip,
    secondary = RivuTokens.NightMuted, onSecondaryContainer = RivuTokens.NightText, surfaceTint = Color.Transparent,
    surfaceContainerLowest = RivuTokens.Night, surfaceContainerLow = RivuTokens.NightSurface,
    surfaceContainer = RivuTokens.NightSurface, surfaceContainerHigh = RivuTokens.NightSurface,
    surfaceContainerHighest = RivuTokens.NightDivider, outline = RivuTokens.NightMuted,
)

private val LightColors = lightColorScheme(
    primary = RivuTokens.ActionRed, onPrimary = RivuTokens.White,
    background = RivuTokens.White, onBackground = RivuTokens.Ink,
    surface = RivuTokens.White, onSurface = RivuTokens.Ink,
    surfaceVariant = RivuTokens.Chip, onSurfaceVariant = RivuTokens.Muted,
    outlineVariant = RivuTokens.Divider, secondaryContainer = RivuTokens.Chip,
    secondary = RivuTokens.Muted, onSecondaryContainer = RivuTokens.Ink, surfaceTint = Color.Transparent,
    surfaceContainerLowest = RivuTokens.White, surfaceContainerLow = RivuTokens.Chip,
    surfaceContainer = RivuTokens.Chip, surfaceContainerHigh = RivuTokens.Chip,
    surfaceContainerHighest = RivuTokens.Divider, outline = RivuTokens.Muted,
)

private val RivuTypography = Typography().let { t ->
    t.copy(bodyLarge = t.bodyLarge.copy(fontFamily = FontFamily.SansSerif), bodyMedium = t.bodyMedium.copy(fontFamily = FontFamily.SansSerif))
}

@Composable fun RivuTheme(theme: String, content: @Composable () -> Unit) {
    val dark = theme == "dark" || theme == "system" && isSystemInDarkTheme()
    val colors = if (dark) DarkColors else LightColors
    MaterialTheme(colorScheme = colors, typography = RivuTypography) {
        // Some screens are drawn over the Scaffold instead of inside a Surface.
        CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
    }
}
/** Original ribbon R mark. The path is shared with the SVG and launcher assets. */
@Composable fun RivuMark(modifier: Modifier = Modifier) {
    val ribbon = remember { Path().apply {
        moveTo(7f, 27f); lineTo(7f, 6f); lineTo(17f, 6f)
        cubicTo(28f, 6f, 29f, 19f, 20f, 21f)
        lineTo(27f, 27f); lineTo(19f, 27f); lineTo(12f, 20f); lineTo(12f, 27f); close()
        moveTo(12f, 11f); lineTo(12f, 17f); lineTo(17f, 17f)
        cubicTo(23f, 17f, 23f, 11f, 17f, 11f); close()
        fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
    } }
    Canvas(modifier.clip(RoundedCornerShape(9.dp)).background(RivuTokens.Red).padding(RivuTokens.SpaceSmall / 2)) {
        scale(size.width / 32f, size.height / 32f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(ribbon, RivuTokens.White)
        }
    }
}
