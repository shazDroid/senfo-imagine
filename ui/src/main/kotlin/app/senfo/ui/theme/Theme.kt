package app.senfo.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Senfo's calm neutral base. Each generated app layers its own bright [Mood] on top. */
object Senfo {
    val LightBg = Color(0xFFF6F4F0)
    val LightSurface = Color(0xFFFFFFFF)
    val LightInk = Color(0xFF15171C)
    val LightMuted = Color(0xFF6B6F78)
    val LightLine = Color(0xFFE8E5DF)
    val DarkBg = Color(0xFF0D0F13)
    val DarkSurface = Color(0xFF181B21)
    val DarkInk = Color(0xFFF2F1EE)
    val DarkMuted = Color(0xFF9A9EA8)
    val DarkLine = Color(0xFF2A2E36)
    val Good = Color(0xFF1DB57A)
    val Bad = Color(0xFFF0506E)
    val Warn = Color(0xFFFFB020)

    /** Colourful accents used for suggestion chips, chart series and app cards. */
    val Palette = listOf(
        Color(0xFF6C5CE7), Color(0xFFFF7A59), Color(0xFF00B8A9), Color(0xFFFFC145), Color(0xFF4FA3FF),
        Color(0xFFFF5C8A), Color(0xFF2ECC71), Color(0xFFA66CFF), Color(0xFFFF9F1C), Color(0xFF17C3B2),
    )

    val CardShape = RoundedCornerShape(28.dp)
    val ItemShape = RoundedCornerShape(18.dp)
    val PillShape = RoundedCornerShape(50)
}

/** A generated app's palette, made from one seed colour. */
data class Mood(
    val seed: Color,
    val onSeed: Color,
    val container: Color,
    val onContainer: Color,
    val soft: Color,
    val accent: Color,
    val gradient: Brush,
    val dark: Boolean,
) {
    companion object {
        fun from(hex: String?, dark: Boolean, fallbackIndex: Int = 0): Mood {
            val seed = parseColor(hex) ?: Senfo.Palette[abs(fallbackIndex) % Senfo.Palette.size]
            val hsl = Hsl.of(seed)
            val accent = hsl.copy(h = (hsl.h + 35f) % 360f, l = (hsl.l + 0.06f).coerceAtMost(0.7f)).toColor()
            val container = if (dark) hsl.copy(s = hsl.s * 0.6f, l = 0.22f).toColor() else hsl.copy(s = (hsl.s * 0.85f).coerceAtMost(0.9f), l = 0.90f).toColor()
            val soft = if (dark) hsl.copy(s = hsl.s * 0.4f, l = 0.14f).toColor() else hsl.copy(s = hsl.s * 0.7f, l = 0.955f).toColor()
            val onContainer = if (dark) hsl.copy(l = 0.86f).toColor() else hsl.copy(l = 0.22f).toColor()
            return Mood(seed, onColor(seed), container, onContainer, soft, accent,
                Brush.linearGradient(listOf(seed, accent)), dark)
        }

        fun parseColor(s: String?): Color? {
            if (s.isNullOrBlank()) return null
            val named = mapOf("red" to 0xFFF0506E, "blue" to 0xFF4FA3FF, "green" to 0xFF1DB57A, "purple" to 0xFF8E5CFF, "violet" to 0xFF8E5CFF,
                "orange" to 0xFFFF7A59, "pink" to 0xFFFF5C8A, "yellow" to 0xFFFFC145, "teal" to 0xFF00B8A9, "indigo" to 0xFF6C5CE7, "black" to 0xFF15171C,
                "white" to 0xFFFFFFFF, "gray" to 0xFF8A8F98, "grey" to 0xFF8A8F98, "gold" to 0xFFFFB020, "mint" to 0xFF2ED3A0, "sky" to 0xFF5AC8FA, "navy" to 0xFF1B2A4A)
            named[s.lowercase()]?.let { return Color(it) }
            val h = s.removePrefix("#")
            return runCatching {
                when (h.length) {
                    3 -> Color(("FF" + h.map { "$it$it" }.joinToString("")).toLong(16))
                    6 -> Color(("FF$h").toLong(16))
                    8 -> Color(h.toLong(16))
                    else -> null
                }
            }.getOrNull()
        }

        fun onColor(c: Color): Color {
            val lum = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
            return if (lum > 0.62f) Color(0xFF15171C) else Color.White
        }
    }
}

data class Hsl(val h: Float, val s: Float, val l: Float) {
    fun toColor(): Color {
        val c = (1 - abs(2 * l - 1)) * s
        val x = c * (1 - abs((h / 60f) % 2 - 1))
        val m = l - c / 2
        val (r, g, b) = when {
            h < 60 -> Triple(c, x, 0f); h < 120 -> Triple(x, c, 0f); h < 180 -> Triple(0f, c, x)
            h < 240 -> Triple(0f, x, c); h < 300 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f))
    }

    companion object {
        fun of(c: Color): Hsl {
            val r = c.red; val g = c.green; val b = c.blue
            val max = maxOf(r, g, b); val min = minOf(r, g, b); val l = (max + min) / 2
            if (max == min) return Hsl(0f, 0f, l)
            val d = max - min
            val s = if (l > 0.5f) d / (2 - max - min) else d / (max + min)
            val h = when (max) { r -> ((g - b) / d + (if (g < b) 6 else 0)); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60
            return Hsl(h, s, l)
        }
    }
}

data class SenfoColors(val bg: Color, val surface: Color, val ink: Color, val muted: Color, val line: Color, val dark: Boolean)

val LocalSenfoColors = staticCompositionLocalOf { SenfoColors(Senfo.LightBg, Senfo.LightSurface, Senfo.LightInk, Senfo.LightMuted, Senfo.LightLine, false) }
val LocalMood = compositionLocalOf { Mood.from(null, false) }

object SenfoType {
    val display = TextStyle(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp)
    val title = TextStyle(fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
    val heading = TextStyle(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)
    val caption = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
    val mono = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
}

@Composable
fun SenfoTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) SenfoColors(Senfo.DarkBg, Senfo.DarkSurface, Senfo.DarkInk, Senfo.DarkMuted, Senfo.DarkLine, true)
    else SenfoColors(Senfo.LightBg, Senfo.LightSurface, Senfo.LightInk, Senfo.LightMuted, Senfo.LightLine, false)
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF8E7CFF), background = colors.bg, surface = colors.surface, onSurface = colors.ink, onBackground = colors.ink)
    else lightColorScheme(primary = Color(0xFF6C5CE7), background = colors.bg, surface = colors.surface, onSurface = colors.ink, onBackground = colors.ink)
    CompositionLocalProvider(LocalSenfoColors provides colors, LocalMood provides Mood.from("#6C5CE7", dark)) {
        MaterialTheme(colorScheme = scheme, typography = Typography(bodyLarge = SenfoType.body, bodyMedium = SenfoType.body), content = content)
    }
}

fun Color.hex(): String = "#%06X".format(this.toArgb() and 0xFFFFFF)
