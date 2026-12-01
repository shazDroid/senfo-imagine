package app.senfo.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.senfo.runtime.HostBridge
import kotlinx.coroutines.*
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * The kernel's bridge from generated apps to the phone. Apps never touch Android APIs:
 * every call lands here, where permissions are checked and results are plain maps.
 */
class AndroidHost(private val ctx: Context) : HostBridge {
    @Volatile var activity: MainActivity? = null
    var onAsk: (String) -> Unit = {}
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val pendingSpeech = ArrayList<String>()
    private val notifyIds = AtomicInteger(100)

    override fun toast(message: String) { main.post { Toast.makeText(ctx, message.take(200), Toast.LENGTH_SHORT).show() } }

    override fun haptic(kind: String) {
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
        if (v == null || !v.hasVibrator()) return
        val effect = if (Build.VERSION.SDK_INT >= 29) when (kind) {
            "success", "heavy" -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            "error" -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
            else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        } else VibrationEffect.createOneShot(if (kind == "heavy") 40 else 15, VibrationEffect.DEFAULT_AMPLITUDE)
        runCatching { v.vibrate(effect) }
    }

    override fun openUrl(url: String) {
        val u = Uri.parse(url)
        if (u.scheme !in setOf("https", "geo", "tel", "mailto")) return
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast("No app can open that") }
    }

    override fun copy(text: String) {
        main.post { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Senfo", text)); toast("Copied") }
    }

    override fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        runCatching { ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun speak(text: String) {
        main.post {
            if (tts == null) tts = TextToSpeech(ctx) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) { tts?.language = Locale.getDefault(); pendingSpeech.forEach { say(it) }; pendingSpeech.clear() }
            }
            if (ttsReady) say(text) else pendingSpeech += text
        }
    }
    private fun say(t: String) { tts?.speak(t.take(3900), TextToSpeech.QUEUE_FLUSH, null, "senfo") }

    /** Speech to text, once. Uses the phone's own recognizer; returns null on silence, error or no permission. */
    override suspend fun listen(prompt: String?, lang: String?): String? {
        if (!granted("mic") && !request("mic", prompt ?: "to hear you")) return null
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { toast("Speech recognition isn't available on this phone"); return null }
        return withTimeoutOrNull(20_000) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<String?> { cont ->
                    val sr = SpeechRecognizer.createSpeechRecognizer(ctx)
                    fun done(v: String?) { if (cont.isActive) cont.resume(v); main.post { runCatching { sr.destroy() } } }
                    sr.setRecognitionListener(object : RecognitionListener {
                        override fun onResults(b: Bundle?) = done(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                        override fun onError(error: Int) = done(null)
                        override fun onReadyForSpeech(p: Bundle?) { haptic("tick") }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rms: Float) {}
                        override fun onBufferReceived(b: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(b: Bundle?) {}
                        override fun onEvent(type: Int, b: Bundle?) {}
                    })
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang ?: Locale.getDefault().toLanguageTag())
                    sr.startListening(i)
                    cont.invokeOnCancellation { main.post { runCatching { sr.destroy() } } }
                }
            }
        }
    }

    override fun ask(prompt: String) { main.post { onAsk(prompt) } }

    override fun notify(title: String, text: String, delaySeconds: Long, everySeconds: Long) {
        if (everySeconds > 0) { Reminders.schedule(ctx, title, text, delaySeconds.coerceAtLeast(60), everySeconds); return }
        if (delaySeconds <= 0) { NotifyReceiver.show(ctx, notifyIds.incrementAndGet(), title, text); return }
        val i = Intent(ctx, NotifyReceiver::class.java).putExtra("title", title).putExtra("text", text).putExtra("id", notifyIds.incrementAndGet())
        val pi = PendingIntent.getBroadcast(ctx, i.getIntExtra("id", 0), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // Inexact alarm: no special permission needed; Android may shift it by a few minutes to save battery.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delaySeconds * 1000, pi)
    }

    override fun stopNotify(title: String) = Reminders.cancel(ctx, title)

    // ---------- permissions ----------
    private fun permissionsFor(cap: String): List<String> = when {
        cap == "camera" -> listOf(Manifest.permission.CAMERA)
        cap == "location" -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        cap == "mic" -> listOf(Manifest.permission.RECORD_AUDIO)
        cap == "notifications" && Build.VERSION.SDK_INT >= 33 -> listOf(Manifest.permission.POST_NOTIFICATIONS)
        cap == "sensor:steps" && Build.VERSION.SDK_INT >= 29 -> listOf(Manifest.permission.ACTIVITY_RECOGNITION)
        else -> emptyList()
    }

    fun granted(cap: String) = permissionsFor(cap).let { p -> p.isEmpty() || p.any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED } }

    override suspend fun request(capability: String, reason: String): Boolean {
        if (capability.startsWith("sensor:") && sensorType(capability.removePrefix("sensor:")).none { sm.getDefaultSensor(it) != null }) return false
        if (granted(capability)) return true
        val act = activity ?: return false
        return act.requestPermissions(permissionsFor(capability))
    }

    // ---------- location ----------
    @SuppressLint("MissingPermission")
    override suspend fun location(): Map<String, Any?>? {
        if (!granted("location")) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = lm.getProviders(true)
        var best: Location? = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 15 * 60_000 }.maxByOrNull { it.time }
        if (best == null) {
            val provider = when {
                LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
                LocationManager.GPS_PROVIDER in providers -> LocationManager.GPS_PROVIDER
                else -> providers.firstOrNull()
            } ?: return null
            best = withTimeoutOrNull(12_000) {
                suspendCancellableCoroutine<Location?> { cont ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        lm.getCurrentLocation(provider, null, ctx.mainExecutor) { l: Location? -> if (cont.isActive) cont.resume(l) }
                    } else {
                        @Suppress("DEPRECATION")
                        lm.requestSingleUpdate(provider, android.location.LocationListener { l: Location -> if (cont.isActive) cont.resume(l) }, Looper.getMainLooper())
                    }
                }
            } ?: providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        }
        val l = best ?: return null
        val city = withContext(Dispatchers.IO) { cityOf(l.latitude, l.longitude) }
        return mapOf("lat" to l.latitude, "lon" to l.longitude, "accuracy" to l.accuracy.toDouble(), "city" to city)
    }

    private suspend fun cityOf(lat: Double, lon: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(ctx, Locale.getDefault())
        val a = if (Build.VERSION.SDK_INT >= 33) withTimeoutOrNull(5000) {
            suspendCancellableCoroutine<android.location.Address?> { cont -> g.getFromLocation(lat, lon, 1, Geocoder.GeocodeListener { list -> if (cont.isActive) cont.resume(list.firstOrNull()) }) }
        } else @Suppress("DEPRECATION") g.getFromLocation(lat, lon, 1)?.firstOrNull()
        a?.locality ?: a?.subAdminArea ?: a?.adminArea
    }.getOrNull()

    // ---------- sensors ----------
    private val sm by lazy { ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager }

    private fun sensorType(name: String): List<Int> = when (name.lowercase()) {
        "accelerometer", "tilt", "motion", "shake" -> listOf(Sensor.TYPE_ACCELEROMETER)
        "gyroscope", "gyro", "rotation" -> listOf(Sensor.TYPE_GYROSCOPE)
        "light", "lux" -> listOf(Sensor.TYPE_LIGHT)
        "steps", "pedometer", "step" -> listOf(Sensor.TYPE_STEP_COUNTER)
        "compass", "heading", "magnetometer", "magnetic" -> listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD)
        "proximity" -> listOf(Sensor.TYPE_PROXIMITY)
        "pressure", "barometer", "altitude" -> listOf(Sensor.TYPE_PRESSURE)
        else -> emptyList()
    }

    override fun sensor(name: String, hz: Double, onValue: (Map<String, Any?>) -> Unit): AutoCloseable? {
        val types = sensorType(name)
        val sensors = types.map { sm.getDefaultSensor(it) ?: return null }
        if (types.contains(Sensor.TYPE_STEP_COUNTER) && !granted("sensor:steps")) return null
        val minGapMs = (1000.0 / hz.coerceIn(0.5, 60.0)).toLong()
        var last = 0L
        var stepBase = -1f
        val grav = FloatArray(3); val mag = FloatArray(3); var haveG = false; var haveM = false
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            override fun onSensorChanged(e: SensorEvent) {
                val v = e.values
                val out: Map<String, Any?> = when (e.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> {
                        if (name.lowercase() in setOf("compass", "heading", "magnetometer", "magnetic")) { v.copyInto(grav, 0, 0, 3); haveG = true; return }
                        // Phone x points right; report "tilt right" as positive like a game expects.
                        mapOf("x" to -v[0].toDouble(), "y" to v[1].toDouble(), "z" to v[2].toDouble(), "g" to Math.sqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble()) / 9.81)
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        v.copyInto(mag, 0, 0, 3); haveM = true
                        if (!haveG) return
                        val r = FloatArray(9); val o = FloatArray(3)
                        if (!SensorManager.getRotationMatrix(r, null, grav, mag)) return
                        SensorManager.getOrientation(r, o)
                        val deg = (Math.toDegrees(o[0].toDouble()) + 360) % 360
                        mapOf("heading" to deg, "dir" to listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((deg + 22.5) / 45).toInt() % 8])
                    }
                    Sensor.TYPE_GYROSCOPE -> mapOf("x" to v[0].toDouble(), "y" to v[1].toDouble(), "z" to v[2].toDouble())
                    Sensor.TYPE_LIGHT -> mapOf("lux" to v[0].toDouble())
                    Sensor.TYPE_STEP_COUNTER -> { if (stepBase < 0) stepBase = v[0]; mapOf("steps" to (v[0] - stepBase).toDouble(), "sinceBoot" to v[0].toDouble()) }
                    Sensor.TYPE_PROXIMITY -> mapOf("cm" to v[0].toDouble(), "near" to (v[0] < (e.sensor.maximumRange.coerceAtMost(5f))))
                    Sensor.TYPE_PRESSURE -> mapOf("hPa" to v[0].toDouble(), "altitude" to SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, v[0]).toDouble())
                    else -> return
                }
                val now = SystemClock.elapsedRealtime()
                if (now - last < minGapMs && e.sensor.type != Sensor.TYPE_STEP_COUNTER) return
                last = now
                onValue(out)
            }
        }
        val period = (1_000_000 / hz.coerceIn(0.5, 60.0)).toInt()
        sensors.forEach { sm.registerListener(listener, it, period) }
        return AutoCloseable { sm.unregisterListener(listener) }
    }

    override suspend fun pickText(mime: String): String? = activity?.pickText(mime)

    fun shutdown() { tts?.shutdown(); tts = null }

    companion object {
        const val CHANNEL = "senfo_reminders"
        fun channel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, ctx.getString(app.senfo.R.string.channel_reminders), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}

/**
 * Repeating reminders ("drink water every 2 hours"). One per title, so asking again replaces it instead of
 * doubling up. Kept in a small prefs file so they come back after a reboot. Inexact on purpose: no exact-alarm
 * permission, and Android batches them to save battery (at least every 15 minutes).
 */
object Reminders {
    private const val PREFS = "senfo-reminders"

    private fun id(title: String) = 0x5E000000 or (title.trim().lowercase().hashCode() and 0x00FFFFFF)

    private fun intent(ctx: Context, title: String, text: String) =
        PendingIntent.getBroadcast(ctx, id(title), Intent(ctx, NotifyReceiver::class.java).putExtra("title", title).putExtra("text", text).putExtra("id", id(title)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun schedule(ctx: Context, title: String, text: String, firstSeconds: Long, everySeconds: Long) {
        val every = everySeconds.coerceAtLeast(15 * 60L) * 1000
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + firstSeconds * 1000, every, intent(ctx, title, text))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(title, "$every\u0000$text").apply()
    }

    fun cancel(ctx: Context, title: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val text = prefs.getString(title, null)?.substringAfter('\u0000') ?: ""
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(intent(ctx, title, text))
        prefs.edit().remove(title).apply()
    }

    /** After a reboot every alarm is gone; put the saved ones back. */
    fun restore(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.forEach { (title, v) ->
            val (every, text) = (v as? String)?.split('\u0000', limit = 2)?.takeIf { it.size == 2 } ?: return@forEach
            schedule(ctx, title, text, (every.toLongOrNull() ?: return@forEach) / 1000, every.toLong() / 1000)
        }
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Reminders.restore(context)
    }
}

class NotifyReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        show(context, intent.getIntExtra("id", 1), intent.getStringExtra("title") ?: "Senfo", intent.getStringExtra("text") ?: "")
    }

    companion object {
        fun show(ctx: Context, id: Int, title: String, text: String) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, AndroidHost.CHANNEL).setSmallIcon(app.senfo.R.drawable.ic_notify)
                .setContentTitle(title.take(80)).setContentText(text.take(200)).setAutoCancel(true).setContentIntent(open).build()
            ctx.getSystemService(NotificationManager::class.java).notify(id, n)
        }
    }
}
