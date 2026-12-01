package app.senfo.desktop

import androidx.compose.foundation.background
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

    fun render(name: String, widthDp: Int = 412, heightDp: Int = 900, dark: Boolean = false, frames: Int = 90, content: @Composable () -> Unit): File {
        val density = 2f
        val scene = ImageComposeScene((widthDp * density).toInt(), (heightDp * density).toInt(), Density(density)) {
            SenfoTheme(dark = dark) { content() }
        }
        var img = scene.render(0)
        for (i in 1..frames) img = scene.render(i * 16_000_000L)
        val f = File(outDir, "$name.png")
        f.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        return f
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
