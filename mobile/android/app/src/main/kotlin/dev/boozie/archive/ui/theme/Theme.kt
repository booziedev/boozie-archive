package dev.boozie.archive.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import dev.boozie.archive.data.Prefs

/*
 * The site's near-black "vault" palette (frontend/tailwind.config.js), with
 * the accent derived at runtime from one colour, the way lib/theme.ts does
 * it — so a re-picked accent repaints the whole app.
 */
object Ink {
    val c950 = Color(0xFF06060A)
    val c900 = Color(0xFF0A0A10)
    val c850 = Color(0xFF0E0E16)
    val c800 = Color(0xFF13131D)
    val c750 = Color(0xFF191926)
    val c700 = Color(0xFF20202F)
    val c600 = Color(0xFF2B2B3D)
}

object Zinc {
    val c100 = Color(0xFFF4F4F5)
    val c200 = Color(0xFFE4E4E7)
    val c300 = Color(0xFFD4D4D8)
    val c400 = Color(0xFFA1A1AA)
    val c500 = Color(0xFF71717A)
    val c600 = Color(0xFF52525B)
}

val Glow = Color(0xFF22D3EE)
val Hairline = Color.White.copy(alpha = 0.06f)

@Immutable
data class Accent(
    val c50: Color, val c200: Color, val c300: Color, val c400: Color,
    val c500: Color, val c600: Color, val c700: Color, val c900: Color,
) {
    companion object {
        /** Shades from one base colour by moving lightness in HSL, like lib/theme.ts. */
        fun from(base: Color): Accent {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(base.toArgb(), hsl)
            fun at(l: Float, sat: Float = hsl[1]) = Color(ColorUtils.HSLToColor(floatArrayOf(hsl[0], sat.coerceIn(0f, 1f), l.coerceIn(0f, 1f))))
            val l = hsl[2]
            return Accent(
                c50 = at(0.96f), c200 = at(0.88f), c300 = at(0.82f), c400 = at(l + 0.08f),
                c500 = base, c600 = at(l - 0.08f), c700 = at(l - 0.17f), c900 = at(0.25f, hsl[1] * 0.75f),
            )
        }
    }
}

val LocalAccent = staticCompositionLocalOf { Accent.from(Color(0xFF7C5CFF)) }

/** The presets offered in Settings: the site default first. */
val AccentPresets = listOf(
    0xFF7C5CFF, 0xFF22D3EE, 0xFFF43F5E, 0xFFF59E0B, 0xFF10B981,
    0xFFEC4899, 0xFF3B82F6, 0xFFA3E635, 0xFFE879F9, 0xFFFB923C,
).map { it.toInt() }

private val Type = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp),
)

@Composable
fun BoozieTheme(content: @Composable () -> Unit) {
    val argb by Prefs.accent.collectAsState()
    val accent = remember(argb) { Accent.from(Color(argb)) }
    val scheme = darkColorScheme(
        primary = accent.c500,
        onPrimary = Color.White,
        primaryContainer = accent.c900,
        onPrimaryContainer = accent.c200,
        secondary = Glow,
        background = Ink.c950,
        onBackground = Zinc.c200,
        surface = Ink.c900,
        onSurface = Zinc.c200,
        surfaceVariant = Ink.c800,
        onSurfaceVariant = Zinc.c400,
        surfaceContainer = Ink.c850,
        surfaceContainerHigh = Ink.c800,
        surfaceContainerHighest = Ink.c750,
        surfaceContainerLow = Ink.c900,
        surfaceContainerLowest = Ink.c950,
        outline = Ink.c600,
        outlineVariant = Ink.c700,
        error = Color(0xFFF87171),
    )
    CompositionLocalProvider(LocalAccent provides accent) {
        MaterialTheme(colorScheme = scheme, typography = Type, content = content)
    }
}

/**
 * The page background: the site's gradient styles (index.css,
 * `html[data-gradient=…]`) as Compose brushes. "vault" is the two soft corner
 * glows; "aurora" and "nebula" drift slowly; "none" is flat ink.
 */
@Composable
fun VaultBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val style by Prefs.gradient.collectAsState()
    val accent = LocalAccent.current.c500
    Box(modifier.fillMaxSize().background(Ink.c950)) {
        when (style) {
            "none" -> Unit
            "aurora", "nebula", "ember" -> {
                val t = rememberInfiniteTransition(label = "bg")
                val phase by t.animateFloat(
                    0f, 1f,
                    infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Reverse),
                    label = "phase",
                )
                val second = when (style) { "ember" -> Color(0xFFF97316); "nebula" -> Color(0xFFEC4899); else -> Glow }
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width; val h = size.height
                    drawRect(Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(w * (0.1f + 0.5f * phase), h * (0.05f + 0.1f * phase)),
                        radius = w * 1.1f,
                    ))
                    drawRect(Brush.radialGradient(
                        listOf(second.copy(alpha = 0.13f), Color.Transparent),
                        center = Offset(w * (0.9f - 0.4f * phase), h * (0.25f + 0.2f * phase)),
                        radius = w * 0.9f,
                    ))
                }
            }
            else -> Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                drawRect(Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.18f), Color.Transparent),
                    center = Offset(w * 0.15f, -w * 0.1f), radius = w * 1.2f,
                ))
                drawRect(Brush.radialGradient(
                    listOf(Glow.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(w * 0.85f, 0f), radius = w * 0.9f,
                ))
            }
        }
        content()
    }
}
