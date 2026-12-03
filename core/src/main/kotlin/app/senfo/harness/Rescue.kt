package app.senfo.harness

import java.io.File

/**
 * The rescue harness: a small, separate path that repairs the main one. Self-changes can never edit it.
 *
 * Its state lives in one plain file next to (not inside) the main database, so a corrupt database or a
 * broken plugin cannot take it down:
 *  - a boot counter, raised at start and cleared after the first good render or 30 healthy seconds.
 *    Two unhealthy starts in a row and the next start opens in safe mode: plugins off, factory pack, lessons off.
 *  - last-known-good heads (target → version hash) captured whenever the app is healthy.
 *  - quarantined changes, which stay off until the user lets them back.
 */
class Rescue(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    enum class Mode { NORMAL, SAFE }

    private val file = File(dir, "senfo-rescue.txt")
    private var boots = 0
    private val lastGood = LinkedHashMap<String, String>()
    private val quarantined = LinkedHashSet<String>()
    var mode: Mode = Mode.NORMAL
        private set

    init { load() }

    /** Call first thing at app start. Returns the mode this run should use. */
    fun onStart(): Mode {
        boots++
        mode = if (boots > SAFE_AFTER) Mode.SAFE else Mode.NORMAL
        save()
        return mode
    }

    /** The app rendered and stayed up: clear the counter and remember what was live as last known good. */
    fun markHealthy(heads: Map<String, String>) {
        boots = 0
        if (mode == Mode.NORMAL) { lastGood.clear(); lastGood.putAll(heads) }
        save()
    }

    fun lastKnownGood(): Map<String, String> = lastGood.toMap()
    fun quarantined(): Set<String> = quarantined.toSet()
    fun release(changeId: String) { quarantined.remove(changeId); save() }
    /** User picked "Reset upgrades" or a repair finished: leave safe mode on the next start. */
    fun leaveSafeMode() { boots = 0; mode = Mode.NORMAL; save() }

    /**
     * Finds the change that breaks startup. Turns candidates back on newest first, running the smoke test
     * after each, until it fails again. That change is quarantined; the rest stay on. Pure: the caller
     * decides what "enabled" means (plugins loaded, lessons on, pack swapped) inside [smoke].
     */
    suspend fun bisect(candidatesNewestFirst: List<String>, smoke: suspend (enabled: Set<String>) -> Boolean): BisectResult {
        val on = LinkedHashSet<String>()
        var runs = 0
        for (c in candidatesNewestFirst) {
            if (c in quarantined) continue
            on += c; runs++
            if (!smoke(on)) {
                on -= c
                quarantined += c; save()
                return BisectResult(c, on.toList(), runs)
            }
        }
        return BisectResult(null, on.toList(), runs)
    }

    data class BisectResult(val culprit: String?, val restored: List<String>, val smokeRuns: Int)

    // ---- file ----
    private fun load() {
        if (!file.exists()) return
        runCatching {
            file.readLines().forEach { line ->
                val (k, v) = line.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                when {
                    k == "boots" -> boots = v.toIntOrNull() ?: 0
                    k.startsWith("good.") -> lastGood[k.removePrefix("good.")] = v
                    k == "quarantine" -> v.split(',').filter { it.isNotBlank() }.forEach { quarantined += it }
                }
            }
        }.onFailure { boots = SAFE_AFTER } // an unreadable rescue file is itself a reason for caution
    }

    private fun save() {
        dir.mkdirs()
        val tmp = File(dir, "senfo-rescue.tmp")
        tmp.writeText(buildString {
            appendLine("boots=$boots")
            appendLine("at=${clock()}")
            lastGood.forEach { (k, v) -> appendLine("good.$k=$v") }
            appendLine("quarantine=${quarantined.joinToString(",")}")
        })
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    companion object { const val SAFE_AFTER = 2 }
}

/**
 * Keeps the last 3 nightly copies of the database file and restores the newest good one when the
 * integrity check fails. Copies are plain files so restoring needs nothing from the database itself.
 */
class DbBackups(private val dbFile: File, private val dir: File, private val keep: Int = 3, private val clock: () -> Long = System::currentTimeMillis) {
    fun backup(): File? {
        if (!dbFile.exists()) return null
        dir.mkdirs()
        val out = File(dir, "senfo-${clock()}.db")
        dbFile.copyTo(out, overwrite = true)
        copies().drop(keep).forEach { it.delete() }
        return out
    }

    fun copies(): List<File> = dir.listFiles { f -> f.name.startsWith("senfo-") && f.name.endsWith(".db") }?.sortedByDescending { it.name.removePrefix("senfo-").removeSuffix(".db").toLongOrNull() ?: 0 } ?: emptyList()

    /** Replaces the database with the newest copy that passes [isGood]. Returns the copy used, or null. */
    fun restore(isGood: (File) -> Boolean): File? {
        val good = copies().firstOrNull(isGood) ?: return null
        good.copyTo(dbFile, overwrite = true)
        listOf("-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
        return good
    }
}
