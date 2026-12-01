package app.senfo.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Senfo's calm neutral base. Each generated app layers its own bright [Mood] on top. */
object Senfo {
    val LightBg = Color(0xFFF7F4EF)
    val LightSurface = Color(0xFFFFFFFF)
    val LightInk = Color(0xFF17161C)
    val LightMuted = Color(0xFF7A7682)
    val LightLine = Color(0xFFEDE9E2)
    val DarkBg = Color(0xFF0F0F13)
    val DarkSurface = Color(0xFF1B1B21)
    val DarkInk = Color(0xFFF4F2EE)
    val DarkMuted = Color(0xFF9E9AA7)
    val DarkLine = Color(0xFF2B2A32)
    val Good = Color(0xFF1DB57A)
    val Bad = Color(0xFFF0506E)
    val Warn = Color(0xFFFFB020)

    /** Colourful accents used for suggestion chips, chart series and app cards. */
    val Palette = listOf(
        Color(0xFF6C5CE7), Color(0xFFFF7A59), Color(0xFF00B8A9), Color(0xFFFFC145), Color(0xFF4FA3FF),
        Color(0xFFFF5C8A), Color(0xFF2ECC71), Color(0xFFA66CFF), Color(0xFFFF9F1C), Color(0xFF17C3B2),
    )

    val CardShape = RoundedCornerShape(26.dp)
    val ItemShape = RoundedCornerShape(16.dp)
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
            val accent = hsl.copy(h = (hsl.h + 22f) % 360f, s = (hsl.s * 1.05f).coerceAtMost(1f), l = (hsl.l + 0.05f).coerceAtMost(0.72f)).toColor()
            val lead = hsl.copy(h = (hsl.h + 350f) % 360f, l = (hsl.l - 0.04f).coerceAtLeast(0.25f)).toColor()
            val container = if (dark) hsl.copy(s = hsl.s * 0.55f, l = 0.24f).toColor() else hsl.copy(s = (hsl.s * 0.85f).coerceAtMost(0.9f), l = 0.90f).toColor()
            val soft = if (dark) hsl.copy(s = hsl.s * 0.4f, l = 0.14f).toColor() else hsl.copy(s = hsl.s * 0.7f, l = 0.955f).toColor()
            val onContainer = if (dark) hsl.copy(l = 0.86f).toColor() else hsl.copy(l = 0.22f).toColor()
            return Mood(seed, onColor(seed), container, onContainer, soft, accent,
                Brush.linearGradient(listOf(lead, seed, accent)), dark)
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

/**
 * Fonts are set once by the platform before the first frame (Android loads them from res/font,
 * desktop renders load the same files). [emoji] is only needed where the platform's own fallback
 * can't draw colour emoji (headless desktop renders); on Android it stays null.
 */
object Fonts {
    var sans: FontFamily = FontFamily.Default
    var emoji: FontFamily? = null
}

object SenfoType {
    val display get() = TextStyle(fontFamily = Fonts.sans, fontSize = 34.sp, lineHeight = 39.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.1).sp)
    val title get() = TextStyle(fontFamily = Fonts.sans, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
    val heading get() = TextStyle(fontFamily = Fonts.sans, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    val body get() = TextStyle(fontFamily = Fonts.sans, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal)
    val caption get() = TextStyle(fontFamily = Fonts.sans, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp)
    val mono get() = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace)
}

/** A soft lifted surface: no hard border, just a low diffuse shadow. */
fun Modifier.lifted(shape: Shape, dark: Boolean, elevation: Dp = 8.dp): Modifier =
    if (dark) this else this.shadow(elevation, shape, clip = false, ambientColor = Color(0x0F201A30), spotColor = Color(0x17201A30))

private fun isEmojiCp(cp: Int) = cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2300..0x23FF || cp in 0x2B00..0x2BFF ||
    cp == 0xFE0F || cp == 0x200D || cp == 0x20E3 || cp in 0xE0020..0xE007F || cp == 0x00A9 || cp == 0x00AE

/** Wraps emoji runs in the emoji font where the platform needs it. */
fun withEmoji(text: String): AnnotatedString? {
    val fam = Fonts.emoji ?: return null
    var i = 0; var any = false
    val b = AnnotatedString.Builder()
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (isEmojiCp(cp)) {
            var j = i
            while (j < text.length && isEmojiCp(text.codePointAt(j))) j += Character.charCount(text.codePointAt(j))
            b.withStyle(SpanStyle(fontFamily = fam)) { append(text.substring(i, j)) }
            any = true; i = j
        } else {
            var j = i
            while (j < text.length && !isEmojiCp(text.codePointAt(j))) j += Character.charCount(text.codePointAt(j))
            // name the text font explicitly, or Skia keeps using the fallback font after an emoji
            b.withStyle(SpanStyle(fontFamily = Fonts.sans)) { append(text.substring(i, j)) }
            i = j
        }
    }
    return if (any) b.toAnnotatedString() else null
}

/** Drop-in for material3 Text that draws emoji in colour on every platform. */
@Composable
fun Text(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) {
    val rich = remember(text, Fonts.emoji) { withEmoji(text) }
    if (rich == null) androidx.compose.material3.Text(text, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, style = style)
    else androidx.compose.material3.Text(rich, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, style = style)
}

@Composable
fun SenfoTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) SenfoColors(Senfo.DarkBg, Senfo.DarkSurface, Senfo.DarkInk, Senfo.DarkMuted, Senfo.DarkLine, true)
    else SenfoColors(Senfo.LightBg, Senfo.LightSurface, Senfo.LightInk, Senfo.LightMuted, Senfo.LightLine, false)
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF8E7CFF), background = colors.bg, surface = colors.surface, onSurface = colors.ink, onBackground = colors.ink)
    else lightColorScheme(primary = Color(0xFF6C5CE7), background = colors.bg, surface = colors.surface, onSurface = colors.ink, onBackground = colors.ink)
    CompositionLocalProvider(LocalSenfoColors provides colors, LocalMood provides Mood.from("#6C5CE7", dark)) {
        MaterialTheme(colorScheme = scheme, typography = Typography(bodyLarge = SenfoType.body, bodyMedium = SenfoType.body, labelLarge = SenfoType.caption), content = content)
    }
}

fun Color.hex(): String = "#%06X".format(this.toArgb() and 0xFFFFFF)
