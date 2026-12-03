package app.senfo.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import app.senfo.R
import app.senfo.ui.render.LocalPlatformUi
import app.senfo.ui.theme.Fonts
import app.senfo.ui.shell.SenfoShell
import app.senfo.ui.shell.ShellPlatform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as SenfoApp
    private var pendingPerms: CompletableDeferred<Boolean>? = null
    private var pendingPick: CompletableDeferred<Uri?>? = null
    private var onSpeech: ((String) -> Unit)? = null

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        pendingPerms?.complete(res.values.any { it }); pendingPerms = null
    }
    private val pickLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pendingPick?.complete(uri); pendingPick = null }
    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { onSpeech?.invoke(it) }
        onSpeech = null
    }

    suspend fun requestPermissions(perms: List<String>): Boolean {
        if (perms.isEmpty()) return true
        val d = CompletableDeferred<Boolean>()
        pendingPerms?.complete(false)
        pendingPerms = d
        permLauncher.launch(perms.toTypedArray())
        return d.await()
    }

    suspend fun pickText(mime: String): String? {
        val d = CompletableDeferred<Uri?>()
        pendingPick = d
        pickLauncher.launch(arrayOf(mime, "text/*", "text/csv", "text/comma-separated-values", "application/csv"))
        val uri = d.await() ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { contentResolver.openInputStream(uri)?.use { s -> String(s.readNBytesCompat(2_000_000)) } }.getOrNull()
        }
    }

    private val platform = object : ShellPlatform {
        override val hasMic: Boolean get() = SpeechRecognizer.isRecognitionAvailable(this@MainActivity)
        override fun listen(onText: (String) -> Unit) {
            onSpeech = onText
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "What should we make?")
            runCatching { speechLauncher.launch(i) }.onFailure { app.host.toast("Voice input isn't available") }
        }
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)
        @Composable override fun insets(): PaddingValues = WindowInsets.safeDrawing.asPaddingValues()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.host.activity = this
        handleShare(intent)
        Fonts.sans = FontFamily(
            Font(R.font.jakarta_regular, FontWeight.Normal),
            Font(R.font.jakarta_medium, FontWeight.Medium),
            Font(R.font.jakarta_semibold, FontWeight.SemiBold),
            Font(R.font.jakarta_bold, FontWeight.Bold),
            Font(R.font.jakarta_extrabold, FontWeight.ExtraBold),
        )
        // every res/font/<pack>_<weight>.ttf becomes a font pack generated apps can use
        Fonts.packs = R.font::class.java.fields.mapNotNull { f ->
            val parts = f.name.split('_', limit = 2)
            if (parts.size == 2) Fonts.weightOf(parts[1])?.let { Triple(parts[0], it, f.getInt(null)) } else null
        }.groupBy { it.first }.mapValues { (_, l) -> FontFamily(l.map { Font(it.third, it.second) }) }
        setContent {
            CompositionLocalProvider(LocalPlatformUi provides app.platformUi) {
                SenfoShell(app.session, platform, openUrl = app.host::openUrl)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Text shared from another app becomes a request, e.g. a recipe → "make an app from this". */
    private fun handleShare(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val text = i.getStringExtra(Intent.EXTRA_TEXT)?.take(1500) ?: return
        app.session.ask("Make a handy app from this: $text")
    }

    override fun onStop() {
        super.onStop()
        app.session.open.value?.let { o -> o.id?.let { app.session.memory.saveState(it, o.runtime.snapshot()) } }
    }

    override fun onDestroy() {
        if (app.host.activity === this) app.host.activity = null
        super.onDestroy()
    }
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < max) { val n = read(buf, 0, minOf(buf.size, max - out.size())); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}
