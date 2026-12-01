package app.senfo.harness

import app.senfo.memory.SqlDb

/**
 * Things that worked more than once, saved so next time they cost zero or near-zero tokens.
 * Each pattern is promoted through the change graph (so it is on the timeline with Undo), cites its
 * evidence, and is kept by the same win/loss score as lessons. Lookup is exact or keyword: no model.
 */
class PatternLibrary(private val db: SqlDb, private val changes: ChangeLog, private val clock: () -> Long = System::currentTimeMillis) {
    enum class Kind { APP_RECIPE, PLUGIN_RECIPE, REPAIR, ROUTE, COMBINE }
    data class Pattern(val id: String, val kind: Kind, val trigger: String, val body: String, val wins: Int, val losses: Int, val status: String, val change: String?)

    init {
        db.exec("CREATE TABLE IF NOT EXISTS patterns(id TEXT PRIMARY KEY, kind TEXT NOT NULL, trigger TEXT NOT NULL, body TEXT NOT NULL, wins INTEGER DEFAULT 0, losses INTEGER DEFAULT 0, status TEXT NOT NULL, created_by_change TEXT, created INTEGER, last_used INTEGER)")
        db.exec("CREATE TABLE IF NOT EXISTS pattern_seen(kind TEXT NOT NULL, trigger TEXT NOT NULL, body TEXT NOT NULL, n INTEGER DEFAULT 0, evidence TEXT, PRIMARY KEY(kind, trigger, body))")
        changes.onApply(ChangeKind.PATTERN) { target, hash ->
            val st = if (changes.blob(hash) == "on") "live" else "off"
            db.exec("UPDATE patterns SET status = ? WHERE id = ?", st, target.removePrefix("pattern:"))
        }
    }

    /**
     * Counts one more success of the same thing (same failure healed the same way, same phrasing routed the
     * same way). The second time, it becomes a pattern. Returns the pattern id once promoted.
     */
    fun observe(kind: Kind, trigger: String, body: String, evidence: String, promoteAt: Int = 2): String? {
        val t = trigger.trim().lowercase()
        existing(kind, t)?.let { p -> if (p.body == body) { record(p.id, true); return p.id } }
        db.exec("INSERT OR IGNORE INTO pattern_seen(kind, trigger, body, n, evidence) VALUES(?,?,?,0,'')", kind.name, t, body)
        db.exec("UPDATE pattern_seen SET n = n + 1, evidence = substr(evidence || ',' || ?, -400) WHERE kind = ? AND trigger = ? AND body = ?", evidence, kind.name, t, body)
        val row = db.query("SELECT n, evidence FROM pattern_seen WHERE kind = ? AND trigger = ? AND body = ?", kind.name, t, body).firstOrNull() ?: return null
        val n = (row["n"] as Number).toInt()
        if (n < promoteAt) return null
        return promote(kind, t, body, row["evidence"].toString().split(',').filter { it.isNotBlank() })
    }

    private fun promote(kind: Kind, trigger: String, body: String, evidence: List<String>): String {
        enforceCaps()
        val id = "p" + HarnessPack.sha256("$kind|$trigger").take(10)
        val target = "pattern:$id"
        changes.seed(ChangeKind.PATTERN, target, "off", "before this pattern was learned")
        db.exec("INSERT OR REPLACE INTO patterns(id, kind, trigger, body, wins, losses, status, created_by_change, created, last_used) VALUES(?,?,?,?,0,0,'live',NULL,?,?)",
            id, kind.name, trigger, body, clock(), clock())
        val cid = changes.propose(ChangeKind.PATTERN, target, "on", "${label(kind)} worked ${evidence.size} times: ${trigger.take(50)}", evidence, Author.NIGHTLY)
        changes.markLive(cid)
        db.exec("UPDATE patterns SET created_by_change = ? WHERE id = ?", cid, id)
        return id
    }

    fun existing(kind: Kind, trigger: String): Pattern? =
        db.query("SELECT * FROM patterns WHERE kind = ? AND trigger = ? AND status = 'live'", kind.name, trigger.trim().lowercase()).firstOrNull()?.let(::row)

    /** Keyword match for recipes: every trigger word present in the request. */
    fun match(kind: Kind, text: String): Pattern? {
        val words = text.lowercase().split(Regex("\\W+")).toSet()
        return all(kind).filter { p -> p.trigger.split(' ').filter { it.length > 2 }.let { tw -> tw.isNotEmpty() && tw.all { it in words } } }
            .maxByOrNull { it.wins - it.losses }?.also { db.exec("UPDATE patterns SET last_used = ? WHERE id = ?", clock(), it.id) }
    }

    fun all(kind: Kind? = null): List<Pattern> =
        (if (kind == null) db.query("SELECT * FROM patterns WHERE status = 'live'") else db.query("SELECT * FROM patterns WHERE status = 'live' AND kind = ?", kind.name)).map(::row)

    /** Bandit bookkeeping: a pattern that keeps losing is switched off through the change graph. */
    fun record(id: String, win: Boolean) {
        db.exec(if (win) "UPDATE patterns SET wins = wins + 1, last_used = ? WHERE id = ?" else "UPDATE patterns SET losses = losses + 1, last_used = ? WHERE id = ?", clock(), id)
        val p = db.query("SELECT * FROM patterns WHERE id = ?", id).firstOrNull()?.let(::row) ?: return
        if (p.losses >= 3 && p.losses > p.wins && p.status == "live") {
            changes.markLive(changes.propose(ChangeKind.PATTERN, "pattern:$id", "off", "it failed ${p.losses} times", author = Author.NIGHTLY))
        }
    }

    /** Nightly: archive patterns unused for 60 days and keep at most [MAX] live. */
    fun enforceCaps(): Int {
        var n = 0
        db.query("SELECT id FROM patterns WHERE status = 'live' AND last_used < ?", clock() - 60L * 86_400_000).forEach { db.exec("UPDATE patterns SET status = 'archived' WHERE id = ?", it["id"]); n++ }
        val live = all().sortedWith(compareBy<Pattern> { it.wins - it.losses })
        live.take((live.size - MAX + 1).coerceAtLeast(0)).forEach { db.exec("UPDATE patterns SET status = 'archived' WHERE id = ?", it.id); n++ }
        return n
    }

    private fun row(r: Map<String, Any?>) = Pattern(r["id"].toString(), Kind.valueOf(r["kind"].toString()), r["trigger"].toString(), r["body"].toString(),
        (r["wins"] as Number).toInt(), (r["losses"] as Number).toInt(), r["status"].toString(), r["created_by_change"]?.toString())

    private fun label(k: Kind) = when (k) { Kind.REPAIR -> "this repair"; Kind.ROUTE -> "this route"; Kind.APP_RECIPE -> "this app recipe"; Kind.PLUGIN_RECIPE -> "this plugin recipe"; Kind.COMBINE -> "this combination" }

    companion object { const val MAX = 200 }
}
