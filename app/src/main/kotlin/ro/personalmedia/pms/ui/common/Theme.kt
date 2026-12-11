package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Palette "Night Ember": near-black blue-grey surfaces with one warm accent. See design/README.md. */
object Pms {
    val Bg = Color(0xFF0B0D12)
    val Surface = Color(0xFF131720)
    val SurfaceHigh = Color(0xFF1C212C)
    val SurfaceTop = Color(0xFF262C3A)
    val Outline = Color(0xFF2E3546)
    val TextHi = Color(0xFFEEF0F4)
    val TextMid = Color(0xFFA3ABBD)
    val TextLow = Color(0xFF848CA3)
    val Accent = Color(0xFFFF8A4C)
    val AccentHi = Color(0xFFFFB347)
    val AccentLow = Color(0xFFFF5F52)
    val OnAccent = Color(0xFF1B0D06)
    val Ok = Color(0xFF4CD8A0)
    val Error = Color(0xFFFF6B6B)
    val AccentBrush = Brush.linearGradient(listOf(AccentHi, AccentLow))
    val ScrimBrush = Brush.verticalGradient(listOf(Color.Transparent, Color(0xE60B0D12)))
}

val PmsFont: FontFamily = FontFamily.SansSerif

private fun scale(base: Float, tv: Boolean) = if (tv) base * 1.25f else base

fun pmsTypography(tv: Boolean) = Typography(
    displayLarge = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.Bold, fontSize = scale(34f, tv).sp, lineHeight = scale(40f, tv).sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.SemiBold, fontSize = scale(24f, tv).sp, lineHeight = scale(30f, tv).sp),
    titleLarge = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.SemiBold, fontSize = scale(20f, tv).sp, lineHeight = scale(26f, tv).sp),
    titleMedium = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.Medium, fontSize = scale(16f, tv).sp, lineHeight = scale(22f, tv).sp),
    bodyLarge = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.Normal, fontSize = scale(16f, tv).sp, lineHeight = scale(24f, tv).sp),
    bodyMedium = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.Normal, fontSize = scale(14f, tv).sp, lineHeight = scale(20f, tv).sp),
    labelLarge = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.Medium, fontSize = scale(14f, tv).sp, lineHeight = scale(18f, tv).sp, letterSpacing = 0.2.sp),
    labelMedium = TextStyle(fontFamily = PmsFont, fontWeight = FontWeight.Medium, fontSize = scale(12f, tv).sp, lineHeight = scale(16f, tv).sp, letterSpacing = 0.3.sp),
)

fun pmsColors(): ColorScheme = darkColorScheme(
    primary = Pms.Accent, onPrimary = Pms.OnAccent,
    primaryContainer = Pms.SurfaceTop, onPrimaryContainer = Pms.TextHi,
    secondary = Pms.AccentHi, onSecondary = Pms.OnAccent,
    background = Pms.Bg, onBackground = Pms.TextHi,
    surface = Pms.Surface, onSurface = Pms.TextHi,
    surfaceVariant = Pms.SurfaceHigh, onSurfaceVariant = Pms.TextMid,
    surfaceContainer = Pms.Surface, surfaceContainerHigh = Pms.SurfaceHigh, surfaceContainerHighest = Pms.SurfaceTop,
    outline = Pms.Outline, outlineVariant = Pms.Outline,
    error = Pms.Error, onError = Pms.Bg,
)

/** The app is dark by design; the system theme does not change it. */
@Composable
fun PmsTheme(tv: Boolean, content: @Composable () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val ignored = isSystemInDarkTheme()
    MaterialTheme(colorScheme = pmsColors(), typography = pmsTypography(tv), content = content)
}
