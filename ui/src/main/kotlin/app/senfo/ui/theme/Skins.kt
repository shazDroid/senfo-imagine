package app.senfo.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A whole visual language for a generated app: shapes, surfaces, borders, shadows, font and colours.
 * "Turn it into Windows 11" is just `app ... skin="fluent"`, so restyling costs one line, not a rewrite.
 */
data class Skin(
    val name: String,
    val hero: Shape = RoundedCornerShape(28.dp),
    val card: Shape = RoundedCornerShape(20.dp),
    val item: Shape = RoundedCornerShape(16.dp),
    val control: Shape = RoundedCornerShape(12.dp),
    val button: Shape = RoundedCornerShape(50),
    val chip: Shape = RoundedCornerShape(8.dp),
    /** Font pack name (see [Fonts.packs]); null keeps the app font. */
    val font: String? = null,
    /** Colours; null keeps the light/dark defaults. */
    val bg: Color? = null, val surface: Color? = null, val ink: Color? = null, val muted: Color? = null, val line: Color? = null,
    val dark: Boolean? = null,
    /** Default accent when the app names no colour. */
    val accent: String? = null,
    val border: Dp = 0.dp, val borderColor: Color? = null,
    val shadow: Dp = 3.dp,
    /** Hard offset shadow (neo-brutalism) instead of a soft one. */
    val hardShadow: Boolean = false,
    /** Frosted translucent surfaces over a colourful backdrop. */
    val glass: Boolean = false,
    /** Neon outline glow in the accent colour. */
    val glow: Boolean = false,
    /** Hero style: gradient (colourful), flat (surface + accent), plain (just big text). */
    val heroStyle: String = "gradient",
    val titleWeight: FontWeight = FontWeight.ExtraBold,
    val uppercaseLabels: Boolean = false,
    val buttonHeight: Dp = 50.dp,
) {
    companion object {
        val Material = Skin("material")
        private val Fluent = Skin("fluent", hero = RoundedCornerShape(8.dp), card = RoundedCornerShape(8.dp), item = RoundedCornerShape(6.dp), control = RoundedCornerShape(4.dp),
            button = RoundedCornerShape(4.dp), chip = RoundedCornerShape(4.dp), font = "inter", border = 1.dp, shadow = 2.dp, heroStyle = "flat", accent = "#0067C0",
            titleWeight = FontWeight.SemiBold, buttonHeight = 40.dp)
        private val Ios = Skin("ios", hero = RoundedCornerShape(22.dp), card = RoundedCornerShape(14.dp), item = RoundedCornerShape(12.dp), control = RoundedCornerShape(10.dp),
            button = RoundedCornerShape(12.dp), chip = RoundedCornerShape(50), font = "inter", shadow = 0.dp, heroStyle = "plain", accent = "#007AFF", titleWeight = FontWeight.ExtraBold)
        private val Glass = Skin("glass", hero = RoundedCornerShape(32.dp), card = RoundedCornerShape(26.dp), item = RoundedCornerShape(18.dp), font = "jakarta", glass = true, shadow = 0.dp,
            border = 1.dp, dark = true, accent = "#8E7CFF")
        private val Neon = Skin("neon", hero = RoundedCornerShape(6.dp), card = RoundedCornerShape(6.dp), item = RoundedCornerShape(4.dp), control = RoundedCornerShape(4.dp),
            button = RoundedCornerShape(4.dp), chip = RoundedCornerShape(4.dp), font = "grotesk", dark = true, bg = Color(0xFF07070F), surface = Color(0xFF10101C),
            ink = Color(0xFFE9F6FF), muted = Color(0xFF7F8CA8), line = Color(0xFF22223A), accent = "#00E5FF", border = 1.dp, shadow = 0.dp, glow = true, heroStyle = "flat", uppercaseLabels = true)
        private val Brutal = Skin("brutal", hero = RoundedCornerShape(10.dp), card = RoundedCornerShape(10.dp), item = RoundedCornerShape(8.dp), control = RoundedCornerShape(8.dp),
            button = RoundedCornerShape(8.dp), chip = RoundedCornerShape(6.dp), font = "grotesk", bg = Color(0xFFFFF4D6), surface = Color.White, ink = Color(0xFF111111),
            muted = Color(0xFF444444), line = Color(0xFF111111), dark = false, border = 2.dp, borderColor = Color(0xFF111111), hardShadow = true, shadow = 4.dp, accent = "#FF5C8A", heroStyle = "flat")
        private val Paper = Skin("paper", hero = RoundedCornerShape(4.dp), card = RoundedCornerShape(4.dp), item = RoundedCornerShape(4.dp), control = RoundedCornerShape(4.dp),
            button = RoundedCornerShape(50), font = "serif", bg = Color(0xFFF7F3EA), surface = Color(0xFFFFFCF5), ink = Color(0xFF231F1A), muted = Color(0xFF7A7264),
            line = Color(0xFFE4DDCF), dark = false, border = 1.dp, shadow = 0.dp, heroStyle = "plain", accent = "#B5523B", titleWeight = FontWeight.SemiBold)
        private val Terminal = Skin("terminal", hero = RoundedCornerShape(2.dp), card = RoundedCornerShape(2.dp), item = RoundedCornerShape(2.dp), control = RoundedCornerShape(2.dp),
            button = RoundedCornerShape(2.dp), chip = RoundedCornerShape(2.dp), font = "mono", dark = true, bg = Color(0xFF050805), surface = Color(0xFF0B110B),
            ink = Color(0xFF7CFF8A), muted = Color(0xFF3FA04A), line = Color(0xFF1C3A1F), accent = "#39FF6A", border = 1.dp, shadow = 0.dp, heroStyle = "flat", uppercaseLabels = true, titleWeight = FontWeight.Bold)
        private val Kids = Skin("kids", hero = RoundedCornerShape(36.dp), card = RoundedCornerShape(30.dp), item = RoundedCornerShape(24.dp), control = RoundedCornerShape(20.dp),
            font = "rounded", titleWeight = FontWeight.Black, shadow = 4.dp, buttonHeight = 56.dp)

        val all = listOf(Material, Fluent, Ios, Glass, Neon, Brutal, Paper, Terminal, Kids)

        private val aliases = mapOf(
            "windows" to "fluent", "windows11" to "fluent", "win11" to "fluent", "microsoft" to "fluent", "fluent2" to "fluent",
            "apple" to "ios", "iphone" to "ios", "cupertino" to "ios", "macos" to "ios",
            "glassmorphism" to "glass", "frosted" to "glass", "visionos" to "glass",
            "cyberpunk" to "neon", "synthwave" to "neon", "futuristic" to "neon", "scifi" to "neon",
            "brutalist" to "brutal", "neobrutalism" to "brutal", "neo-brutal" to "brutal",
            "editorial" to "paper", "newspaper" to "paper", "classic" to "paper", "elegant" to "paper", "serif" to "paper",
            "retro" to "terminal", "hacker" to "terminal", "matrix" to "terminal", "console" to "terminal", "dos" to "terminal",
            "playful" to "kids", "child" to "kids", "cartoon" to "kids", "android" to "material", "md3" to "material", "default" to "material",
        )

        fun of(name: String?): Skin {
            val n = name?.lowercase()?.replace(" ", "")?.replace("_", "") ?: return Material
            return all.firstOrNull { it.name == n } ?: aliases[n]?.let { a -> all.first { it.name == a } } ?: Material
        }
    }
}

val LocalSkin = compositionLocalOf { Skin.Material }

/** Skin-aware shapes for components. */
object S {
    val hero: Shape @Composable get() = LocalSkin.current.hero
    val card: Shape @Composable get() = LocalSkin.current.card
    val item: Shape @Composable get() = LocalSkin.current.item
    val control: Shape @Composable get() = LocalSkin.current.control
    val button: Shape @Composable get() = LocalSkin.current.button
    val chip: Shape @Composable get() = LocalSkin.current.chip
}

/** A skinned card surface: clips, fills and adds this skin's border, shadow, glass or glow. */
@Composable
fun Modifier.skinSurface(shape: Shape = S.card, fill: Color? = null, elevated: Boolean = true): Modifier {
    val sk = LocalSkin.current; val c = LocalSenfoColors.current; val mood = LocalMood.current
    var m = this
    if (elevated) m = when {
        sk.hardShadow -> m.drawBehind {
            val o = sk.shadow.toPx()
            val outline = shape.createOutline(size, layoutDirection, this)
            translate(o, o) { drawOutline(outline, sk.borderColor ?: c.ink) }
        }
        sk.glow -> m.shadow(10.dp, shape, clip = false, ambientColor = mood.seed, spotColor = mood.seed)
        sk.shadow > 0.dp && !c.dark -> m.lifted(shape, false, sk.shadow)
        else -> m
    }
    m = m.clip(shape)
    m = if (sk.glass) m.background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.07f))))
        else m.background(fill ?: c.surface)
    if (sk.border > 0.dp) m = m.border(sk.border, when {
        sk.glass -> Color.White.copy(alpha = 0.28f)
        sk.glow -> mood.seed.copy(alpha = 0.55f)
        else -> sk.borderColor ?: c.line
    }, shape)
    return m
}

/**
 * Applies an app's skin and font: provides [LocalSkin], the skin's colours and a default text font.
 * The backdrop for glass skins is drawn here too.
 */
@Composable
fun SkinScope(skinName: String?, fontName: String?, modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
    val skin = remember(skinName) { Skin.of(skinName) }
    val base = LocalSenfoColors.current
    val dark = skin.dark ?: base.dark
    val defaults = if (dark) SenfoColors(Senfo.DarkBg, Senfo.DarkSurface, Senfo.DarkInk, Senfo.DarkMuted, Senfo.DarkLine, true)
        else SenfoColors(Senfo.LightBg, Senfo.LightSurface, Senfo.LightInk, Senfo.LightMuted, Senfo.LightLine, false)
    val colors = when (skin.name) {
        "material", "kids" -> base
        "fluent" -> if (dark) SenfoColors(Color(0xFF202020), Color(0xFF2B2B2B), Color.White, Color(0xFFC5C5C5), Color(0xFF3A3A3A), true)
            else SenfoColors(Color(0xFFF3F3F3), Color(0xFFFBFBFB), Color(0xFF1B1B1B), Color(0xFF5F5F5F), Color(0xFFE5E5E5), false)
        "ios" -> if (dark) SenfoColors(Color.Black, Color(0xFF1C1C1E), Color.White, Color(0xFF8E8E93), Color(0xFF38383A), true)
            else SenfoColors(Color(0xFFF2F2F7), Color.White, Color.Black, Color(0xFF8E8E93), Color(0xFFE5E5EA), false)
        "glass" -> SenfoColors(Color(0xFF1A1035), Color.Transparent, Color.White, Color(0xFFD5CCF5), Color(0x40FFFFFF), true)
        else -> SenfoColors(skin.bg ?: defaults.bg, skin.surface ?: defaults.surface, skin.ink ?: defaults.ink, skin.muted ?: defaults.muted, skin.line ?: defaults.line, dark)
    }
    val font = fontName ?: skin.font
    val family = font?.let { Fonts.packs[Fonts.packAlias(it)] }
    CompositionLocalProvider(LocalSkin provides skin, LocalSenfoColors provides colors, LocalAppFont provides family) {
        val backdrop = if (skin.glass) Modifier.background(Brush.linearGradient(listOf(Color(0xFF3B1E8C), Color(0xFF8C2D7A), Color(0xFF1F5FA8))))
            .drawBehind {
                drawCircle(Color(0x66FF6FD8), size.width * 0.5f, Offset(size.width * 0.9f, size.height * 0.1f))
                drawCircle(Color(0x5538BDF8), size.width * 0.6f, Offset(size.width * 0.05f, size.height * 0.55f))
            } else Modifier.background(colors.bg)
        content(modifier.then(backdrop))
    }
}

/** The app's font family, when its skin or `font=` asks for one. */
val LocalAppFont = compositionLocalOf<FontFamily?> { null }
