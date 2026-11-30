package app.senfo.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.senfo.runtime.AppRuntime
import app.senfo.runtime.GameKit
import app.senfo.ui.render.PlatformUi
import app.senfo.ui.render.Pressable
import app.senfo.ui.theme.*
import coil3.compose.AsyncImage
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File

/** Real camera, images and the game canvas on Android. */
class AndroidPlatformUi(private val host: AndroidHost) : PlatformUi {

    @Composable
    override fun Image(src: String, alt: String?, scale: ContentScale, modifier: Modifier) {
        // Only https images and photos this app took; nothing else is loaded.
        if (src.startsWith("https://") || src.startsWith("file://") || src.startsWith("content://")) AsyncImage(model = src, contentDescription = alt, contentScale = scale, modifier = modifier)
        else Box(modifier, contentAlignment = Alignment.Center) { Text("🖼️", fontSize = 36.sp) }
    }

    @Composable
    override fun CameraButton(label: String, front: Boolean, onPhoto: (String) -> Unit) {
        val ctx = LocalContext.current
        val mood = LocalMood.current
        var pending by remember { mutableStateOf<File?>(null) }
        val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val f = pending
            if (ok && f != null && f.length() > 0) onPhoto(f.toURI().toString()) else f?.delete()
            pending = null
        }
        fun launch() {
            val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
            val f = File(dir, "p${System.currentTimeMillis()}.jpg")
            pending = f
            take.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f))
        }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) launch() else host.toast("Camera access is off. You can allow it in Settings.") }
        Pressable(Modifier.fillMaxWidth().height(120.dp).clip(Senfo.CardShape).background(mood.soft), onClick = {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launch() else ask.launch(Manifest.permission.CAMERA)
        }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("📷", fontSize = 36.sp); Text(label, color = mood.onContainer, fontWeight = FontWeight.SemiBold) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    override fun GameSurface(rt: AppRuntime, height: Double, modifier: Modifier) {
        val ctx = LocalContext.current
        val colors = LocalSenfoColors.current
        val mood = LocalMood.current
        val script = rt.program.game ?: ""
        val html = remember(script, colors.dark) { GameKit.html(script, bg = colors.bg.hex(), ink = colors.ink.hex(), seed = mood.seed.hex()) }
        var web by remember { mutableStateOf<WebView?>(null) }
        // Tilt: stream the accelerometer into the game while it is on screen.
        DisposableEffect(web) {
            val w = web ?: return@DisposableEffect onDispose {}
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            var last = 0L
            val l = object : SensorEventListener {
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                override fun onSensorChanged(e: SensorEvent) {
                    val now = System.currentTimeMillis(); if (now - last < 33) return; last = now
                    val x = (-e.values[0] / 6f).coerceIn(-1f, 1f); val y = (e.values[1] / 6f - 0.8f).coerceIn(-1f, 1f)
                    w.evaluateJavascript("window.senfoTilt&&senfoTilt($x,$y)", null)
                }
            }
            if (acc != null) sm.registerListener(l, acc, SensorManager.SENSOR_DELAY_GAME)
            onDispose { sm.unregisterListener(l) }
        }
        DisposableEffect(Unit) { onDispose { web?.destroy() } }
        AndroidView(
            modifier = modifier.fillMaxWidth().height(height.dp).clip(Senfo.CardShape),
            factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.blockNetworkLoads = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.setGeolocationEnabled(false)
                    isVerticalScrollBarEnabled = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                            if (request.url.scheme == "data") null else WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                    }
                    addJavascriptInterface(GameBridge(host), "SenfoHost")
                    loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                    web = this
                }
            },
            update = { w -> if (w.tag != html) { w.tag = html; w.loadDataWithBaseURL(null, html, "text/html", "utf-8", null) } },
        )
    }
}

/** The only door out of a game: score, haptics, game over. Everything else is ignored. */
class GameBridge(private val host: AndroidHost) {
    @JavascriptInterface
    fun post(json: String) {
        val o = runCatching { JSONObject(json.take(2000)) }.getOrNull() ?: return
        when (o.optString("type")) {
            "haptic" -> host.haptic("tick")
            "win" -> { host.haptic("success"); host.toast("You win! 🎉") }
            "over" -> host.haptic("heavy")
            "error" -> host.toast("The game hit a snag: " + o.optJSONObject("data")?.optString("message").orEmpty().take(80))
        }
    }
}
