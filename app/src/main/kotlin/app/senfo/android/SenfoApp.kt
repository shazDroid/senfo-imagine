package app.senfo.android

import android.app.Application
import android.content.Context
import androidx.work.*
import app.senfo.BuildConfig
import app.senfo.agent.ProxyModelClient
import app.senfo.harness.CrashLog
import app.senfo.harness.DbBackups
import app.senfo.harness.LessonBook
import app.senfo.harness.Rescue
import app.senfo.memory.Memory
import app.senfo.runtime.OkHttpFetcher
import app.senfo.runtime.QuickJsEngine
import app.senfo.shell.Session
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import java.util.concurrent.TimeUnit

/** Wires the platform-free [Session] to Android: SQLite, Keystore, sensors, QuickJS, the proxy. */
class SenfoApp : Application() {
    lateinit var host: AndroidHost; private set
    lateinit var session: Session; private set
    lateinit var platformUi: AndroidPlatformUi; private set
    lateinit var crashes: CrashLog; private set

    override fun onCreate() {
        super.onCreate()
        // Rescue harness first: it lives in its own file and works even when everything else is broken.
        val rescue = Rescue(filesDir)
        crashes = CrashLog(filesDir)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> crashes.record(e, "thread:${t.name}"); previous?.uncaughtException(t, e) }
        checkDatabase()
        val db = AndroidSqlDb(this)
        val memory = Memory(db)
        val lessons = LessonBook(db)
        host = AndroidHost(this)
        platformUi = AndroidPlatformUi(host)
        AndroidHost.channel(this)
        session = Session(
            memory = memory,
            lessons = lessons,
            host = host,
            vault = KeystoreVault(this),
            modelFor = { s -> ProxyModelClient(s.proxyUrl, s.deviceId, s.appToken.ifBlank { null }) },
            scriptFactory = { QuickJsEngine() },
            httpFactory = { secrets -> OkHttpFetcher(secrets = secrets) },
            // A failure inside one background job must never take the whole app down: log it and carry on.
            scope = MainScope() + CoroutineExceptionHandler { _, e -> crashes.record(e, "coroutine") },
            rescue = rescue,
        )
        if (session.settings.value.proxyUrl.isBlank() && BuildConfig.DEFAULT_PROXY.isNotBlank()) {
            session.updateSettings(session.settings.value.copy(proxyUrl = BuildConfig.DEFAULT_PROXY))
        }
        host.onAsk = { session.ask(it) }
        NightlyWorker.schedule(this)
    }

    val backups by lazy { DbBackups(getDatabasePath("senfo.db"), java.io.File(filesDir, "db-backups")) }

    /** If the database fails its integrity check, put back the newest nightly copy that passes. */
    private fun checkDatabase() {
        val path = getDatabasePath("senfo.db")
        if (!path.exists() || intact(path)) return
        backups.restore(::intact)
    }

    private fun intact(f: java.io.File): Boolean = runCatching {
        android.database.sqlite.SQLiteDatabase.openDatabase(f.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA quick_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" }
        }
    }.getOrDefault(false)
}

/** The nightly learning loop: runs once a day while charging and idle. */
class NightlyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? SenfoApp ?: return Result.success()
        return runCatching { app.backups.backup(); app.session.runNightly(); Result.success() }.getOrDefault(Result.retry())
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<NightlyWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true).build()).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("senfo-nightly", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
