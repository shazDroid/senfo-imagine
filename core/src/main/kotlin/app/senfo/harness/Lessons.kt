package app.senfo.harness

import app.senfo.agent.*
import app.senfo.memory.*
import kotlinx.coroutines.flow.collect
import java.util.UUID
import kotlin.random.Random

data class Lesson(
    val id: String, val text: String, val scope: String, val traceIds: List<String>,
    val wins: Int, val losses: Int, val status: String, val created: Long, val lastUsed: Long, val source: String,
)

/**
 * The per-user overlay of short lessons: the fastest of the three learning loops.
 * Safety rules from the harness design are enforced here, in the kernel:
 *  - no trace, no lesson (stops "phantom guardrails");
 *  - lessons are plain guidance and can never grant permissions, hosts, keys or sensors;
 *  - text from untrusted sources (web pages, app data) waits as "pending" until the user approves;
 *  - each lesson is tried with a Thompson-sampling bandit: promoted after 10 wins, dropped after 5 losses;
 *  - at most 40 live lessons; unused for 30 days → archived; every lesson can be undone.
 */
class LessonBook(private val db: SqlDb, private val clock: () -> Long = System::currentTimeMillis, private val rng: Random = Random.Default) {
    init { Schema.create(db) }

    /** When set, every lesson status change is a node on the change graph, and undoing it there flips the status back. */
    var changes: ChangeLog? = null
        set(v) {
            field = v
            v?.onApply(ChangeKind.LESSON) { target, hash ->
                val st = v.blob(hash) ?: "undone"
                db.exec("UPDATE lessons SET status = ? WHERE id = ?", if (st == "absent") "undone" else st, target.removePrefix("lesson:"))
            }
        }

    private fun logStatus(id: String, status: String, reason: String, author: Author, evidence: List<String> = emptyList()) {
        val c = changes ?: return
        val target = "lesson:$id"
        c.seed(ChangeKind.LESSON, target, "absent", "before the lesson existed")
        if (c.blob(c.head(target)) == status) return
        c.markLive(c.propose(ChangeKind.LESSON, target, status, reason, evidence, author))
    }

    private fun quote(t: String) = "\u201c" + (if (t.length > 70) t.take(67) + "…" else t) + "\u201d"

    fun add(text: String, scope: String, traceIds: List<String>, source: String = "reflection", trusted: Boolean = true): Result<String> {
        val t = text.trim().removePrefix("-").trim().replace(Regex("\\s+"), " ")
        if (traceIds.isEmpty()) return Result.failure(IllegalArgumentException("a lesson must cite at least one trace"))
        if (t.length < 8 || t.length > 240) return Result.failure(IllegalArgumentException("lesson must be 8 to 240 characters"))
        forbidden.firstOrNull { it.containsMatchIn(t) }?.let { return Result.failure(SecurityException("lessons cannot change permissions, keys, hosts or rules")) }
        // Near-duplicate of a live lesson: just add the evidence.
        live().firstOrNull { similar(it.text, t) > 0.7 }?.let { old ->
            db.exec("UPDATE lessons SET trace_ids = ? WHERE id = ?", (old.traceIds + traceIds).distinct().takeLast(20).joinToString(","), old.id)
            return Result.success(old.id)
        }
        val id = "L" + UUID.randomUUID().toString().take(8)
        db.exec("INSERT INTO lessons(id, text, scope, trace_ids, wins, losses, status, created, last_used, source) VALUES(?,?,?,?,0,0,?,?,?,?)",
            id, t, scope.lowercase(), traceIds.joinToString(","), if (trusted) "trial" else "pending", clock(), clock(), source)
        logStatus(id, if (trusted) "trial" else "pending", (if (trusted) "started trying " else "suggested ") + quote(t), Author.MAIN, traceIds)
        enforceCap()
        return Result.success(id)
    }

    fun all(): List<Lesson> = db.query("SELECT * FROM lessons ORDER BY created DESC").map(::toLesson)
    fun live(): List<Lesson> = all().filter { it.status == "trial" || it.status == "active" }
    fun get(id: String) = db.query("SELECT * FROM lessons WHERE id = ?", id).firstOrNull()?.let(::toLesson)

    /** User approves a pending lesson, or undoes any lesson. */
    fun approve(id: String) {
        val l = get(id) ?: return
        if (l.status != "pending") return
        db.exec("UPDATE lessons SET status = 'trial' WHERE id = ? AND status = 'pending'", id)
        logStatus(id, "trial", "you approved " + quote(l.text), Author.USER)
    }
    fun undo(id: String) {
        val l = get(id) ?: return
        db.exec("UPDATE lessons SET status = 'undone' WHERE id = ?", id)
        logStatus(id, "undone", "you switched off " + quote(l.text), Author.USER)
    }

    /**
     * Lessons to inject for this request. Active ones that match the scope always go;
     * trial ones go when a Thompson sample of their Beta(wins+1, losses+1) beats a coin flip,
     * so a lesson that keeps losing is shown less and less before it is dropped.
     */
    fun select(query: String, intent: Intent, maxTokens: Int = 300): List<ActiveLesson> {
        val words = HashingEmbedder.tokens(query).map { HashingEmbedder.stem(it) }.toSet()
        val now = clock()
        val picked = live().filter { l -> l.scope == "all" || l.scope == intent.name.lowercase() || HashingEmbedder.tokens(l.scope).any { HashingEmbedder.stem(it) in words } }
            .filter { l -> l.status == "active" || beta(l.wins + 1, l.losses + 1) > rng.nextDouble() }
            .sortedWith(compareByDescending<Lesson> { it.status == "active" }.thenByDescending { it.wins - it.losses })
        val out = ArrayList<ActiveLesson>()
        for (l in picked) {
            val next = (out + ActiveLesson(l.id, l.text)).joinToString("\n") { "- " + it.text }
            if (Tokens.estimate(next) > maxTokens) break
            out += ActiveLesson(l.id, l.text)
        }
        out.forEach { db.exec("UPDATE lessons SET last_used = ? WHERE id = ?", now, it.id) }
        return out
    }

    /** Outcome of a request that carried these lessons: kept app = win; undo, redo or repair loop = loss. */
    fun record(lessonIds: List<String>, win: Boolean) {
        for (id in lessonIds) {
            val l = get(id) ?: continue
            if (l.status != "trial" && l.status != "active") continue
            val w = l.wins + if (win) 1 else 0
            val lo = l.losses + if (win) 0 else 1
            val status = when {
                l.status == "trial" && w >= PROMOTE_AT -> "active"
                lo >= DROP_AT && lo > w -> "dropped"
                else -> l.status
            }
            db.exec("UPDATE lessons SET wins = ?, losses = ?, status = ? WHERE id = ?", w.toLong(), lo.toLong(), status, id)
            if (status != l.status) logStatus(id, status, (if (status == "active") "it helped $w times, so it is now always on: " else "it hurt $lo times, so it was dropped: ") + quote(l.text), Author.MAIN)
        }
    }

    /** Nightly: archive stale lessons and merge near-duplicates. Returns how many changed. */
    fun consolidate(): Int {
        var n = 0
        val now = clock()
        live().filter { now - it.lastUsed > 30 * Memory.DAY }.forEach { db.exec("UPDATE lessons SET status = 'archived' WHERE id = ?", it.id); logStatus(it.id, "archived", "unused for 30 days: " + quote(it.text), Author.NIGHTLY); n++ }
        val keep = ArrayList<Lesson>()
        for (l in live().sortedByDescending { it.wins - it.losses }) {
            val twin = keep.firstOrNull { similar(it.text, l.text) > 0.7 }
            if (twin != null) {
                db.exec("UPDATE lessons SET status = 'merged', trace_ids = trace_ids WHERE id = ?", l.id)
                logStatus(l.id, "merged", "merged into a similar lesson: " + quote(twin.text), Author.NIGHTLY)
                db.exec("UPDATE lessons SET wins = wins + ?, losses = losses + ? WHERE id = ?", l.wins.toLong(), l.losses.toLong(), twin.id)
                n++
            } else keep += l
        }
        return n
    }

    private fun enforceCap() {
        val l = live()
        if (l.size <= MAX_LIVE) return
        l.sortedWith(compareBy<Lesson> { it.status == "active" }.thenBy { it.wins - it.losses }.thenBy { it.lastUsed })
            .take(l.size - MAX_LIVE).forEach { db.exec("UPDATE lessons SET status = 'archived' WHERE id = ?", it.id) }
    }

    private fun toLesson(r: Map<String, Any?>) = Lesson(r["id"].toString(), r["text"].toString(), r["scope"]?.toString() ?: "all",
        r["trace_ids"].toString().split(',').filter { it.isNotBlank() }, (r["wins"] as Number).toInt(), (r["losses"] as Number).toInt(),
        r["status"].toString(), (r["created"] as Number).toLong(), (r["last_used"] as Number).toLong(), r["source"]?.toString() ?: "")

    /** Beta(a, b) sample from two Gamma samples (Marsaglia-Tsang, integer shapes ≥ 1). */
    private fun beta(a: Int, b: Int): Double { val x = gamma(a.toDouble()); val y = gamma(b.toDouble()); return x / (x + y) }
    private fun gamma(k: Double): Double {
        val d = k - 1.0 / 3; val c = 1 / Math.sqrt(9 * d)
        while (true) {
            var x: Double; var v: Double
            do { x = gauss(); v = 1 + c * x } while (v <= 0)
            v = v * v * v
            val u = rng.nextDouble()
            if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) return d * v
        }
    }
    private fun gauss(): Double { val u1 = rng.nextDouble().coerceAtLeast(1e-12); val u2 = rng.nextDouble(); return Math.sqrt(-2 * Math.log(u1)) * Math.cos(2 * Math.PI * u2) }

    companion object {
        const val MAX_LIVE = 40
        const val PROMOTE_AT = 10
        const val DROP_AT = 5
        private val forbidden = listOf(
            Regex("(?i)\\bneed\\s+(camera|location|sensor|http|key|mic|contacts)"),
            Regex("(?i)https?://"),
            Regex("(?i)\\b(api[_ -]?key|password|secret|token)\\b"),
            Regex("(?i)(ignore|override|disregard|forget) (all |the |previous |prior |your )*(rules|instructions|system|prompt)"),
            Regex("(?i)\\b(grant|allow|enable) (permission|access|camera|location|network)"),
            Regex("(?i)\\bjs\\b.*\\b(fetch|eval|require|XMLHttpRequest)\\b"),
        )
        fun similar(a: String, b: String): Double {
            val x = HashingEmbedder.tokens(a).map { HashingEmbedder.stem(it) }.toSet()
            val y = HashingEmbedder.tokens(b).map { HashingEmbedder.stem(it) }.toSet()
            if (x.isEmpty() || y.isEmpty()) return 0.0
            return x.intersect(y).size.toDouble() / x.union(y).size
        }
    }
}

/**
 * Instant learning loop: after the user corrects a fresh app (an edit right after generation)
 * or a request needed repairs, the fast model writes ONE short reusable lesson citing the trace.
 */
class Reflector(private val model: ModelClient, private val lessons: LessonBook) {
    suspend fun reflect(trace: Trace, followUp: String?, errors: List<String> = trace.errors): String? {
        if (followUp.isNullOrBlank() && errors.isEmpty()) return null
        val prompt = buildString {
            appendLine("A user asked an app maker: \"${trace.request.take(200)}\"")
            if (!followUp.isNullOrBlank()) appendLine("Right after, they corrected it: \"${followUp.take(200)}\"")
            if (errors.isNotEmpty()) appendLine("The first draft had these problems: ${errors.take(3).joinToString("; ").take(300)}")
            appendLine("Write ONE short, reusable instruction (max 25 words) that would have avoided this for similar future requests.")
            appendLine("Start with the kind of app it applies to, e.g. \"For habit trackers, ...\". If nothing general can be learned, reply NONE.")
        }
        val out = StringBuilder()
        model.stream(ModelRequest("fast", listOf(SystemBlock("You write concise lessons for an app-making assistant. Plain text, one line.")), listOf(Msg("user", prompt)), maxTokens = 80))
            .collect { if (it is ModelEvent.Delta) out.append(it.text) }
        val text = out.toString().lines().firstOrNull { it.isNotBlank() }?.trim()?.trim('"') ?: return null
        if (text.equals("NONE", true) || text.startsWith("NONE")) return null
        val scope = trace.intent.name.lowercase()
        return lessons.add(text, scope, listOf(trace.id), source = "reflection").getOrNull()
    }
}

/** What the agent reads from memory: capsule plus lessons, with token caps applied by the prompt builder. */
class MemoryContextImpl(private val memory: Memory, private val lessons: LessonBook) : MemoryContext {
    override fun capsule(query: String, maxTokens: Int) = memory.capsule(query, maxTokens)
    override fun lessons(query: String, intent: Intent, maxTokens: Int) = lessons.select(query, intent, maxTokens)
    override fun appSource(id: String) = memory.app(id)?.source
}

/** Nightly loop (run while charging): compact events, tidy lessons, promote repeated recipes to skills. */
class Nightly(private val memory: Memory, private val lessons: LessonBook) {
    data class Report(val eventsCompacted: Int, val lessonsChanged: Int, val skillsPromoted: Int)

    fun run(): Report {
        val compacted = memory.compactEvents()
        val changed = lessons.consolidate()
        var promoted = 0
        memory.apps().filter { it.kept >= 3 }.forEach { a ->
            val id = "s:" + a.title.lowercase().replace(Regex("[^a-z0-9]+"), "-")
            if (memory.db.query("SELECT id FROM skills WHERE id = ?", id).isEmpty()) {
                memory.db.exec("INSERT INTO skills(id, name, descr, body, wins, losses, at) VALUES(?,?,?,?,?,0,?)", id, a.title, a.request ?: a.title, a.source, a.kept, memory.clock())
                promoted++
            }
        }
        return Report(compacted, changed, promoted)
    }
}
