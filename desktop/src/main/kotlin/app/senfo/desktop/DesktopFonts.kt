package app.senfo.desktop

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import app.senfo.ui.theme.Fonts
import java.io.File

/**
 * Loads the same Plus Jakarta Sans files the Android app ships (app/src/main/res/font) and, when the
 * machine has it, Noto Color Emoji. Skia's own fallback picks a black-and-white symbol font for emoji,
 * so headless renders name the colour font explicitly.
 */
object DesktopFonts {
    private var done = false

    fun install(fontDir: File = File(System.getProperty("senfo.fonts") ?: "../app/src/main/res/font")) {
        if (done) return
        done = true
        val weights = listOf("regular" to FontWeight.Normal, "medium" to FontWeight.Medium, "semibold" to FontWeight.SemiBold,
            "bold" to FontWeight.Bold, "extrabold" to FontWeight.ExtraBold)
        val fonts = weights.mapNotNull { (n, w) -> File(fontDir, "jakarta_$n.ttf").takeIf { it.isFile }?.let { Font(it, w) } }
        if (fonts.isNotEmpty()) Fonts.sans = FontFamily(fonts)
        // every `<pack>_<weight>.ttf` becomes a pack apps can pick (inter, grotesk, serif, mono, rounded…)
        Fonts.packs = (fontDir.listFiles() ?: emptyArray()).filter { it.extension == "ttf" && '_' in it.nameWithoutExtension }
            .mapNotNull { f -> val (pack, w) = f.nameWithoutExtension.split('_', limit = 2); Fonts.weightOf(w)?.let { Triple(pack, it, f) } }
            .groupBy { it.first }.mapValues { (_, l) -> FontFamily(l.map { Font(it.third, it.second) }) }
        listOf("/usr/share/fonts/truetype/noto/NotoColorEmoji.ttf", "/usr/share/fonts/noto/NotoColorEmoji.ttf", "/usr/share/fonts/google-noto-emoji/NotoColorEmoji.ttf")
            .map(::File).firstOrNull { it.isFile }?.let { Fonts.emoji = FontFamily(Font(it)) }
    }
}
