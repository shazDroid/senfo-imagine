package app.senfo.harness

import app.senfo.memory.SqlDb

/** What a self-change touched. App edits by the user stay in the app history, not here. */
enum class ChangeKind { PACK, PLUGIN, CAPABILITY, LESSON, SKILL, PATTERN, BLUEPRINT, REVERT, HEAL, NIGHTLY }

/** Who proposed a change. */
enum class Author { USER, MAIN, PLANNER, HEALER, NIGHTLY, SERVER }

object ChangeStatus {
    const val PROPOSED = "proposed"; const val TESTING = "testing"; const val LIVE = "live"
    const val REJECTED = "rejected"; const val ROLLED_BACK = "rolled_back"; const val SUPERSEDED = "superseded"
}

object Rel {
    const val SUPERSEDES = "SUPERSEDES"; const val REVERTS = "REVERTS"; const val DEPENDS_ON = "DEPENDS_ON"; const val FIXES = "FIXES"
    const val CAUSED = "CAUSED"; const val REUSES = "REUSES"; const val TRIGGERED_BY = "TRIGGERED_BY"
}

/** Result of the tests and safety gate for one change. */
data class GateReport(val passed: Int, val total: Int, val notes: List<String> = emptyList()) {
    val ok get() = passed == total && total >= 0
    fun line() = if (total == 0) "no tests" else "$passed of $total tests passed" + (if (notes.isEmpty()) "" else " (${notes.joinToString("; ")})")
}

data class ChangeRow(
    val id: String, val ts: Long, val kind: ChangeKind, val target: String, val beforeHash: String?, val afterHash: String?,
    val parentId: String?, val author: Author, val reason: String, val evidence: List<String>, val status: String,
    val gate: String?, val costTokens: Long, val summary: String,
)

data class Incident(val id: String, val ts: Long, val signature: String, val severity: String, val component: String, val status: String, val healedBy: String?, val count: Long)

/**
 * The change graph: every self-change Senfo makes (packs, plugins, lessons, patterns, heals) as a node
 * with what changed, why, who proposed it, its test report and before/after numbers. Versions are stored
 * once by hash, so rollback is a pointer flip and never needs a download. The timeline screen is this
 * graph sorted by time; Undo writes a REVERTS change instead of deleting history.
 *
 * Each target ("harness.pack", "plugin:voice", "lesson:l12") has one live head. Kinds that need to act
 * when a head moves (swap the active pack, flip a lesson's status) register an applier with [onApply].
 */
class ChangeLog(private val db: SqlDb, private val clock: () -> Long = System::currentTimeMillis) {
    private val appliers = HashMap<ChangeKind, (target: String, hash: String?) -> Unit>()
    private var seq = 0

    init { db.tx { TABLES.forEach { db.exec(it) } } }

    fun onApply(kind: ChangeKind, apply: (target: String, hash: String?) -> Unit) { appliers[kind] = apply }

    // ---- blobs ----
    fun putBlob(kind: String, body: String): String {
        val h = HarnessPack.sha256(body).take(24)
        db.exec("INSERT OR IGNORE INTO blobs(hash, kind, body, size, at) VALUES(?,?,?,?,?)", h, kind, body, body.length.toLong(), clock())
        return h
    }
    fun blob(hash: String?): String? = hash?.let { db.query("SELECT body FROM blobs WHERE hash = ?", it).firstOrNull()?.get("body")?.toString() }

    // ---- heads ----
    fun head(target: String): String? = db.query("SELECT hash FROM heads WHERE target = ?", target).firstOrNull()?.get("hash")?.toString()
    private fun headChange(target: String): String? = db.query("SELECT change_id FROM heads WHERE target = ?", target).firstOrNull()?.get("change_id")?.toString()
    private fun setHead(target: String, changeId: String, hash: String?) =
        db.exec("INSERT OR REPLACE INTO heads(target, change_id, hash) VALUES(?,?,?)", target, changeId, hash)

    /** Every target's live version, for the rescue harness's last-known-good snapshot. */
    fun heads(): Map<String, String> = db.query("SELECT target, hash FROM heads").associate { it["target"].toString() to (it["hash"]?.toString() ?: "") }

    /** Seeds a target with its factory version so the first real change has something to revert to. */
    fun seed(kind: ChangeKind, target: String, body: String, reason: String = "factory version") {
        if (headChange(target) != null) return
        val h = putBlob(kind.name.lowercase(), body)
        val id = insert(kind, target, null, h, null, Author.SERVER, reason, listOf(SEED), ChangeStatus.LIVE, null)
        setHead(target, id, h)
    }

    // ---- lifecycle ----
    fun propose(kind: ChangeKind, target: String, after: String?, reason: String, evidence: List<String> = emptyList(),
                author: Author = Author.MAIN, triggeredBy: String? = null, dependsOn: List<String> = emptyList(), costTokens: Long = 0): String = db.tx {
        val afterHash = after?.let { putBlob(kind.name.lowercase(), it) }
        val id = insert(kind, target, head(target), afterHash, headChange(target), author, reason, evidence, ChangeStatus.PROPOSED, null, costTokens)
        triggeredBy?.let { edge(id, Rel.TRIGGERED_BY, it) }
        dependsOn.forEach { edge(id, Rel.DEPENDS_ON, it) }
        id
    }

    fun markTesting(id: String) = setStatus(id, ChangeStatus.TESTING)

    /** Makes a change live: its version becomes the target's head and the old head is superseded. */
    fun markLive(id: String, gate: GateReport = GateReport(0, 0)): Unit = db.tx {
        val c = get(id) ?: error("no change $id")
        val prev = headChange(c.target)
        if (prev != null && prev != id) {
            edge(id, Rel.SUPERSEDES, prev)
            db.exec("UPDATE changes SET status = ? WHERE id = ? AND status = ?", ChangeStatus.SUPERSEDED, prev, ChangeStatus.LIVE)
        }
        db.exec("UPDATE changes SET status = ?, gate_report = ?, before_hash = ? WHERE id = ?", ChangeStatus.LIVE, gate.line().takeIf { gate.total > 0 }, head(c.target), id)
        setHead(c.target, id, c.afterHash)
        appliers[c.kind]?.invoke(c.target, c.afterHash)
    }

    fun reject(id: String, gate: GateReport) =
        db.exec("UPDATE changes SET status = ?, gate_report = ? WHERE id = ?", ChangeStatus.REJECTED, gate.line(), id)

    /**
     * Undoes a live change: writes a REVERTS change, points the target back at the version that was live
     * before it, and re-runs the kind's applier. History is never deleted.
     */
    fun revert(id: String, why: String, author: Author = Author.USER): Result<String> = runCatching {
        db.tx {
            val c = get(id) ?: error("no change $id")
            check(c.status == ChangeStatus.LIVE) { "only a live change can be undone (this one is ${c.status})" }
            check(headChange(c.target) == id) { "a newer change to ${c.target} is live; undo that first" }
            val undid = c.summary.removeSuffix(" (you asked)").trimEnd('.').removePrefix("Lesson: ").replaceFirstChar { it.lowercase() }
            val rid = insert(ChangeKind.REVERT, c.target, c.afterHash, c.beforeHash, id, author, why, emptyList(), ChangeStatus.LIVE, null,
                summaryOverride = "Undid this: $undid." + if (author == Author.USER) "" else " (${why.trim().trimEnd('.')})")
            edge(rid, Rel.REVERTS, id)
            db.exec("UPDATE changes SET status = ? WHERE id = ?", ChangeStatus.ROLLED_BACK, id)
            // the version that was live before becomes live again
            val restored = db.query("SELECT id FROM changes WHERE target = ? AND after_hash IS ? AND id != ? AND status = ? ORDER BY ts DESC, rowid DESC LIMIT 1",
                c.target, c.beforeHash, id, ChangeStatus.SUPERSEDED).firstOrNull()?.get("id")?.toString()
            restored?.let { db.exec("UPDATE changes SET status = ? WHERE id = ?", ChangeStatus.LIVE, it) }
            setHead(c.target, restored ?: rid, c.beforeHash)
            appliers[c.kind]?.invoke(c.target, c.beforeHash)
            rid
        }
    }

    /** The newest live change to [target], for "roll back the last one". */
    fun latestLive(target: String): ChangeRow? = headChange(target)?.let(::get)?.takeIf { it.status == ChangeStatus.LIVE && it.kind != ChangeKind.REVERT && SEED !in it.evidence }

    // ---- incidents and blame ----
    /** Records a failure. Repeats of the same signature (component + error type + first frame) group into one incident. */
    fun incident(component: String, errorType: String, firstFrame: String = "", severity: String = "error"): String = db.tx {
        val sig = HarnessPack.sha256("$component|$errorType|$firstFrame").take(16)
        val open = db.query("SELECT id FROM incidents WHERE signature = ? AND status = 'open'", sig).firstOrNull()?.get("id")?.toString()
        if (open != null) { db.exec("UPDATE incidents SET count = count + 1, last_ts = ? WHERE id = ?", clock(), open); open }
        else {
            val id = "i" + newId()
            db.exec("INSERT INTO incidents(id, ts, last_ts, signature, severity, component, status, healed_by, count) VALUES(?,?,?,?,?,?,'open',NULL,1)",
                id, clock(), clock(), sig, severity, component)
            suspects(id).firstOrNull()?.let { edge(it, Rel.CAUSED, id) }
            id
        }
    }

    fun incidents(openOnly: Boolean = false): List<Incident> =
        db.query("SELECT * FROM incidents" + (if (openOnly) " WHERE status = 'open'" else "") + " ORDER BY ts DESC").map {
            Incident(it["id"].toString(), num(it["ts"]), it["signature"].toString(), it["severity"].toString(), it["component"].toString(),
                it["status"].toString(), it["healed_by"]?.toString(), num(it["count"]))
        }

    /** Changes that went live before the incident was first seen and touch its component, newest first. */
    fun suspects(incidentId: String): List<String> {
        val inc = db.query("SELECT ts, component FROM incidents WHERE id = ?", incidentId).firstOrNull() ?: return emptyList()
        val comp = inc["component"].toString(); val ts = num(inc["ts"])
        // anything that was live at some point before the incident (it may have been replaced or undone since)
        return db.query("SELECT id, target FROM changes WHERE ts <= ? AND status IN (?, ?, ?) AND kind != ? AND evidence IS NOT ? ORDER BY ts DESC, rowid DESC",
            ts, ChangeStatus.LIVE, ChangeStatus.SUPERSEDED, ChangeStatus.ROLLED_BACK, ChangeKind.REVERT.name, SEED)
            .filter { touches(it["target"].toString(), comp) }.map { it["id"].toString() }
    }

    fun heal(incidentId: String, byChange: String) = db.tx {
        db.exec("UPDATE incidents SET status = 'healed', healed_by = ? WHERE id = ?", byChange, incidentId)
        edge(byChange, Rel.FIXES, incidentId)
    }

    // ---- metrics ----
    fun recordMetrics(changeId: String, window: String, n: Long, success: Long, repairs: Long = 0, crashes: Long = 0, p50Ms: Long = 0, tokens: Long = 0) =
        db.exec("INSERT OR REPLACE INTO change_metrics(change_id, win, n, success, repairs, crashes, p50_ms, tokens) VALUES(?,?,?,?,?,?,?,?)",
            changeId, window, n, success, repairs, crashes, p50Ms, tokens)

    fun metrics(changeId: String): Map<String, Map<String, Any?>> =
        db.query("SELECT * FROM change_metrics WHERE change_id = ?", changeId).associateBy { it["win"].toString() }

    // ---- reading ----
    fun get(id: String): ChangeRow? = db.query("SELECT * FROM changes WHERE id = ?", id).firstOrNull()?.let(::toRow)
    fun edges(id: String): List<Triple<String, String, String>> =
        db.query("SELECT * FROM change_edges WHERE src = ? OR dst = ?", id, id).map { Triple(it["src"].toString(), it["rel"].toString(), it["dst"].toString()) }

    fun timeline(limit: Int = 50, before: Long? = null): List<ChangeRow> =
        (if (before == null) db.query("SELECT * FROM changes WHERE evidence IS NOT ? ORDER BY ts DESC, rowid DESC LIMIT ?", SEED, limit.toLong())
        else db.query("SELECT * FROM changes WHERE evidence IS NOT ? AND ts < ? ORDER BY ts DESC, rowid DESC LIMIT ?", SEED, before, limit.toLong()))
            .map(::toRow)

    /** A compact history of one part for the model: last 5 changes with their scores, plus open incidents. */
    fun digest(target: String, maxTokens: Int = 200): String {
        val rows = db.query("SELECT * FROM changes WHERE target = ? ORDER BY ts DESC, rowid DESC LIMIT 5", target).map(::toRow)
        val lines = ArrayList<String>()
        lines += "history $target (head ${head(target)?.take(8) ?: "none"})"
        rows.forEach { r ->
            val m = metrics(r.id); val after = m["after"]
            val score = after?.let { a -> " ok ${pct(a["success"], a["n"])}" } ?: ""
            lines += "- ${r.status} ${r.kind.name.lowercase()} by ${r.author.name.lowercase()}: ${r.reason.take(60)}$score"
        }
        incidents(true).filter { touches(target, it.component) }.take(3).forEach { lines += "- open incident ${it.component} x${it.count}" }
        val out = StringBuilder()
        for (l in lines) { if ((out.length + l.length) / 4 > maxTokens) break; out.appendLine(l) }
        return out.toString().trimEnd()
    }

    // ---- internals ----
    private fun insert(kind: ChangeKind, target: String, before: String?, after: String?, parent: String?, author: Author, reason: String,
                       evidence: List<String>, status: String, gate: String?, costTokens: Long = 0, summaryOverride: String? = null): String {
        val id = "c" + newId()
        val summary = summaryOverride ?: summarize(kind, kind, target, author, reason)
        db.exec("INSERT INTO changes(id, ts, kind, target, before_hash, after_hash, parent_id, author, reason, evidence, status, gate_report, cost_tokens, summary) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            id, clock(), kind.name, target, before, after, parent, author.name, reason, evidence.joinToString(","), status, gate, costTokens, summary)
        return id
    }

    private fun edge(src: String, rel: String, dst: String) =
        db.exec("INSERT OR IGNORE INTO change_edges(src, rel, dst) VALUES(?,?,?)", src, rel, dst)

    private fun setStatus(id: String, s: String) = db.exec("UPDATE changes SET status = ? WHERE id = ?", s, id)

    private val salt = java.util.UUID.randomUUID().toString().take(4)
    private fun newId(): String = java.lang.Long.toString(clock(), 36) + salt + (++seq)

    private fun toRow(r: Map<String, Any?>) = ChangeRow(
        r["id"].toString(), num(r["ts"]), ChangeKind.valueOf(r["kind"].toString()), r["target"].toString(), r["before_hash"]?.toString(),
        r["after_hash"]?.toString(), r["parent_id"]?.toString(), Author.valueOf(r["author"].toString()), r["reason"]?.toString() ?: "",
        r["evidence"]?.toString()?.split(',')?.filter { it.isNotBlank() } ?: emptyList(), r["status"].toString(), r["gate_report"]?.toString(),
        num(r["cost_tokens"]), r["summary"]?.toString() ?: "",
    )

    companion object {
        /** Marks a target's factory version: kept for rollback, hidden from the timeline, never undoable. */
        const val SEED = "seed"
        val TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS blobs(hash TEXT PRIMARY KEY, kind TEXT, body TEXT NOT NULL, size INTEGER, at INTEGER)",
            "CREATE TABLE IF NOT EXISTS changes(id TEXT PRIMARY KEY, ts INTEGER NOT NULL, kind TEXT NOT NULL, target TEXT NOT NULL, before_hash TEXT, after_hash TEXT, parent_id TEXT, author TEXT NOT NULL, reason TEXT, evidence TEXT, status TEXT NOT NULL, gate_report TEXT, cost_tokens INTEGER DEFAULT 0, summary TEXT)",
            "CREATE INDEX IF NOT EXISTS changes_target ON changes(target, ts)",
            "CREATE INDEX IF NOT EXISTS changes_ts ON changes(ts)",
            "CREATE TABLE IF NOT EXISTS change_edges(src TEXT NOT NULL, rel TEXT NOT NULL, dst TEXT NOT NULL, PRIMARY KEY(src, rel, dst))",
            "CREATE TABLE IF NOT EXISTS change_metrics(change_id TEXT NOT NULL, win TEXT NOT NULL, n INTEGER, success INTEGER, repairs INTEGER, crashes INTEGER, p50_ms INTEGER, tokens INTEGER, PRIMARY KEY(change_id, win))",
            "CREATE TABLE IF NOT EXISTS incidents(id TEXT PRIMARY KEY, ts INTEGER, last_ts INTEGER, signature TEXT, severity TEXT, component TEXT, status TEXT, healed_by TEXT, count INTEGER DEFAULT 1)",
            "CREATE TABLE IF NOT EXISTS heads(target TEXT PRIMARY KEY, change_id TEXT NOT NULL, hash TEXT)",
        )

        /** A change to "plugin:voice" touches incidents in "plugin:voice" or "plugin:voice/listen"; a pack change touches the harness. */
        fun touches(target: String, component: String) =
            target == component || component.startsWith("$target/") || component.startsWith("$target.") || target.startsWith("$component/") ||
                (target == "harness.pack" && component.startsWith("harness"))

        private fun num(v: Any?) = (v as? Number)?.toLong() ?: v?.toString()?.toLongOrNull() ?: 0L
        private fun pct(s: Any?, n: Any?): String { val nn = num(n); return if (nn == 0L) "n/a" else "${(num(s) * 1000 / nn) / 10.0}%" }

        /** One plain sentence per change, from a template (no model call). */
        fun summarize(kind: ChangeKind, about: ChangeKind, target: String, author: Author, reason: String): String {
            val what = target.substringAfter(':').replace('-', ' ')
            val why = reason.trim().trimEnd('.').let { if (it.isBlank()) "" else " because $it" }
            return when (kind) {
                ChangeKind.PACK -> "Updated the harness rules$why."
                ChangeKind.PLUGIN -> "Changed the $what plugin$why."
                ChangeKind.CAPABILITY -> "Switched $what$why."
                ChangeKind.LESSON -> "Lesson: ${reason.trim().trimEnd('.')}."
                ChangeKind.SKILL -> "Saved a skill: $what$why."
                ChangeKind.PATTERN -> "Learned a shortcut: ${reason.trim().trimEnd('.')}."
                ChangeKind.BLUEPRINT -> "Updated the $what blueprint$why."
                ChangeKind.REVERT -> "Undid a ${about.name.lowercase()} change to $what$why."
                ChangeKind.HEAL -> "Repaired $what$why."
                ChangeKind.NIGHTLY -> "Nightly tidy-up$why."
            } + if (author == Author.USER && kind != ChangeKind.REVERT) " (you asked)" else ""
        }
    }
}
