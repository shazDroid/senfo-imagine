package app.senfo.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import app.senfo.ui.theme.SenfoType
import app.senfo.ui.theme.Text
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.senfo.runtime.*
import app.senfo.sul.SulParser
import app.senfo.ui.render.SenfoAppView
import app.senfo.ui.theme.LocalSenfoColors
import app.senfo.ui.theme.SenfoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/** Headless renderer used by screenshot tests and the eval suite ("UI renders headless" check). */
object Shots {
    val outDir: File = File(System.getProperty("senfo.shots") ?: "build/shots").apply { mkdirs() }

    init { DesktopFonts.install() }

    /**
     * Renders at a real phone size (412 x 915 dp, like a Pixel 8) with the system bars drawn in, the
     * way the edge-to-edge Android app lays out: content sits inside the status and gesture bar insets.
     */
    fun render(name: String, widthDp: Int = 412, heightDp: Int = 915, dark: Boolean = false, frames: Int = 90, frame: Boolean = true, content: @Composable () -> Unit): File {
        val density = 2.625f
        val scene = ImageComposeScene((widthDp * density).toInt(), (heightDp * density).toInt(), Density(density)) {
            SenfoTheme(dark = dark) { if (frame) PhoneFrame(content) else content() }
        }
        var img = scene.render(0)
        for (i in 1..frames) img = scene.render(i * 16_000_000L)
        val f = File(outDir, "$name.png")
        f.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        return f
    }

    @Composable
    private fun PhoneFrame(content: @Composable () -> Unit) {
        val c = LocalSenfoColors.current
        Box(Modifier.fillMaxSize().background(c.bg)) {
            Box(Modifier.fillMaxSize().padding(top = 36.dp, bottom = 24.dp)) { content() }
            // status bar
            Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("12:30", style = SenfoType.label, color = c.ink, modifier = Modifier.weight(1f))
                Canvas(Modifier.size(width = 70.dp, height = 14.dp)) {
                    val ink = c.ink
                    // signal
                    val p = Path().apply { moveTo(0f, size.height); lineTo(size.height, size.height); lineTo(size.height, 0f); close() }
                    drawPath(p, ink)
                    // wifi (a filled quarter fan)
                    drawArc(ink, 225f, 90f, true, topLeft = Offset(size.height + 6.dp.toPx(), 1.dp.toPx()), size = Size(size.height * 1.6f, size.height * 1.6f))
                    // battery
                    val bx = size.width - 24.dp.toPx()
                    drawRoundRect(ink, Offset(bx, 1.dp.toPx()), Size(21.dp.toPx(), size.height - 2.dp.toPx()), CornerRadius(3.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                    drawRoundRect(ink, Offset(bx + 2.5.dp.toPx(), 3.5.dp.toPx()), Size(14.dp.toPx(), size.height - 7.dp.toPx()), CornerRadius(1.5.dp.toPx()))
                    drawRect(ink, Offset(bx + 21.5.dp.toPx(), 4.5.dp.toPx()), Size(2.dp.toPx(), size.height - 9.dp.toPx()))
                }
            }
            // gesture navigation handle
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(width = 108.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(c.ink.copy(alpha = 0.55f)))
        }
    }

    /** A generated app on a phone screen, with its skin painting the whole background. */
    @Composable
    fun App(rt: AppRuntime) {
        val meta = rt.program.meta
        app.senfo.ui.theme.SkinScope(meta.extra["skin"]?.toString(), meta.extra["font"]?.toString()) { backdrop ->
            Column(Modifier.fillMaxSize().then(backdrop).verticalScroll(rememberScrollState()).padding(16.dp)) { SenfoAppView(rt) }
        }
    }

    @Composable
    fun Phone(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(LocalSenfoColors.current.bg).verticalScroll(rememberScrollState()).padding(16.dp)) { content() }
    }

    fun runtime(src: String, http: HttpFetcher? = null, host: HostBridge = NoHost, ds: DatasetStore = InMemoryDatasets()): AppRuntime {
        val p = SulParser.parse(src)
        require(p.issues.isEmpty()) { p.issues.toString() }
        app.senfo.lint.Linter.lint(p.program)
        return AppRuntime(p.program, host = host, http = http, datasets = ds, script = QuickJsEngine(), scope = CoroutineScope(Dispatchers.Unconfined)).also { it.start() }
    }
}
