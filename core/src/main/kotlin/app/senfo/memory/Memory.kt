package app.senfo.memory

import app.senfo.agent.AppRef
import app.senfo.agent.Tokens
import app.senfo.agent.Trace
import app.senfo.agent.TraceSink
import app.senfo.runtime.DatasetStore
import app.senfo.runtime.PortResolver
import app.senfo.sul.*
import kotlinx.serialization.json.*
import java.util.UUID

data class SavedApp(
    val id: String, val title: String, val icon: String?, val color: String?, val kind: String?,
    val source: String, val signature: String, val request: String?, val state: Map<String, Any?>?,
    val created: Long, val used: Long, val uses: Long, val kept: Long, val pinned: Boolean,
) {
    fun ref(ports: List<String>) = AppRef(id, title, signature, ports)
}

data class Fact(val id: Long, val src: String, val rel: String, val dst: String, val fact: String, val tValid: Long, val tInvalid: Long?, val source: String?, val trust: String)

data class Hit(val ref: String, val text: String, val score: Double)

/**
 * On-device memory: one SQLite file holding
 *  - events (what happened, zero tokens),
 *  - the app graph (apps, typed ports, links between apps) used to reuse and combine apps,
 *  - a knowledge graph of facts with bi-temporal edges (a changed fact is invalidated, not deleted),
 *  - app datasets, traces, and the lesson overlay (see harness/Lessons.kt).
 * Retrieval fuses full-text and vector search with reciprocal rank fusion and a one-hop graph walk,
 * and the capsule given to the model is capped (800 tokens by default).
 */
class Memory(val db: SqlDb, val embedder: Embedder = HashingEmbedder(), val clock: () -> Long = System::currentTimeMillis) {
    init { Schema.create(db) }

    // ---------- events ----------
    fun log(kind: String, appId: String? = null, data: Map<String, Any?> = emptyMap()) =
        db.exec("INSERT INTO events(at, kind, app_id, data) VALUES(?,?,?,?)", clock(), kind, appId, if (data.isEmpty()) null else Values.toJson(data).toString())

    fun events(sinceMs: Long = 0, kind: String? = null): List<Map<String, Any?>> =
        if (kind == null) db.query("SELECT * FROM events WHERE at >= ? ORDER BY id", sinceMs)
        else db.query("SELECT * FROM events WHERE at >= ? AND kind = ? ORDER BY id", sinceMs, kind)

    /** Keeps raw events for 90 days; older ones are summarized into counts per kind. */
    fun compactEvents(olderThanDays: Int = 90): Int {
        val cut = clock() - olderThanDays * DAY
        val old = db.query("SELECT kind, COUNT(*) AS n FROM events WHERE at < ? GROUP BY kind", cut)
        if (old.isEmpty()) return 0
        return db.tx {
            old.forEach { r -> db.exec("INSERT INTO events(at, kind, data) VALUES(?,?,?)", cut, "summary", "{\"kind\":\"${r.s("kind")}\",\"count\":${r.l("n")}}") }
            val n = old.sumOf { it.l("n") }.toInt()
            db.exec("DELETE FROM events WHERE at < ? AND kind != 'summary'", cut)
            n
        }
    }

    // ---------- apps ----------
    fun saveApp(program: Program, request: String, id: String? = null, state: Map<String, Any?>? = null): String {
        val appId = id ?: ("a" + UUID.randomUUID().toString().replace("-", "").take(10))
        val now = clock()
        val source = SulPrinter.print(program)
        val sig = SulPrinter.signature(program)
        val title = program.meta.title ?: request.take(40)
        val emb = HashingEmbedder.toBytes(embedder.embed("$title $request $sig"))
        db.tx {
            val existing = db.query("SELECT created, uses FROM apps WHERE id = ?", appId).firstOrNull()
            db.exec("INSERT OR REPLACE INTO apps(id, title, icon, color, kind, source, signature, request, state, created, used, uses, kept, pinned, emb) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?, COALESCE((SELECT kept FROM apps WHERE id = ?), 0), COALESCE((SELECT pinned FROM apps WHERE id = ?), 0), ?)",
                appId, title, program.meta.icon, program.meta.color, program.meta.kind, source, sig, request,
                state?.let { Values.toJson(it).toString() }, existing?.l("created") ?: now, now, existing?.l("uses") ?: 0L, appId, appId, emb)
            db.exec("DELETE FROM ports WHERE app_id = ?", appId)
            program.ports.values.forEach { p ->
                db.exec("INSERT INTO ports(app_id, name, dir, type, store) VALUES(?,?,?,?,?)", appId, p.name, p.direction, p.type, storeOf(p.source) ?: identOf(p.source)?.let { "state:$it" })
            }
            index("app:$appId", "$title. ${request}. $sig")
        }
        log("app_saved", appId, mapOf("title" to title))
        return appId
    }

    fun saveState(id: String, state: Map<String, Any?>) = db.exec("UPDATE apps SET state = ? WHERE id = ?", Values.toJson(state).toString(), id)
    fun touch(id: String) { db.exec("UPDATE apps SET used = ?, uses = uses + 1 WHERE id = ?", clock(), id); log("app_opened", id) }
    fun markKept(id: String) = db.exec("UPDATE apps SET kept = kept + 1 WHERE id = ?", id)
    fun pin(id: String, on: Boolean) = db.exec("UPDATE apps SET pinned = ? WHERE id = ?", if (on) 1 else 0, id)

    fun deleteApp(id: String) = db.tx {
        db.exec("DELETE FROM apps WHERE id = ?", id)
        db.exec("DELETE FROM ports WHERE app_id = ?", id)
        db.exec("DELETE FROM app_edges WHERE src = ? OR dst = ?", id, id)
        if (db.hasFts) db.exec("DELETE FROM mem_fts WHERE ref = ?", "app:$id")
        log("app_deleted", id)
    }

    fun app(id: String): SavedApp? = db.query("SELECT * FROM apps WHERE id = ?", id).firstOrNull()?.let(::toApp)
    fun apps(): List<SavedApp> = db.query("SELECT * FROM apps ORDER BY pinned DESC, used DESC").map(::toApp)
    fun program(id: String): Program? = app(id)?.let { SulParser.parse(it.source).program }
    fun ports(appId: String): List<Map<String, Any?>> = db.query("SELECT * FROM ports WHERE app_id = ?", appId)
    fun appRefs(): List<AppRef> = apps().map { a -> a.ref(ports(a.id).map { "${it.s("dir")} ${it.s("name")}:${it.s("type")}" }) }

    fun link(src: String, dst: String, kind: String, port: String? = null) =
        db.exec("INSERT OR IGNORE INTO app_edges(src, dst, kind, port, created) VALUES(?,?,?,?,?)", src, dst, kind, port ?: "", clock())
    fun links(appId: String) = db.query("SELECT * FROM app_edges WHERE src = ? OR dst = ?", appId, appId)

    /** Finds apps by words in their title or request, with no model call (used to combine apps). */
    fun findApps(text: String, k: Int = 3): List<SavedApp> =
        recall(text, k * 3).filter { it.ref.startsWith("app:") }.mapNotNull { app(it.ref.removePrefix("app:")) }.distinctBy { it.id }.take(k)

    private fun toApp(r: Map<String, Any?>) = SavedApp(
        r.s("id")!!, r.s("title") ?: "", r.s("icon"), r.s("color"), r.s("kind"), r.s("source") ?: "", r.s("signature") ?: "", r.s("request"),
        r.s("state")?.let { runCatching { Values.parseJson(it) as? Map<String, Any?> }.getOrNull() },
        r.l("created"), r.l("used"), r.l("uses"), r.l("kept"), r.l("pinned") == 1L,
    )

    // ---------- knowledge graph ----------
    /**
     * Stores a fact as an edge between two entity nodes. For single-valued relations
     * (diet, city, name, goal…) an older different value is invalidated, not deleted,
     * so "what did I prefer last year" still works.
     */
    fun remember(subject: String, rel: String, obj: String, source: String = "user", trust: String = "user", validFrom: Long = clock()): Long = db.tx {
        val s = node(subject); val o = node(obj)
        val now = clock()
        val relN = rel.trim().lowercase().replace(' ', '_')
        if (relN in singleValued) {
            db.exec("UPDATE edges SET t_invalid = ? WHERE src = ? AND rel = ? AND dst != ? AND t_invalid IS NULL", validFrom, s, relN, o)
        }
        val dup = db.query("SELECT id FROM edges WHERE src = ? AND rel = ? AND dst = ? AND t_invalid IS NULL", s, relN, o).firstOrNull()
        if (dup != null) return@tx dup.l("id")
        val fact = "$subject ${relN.replace('_', ' ')} $obj"
        db.exec("INSERT INTO edges(src, rel, dst, fact, t_valid, t_invalid, at, source, trust, emb) VALUES(?,?,?,?,?,NULL,?,?,?,?)",
            s, relN, o, fact, validFrom, now, source, trust, HashingEmbedder.toBytes(embedder.embed(fact)))
        val id = db.query("SELECT MAX(id) AS id FROM edges").first().l("id")
        index("fact:$id", fact)
        id
    }

    fun forget(edgeId: Long) = db.exec("UPDATE edges SET t_invalid = ? WHERE id = ?", clock(), edgeId)

    fun facts(at: Long? = null): List<Fact> = (if (at == null) db.query("SELECT * FROM edges WHERE t_invalid IS NULL ORDER BY id")
        else db.query("SELECT * FROM edges WHERE t_valid <= ? AND (t_invalid IS NULL OR t_invalid > ?) ORDER BY id", at, at)).map(::toFact)

    private fun toFact(r: Map<String, Any?>) = Fact(r.l("id"), r.s("src")!!, r.s("rel")!!, r.s("dst")!!, r.s("fact")!!, r.l("t_valid"), r["t_invalid"]?.let { r.l("t_invalid") }, r.s("source"), r.s("trust") ?: "user")

    private fun node(name: String): String {
        val id = "e:" + name.trim().lowercase()
        db.exec("INSERT OR IGNORE INTO nodes(id, kind, name, at) VALUES(?,?,?,?)", id, "entity", name.trim(), clock())
        return id
    }

    private fun index(ref: String, body: String) {
        if (!db.hasFts) return
        db.exec("DELETE FROM mem_fts WHERE ref = ?", ref)
        db.exec("INSERT INTO mem_fts(ref, body) VALUES(?,?)", ref, body + " " + HashingEmbedder.tokens(body).joinToString(" ") { HashingEmbedder.stem(it) })
    }

    // ---------- retrieval ----------
    /** Hybrid search: full-text + vector, fused by reciprocal rank, then a one-hop walk over facts. */
    fun recall(query: String, k: Int = 8): List<Hit> {
        val words = HashingEmbedder.tokens(query).flatMap { listOf(it, HashingEmbedder.stem(it)) }.distinct()
        if (words.isEmpty()) return emptyList()
        val texts = HashMap<String, String>()
        val validFacts = db.query("SELECT id, fact, emb FROM edges WHERE t_invalid IS NULL")
        validFacts.forEach { texts["fact:${it.l("id")}"] = it.s("fact")!! }
        val apps = db.query("SELECT id, title, request, signature, emb FROM apps")
        apps.forEach { texts["app:${it.s("id")}"] = "${it.s("title")}: ${it.s("signature")}" }

        // lexical
        val lexical: List<String> = if (db.hasFts) {
            val q = words.filter { it.all { c -> c.isLetterOrDigit() } }.joinToString(" OR ")
            if (q.isEmpty()) emptyList() else db.query("SELECT ref, body FROM mem_fts WHERE body MATCH ?", q)
                .filter { it.s("ref") in texts }
                .map { r -> r.s("ref")!! to words.count { w -> HashingEmbedder.tokens(r.s("body")!!).contains(w) } }
                .sortedByDescending { it.second }.map { it.first }
        } else texts.entries.map { (ref, t) -> ref to words.count { w -> HashingEmbedder.tokens(t).any { it == w || HashingEmbedder.stem(it) == w } } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }

        // vector
        val qv = embedder.embed(query)
        val vec = (validFacts.map { "fact:${it.l("id")}" to it["emb"] } + apps.map { "app:${it.s("id")}" to it["emb"] })
            .mapNotNull { (ref, b) -> HashingEmbedder.fromBytes(b as? ByteArray)?.let { ref to HashingEmbedder.cosine(qv, it) } }
            .filter { it.second > 0.12f }.sortedByDescending { it.second }.map { it.first }

        val fused = HashMap<String, Double>()
        lexical.take(50).forEachIndexed { i, r -> fused[r] = (fused[r] ?: 0.0) + 1.0 / (60 + i) }
        vec.take(50).forEachIndexed { i, r -> fused[r] = (fused[r] ?: 0.0) + 1.0 / (60 + i) }
        val top = fused.entries.sortedByDescending { it.value }.take(k)

        // one hop: facts that share an entity with a top fact
        val out = LinkedHashMap<String, Double>()
        top.forEach { out[it.key] = it.value }
        top.filter { it.key.startsWith("fact:") }.forEach { h ->
            val e = db.query("SELECT src, dst FROM edges WHERE id = ?", h.key.removePrefix("fact:").toLong()).firstOrNull() ?: return@forEach
            db.query("SELECT id FROM edges WHERE t_invalid IS NULL AND (src IN (?, ?) OR dst IN (?, ?))", e.s("src"), e.s("dst"), e.s("src"), e.s("dst"))
                .forEach { r -> val ref = "fact:${r.l("id")}"; if (ref !in out) out[ref] = h.value * 0.5 }
        }
        return out.entries.sortedByDescending { it.value }.take(k + 4).mapNotNull { e -> texts[e.key]?.let { Hit(e.key, it, e.value) } }
    }

    /** Stable facts about the user, at most ~150 tokens, cached in the prompt. */
    fun profileCard(maxTokens: Int = 150): String {
        val lines = facts().filter { it.src == "e:user" || it.src == "e:me" }.sortedByDescending { it.tValid }
            .map { "- ${it.fact.replaceFirst(Regex("^(user|me) ", RegexOption.IGNORE_CASE), "user ")} (since ${date(it.tValid)})" }
        return cap(lines, maxTokens)
    }

    /** The memory capsule: profile + relevant apps and facts, one per line, hard-capped. */
    fun capsule(query: String, maxTokens: Int = 800): String {
        val profile = profileCard(minOf(150, maxTokens / 4))
        val now = clock()
        val rel = recall(query, 10).mapNotNull { h ->
            when {
                h.ref.startsWith("app:") -> app(h.ref.removePrefix("app:"))?.let { a -> "- app ${a.title}: ${a.signature.removePrefix(a.title).trim()}; used ${ago(now - a.used)}" }
                profile.contains(h.text) -> null
                else -> "- ${h.text}"
            }
        }.distinct()
        val lines = buildList { if (profile.isNotBlank()) addAll(profile.lines()); addAll(rel) }
        return cap(lines, maxTokens)
    }

    private fun cap(lines: List<String>, maxTokens: Int): String {
        val out = ArrayList<String>()
        for (l in lines) { if (Tokens.estimate((out + l).joinToString("\n")) > maxTokens) break; out += l }
        return out.joinToString("\n")
    }

    // ---------- datasets, ports, traces ----------
    val datasets: DatasetStore = object : DatasetStore {
        override fun rows(name: String) = db.query("SELECT rid, data FROM rows WHERE ds = ? ORDER BY id", name).map { r ->
            (runCatching { Values.parseJson(r.s("data")!!) as Map<String, Any?> }.getOrNull() ?: emptyMap()).let { LinkedHashMap(it).apply { put("id", r.s("rid")) } }
        }
        override fun append(name: String, row: Map<String, Any?>): Map<String, Any?> {
            val r = LinkedHashMap(row)
            val rid = r["id"]?.toString() ?: ("r" + UUID.randomUUID().toString().take(8))
            r["id"] = rid
            if (r["ts"] == null) r["ts"] = clock().toDouble()
            db.exec("INSERT INTO rows(ds, rid, data, at) VALUES(?,?,?,?)", name, rid, Values.toJson(r).toString(), clock())
            return r
        }
        override fun update(name: String, id: String, row: Map<String, Any?>) {
            val cur = db.query("SELECT data FROM rows WHERE ds = ? AND rid = ?", name, id).firstOrNull() ?: return
            val merged = LinkedHashMap(Values.parseJson(cur.s("data")!!) as Map<String, Any?>).apply { putAll(row); put("id", id) }
            db.exec("UPDATE rows SET data = ? WHERE ds = ? AND rid = ?", Values.toJson(merged).toString(), name, id)
        }
        override fun delete(name: String, id: String) = db.exec("DELETE FROM rows WHERE ds = ? AND rid = ?", name, id)
        override fun clear(name: String) = db.exec("DELETE FROM rows WHERE ds = ?", name)
        override fun names() = db.query("SELECT DISTINCT ds FROM rows").mapNotNull { it.s("ds") }
    }

    /**
     * Resolves `port("runs")` / `port in runs` to the live data of whichever saved app exposes
     * an output port with that name. Reads go straight to the data; nothing is copied.
     */
    val ports: PortResolver = PortResolver { ref ->
        val name = ref.substringAfterLast('.')
        val title = ref.substringBeforeLast('.', "")
        val rows = db.query("SELECT p.app_id, p.store, a.title, a.state FROM ports p JOIN apps a ON a.id = p.app_id WHERE p.dir = 'out' AND p.name = ? ORDER BY a.used DESC", name)
        val r = rows.firstOrNull { title.isNotEmpty() && it.s("title").equals(title, true) } ?: rows.firstOrNull() ?: return@PortResolver null
        val store = r.s("store") ?: return@PortResolver null
        if (store.startsWith("state:")) (r.s("state")?.let { runCatching { Values.parseJson(it) as Map<*, *> }.getOrNull() })?.get(store.removePrefix("state:"))
        else datasets.rows(store)
    }

    val traceSink = TraceSink { t ->
        val json = buildJsonObject {
            put("id", t.id); put("at", t.at); put("request", t.request); put("intent", t.intent.name); put("tiers", JsonArray(t.tiers.map { JsonPrimitive(it) }))
            put("blueprint", t.blueprint); put("parts", JsonObject(t.promptParts.mapValues { JsonPrimitive(it.value) })); put("input", t.usage.input); put("output", t.usage.output)
            put("cacheRead", t.usage.cacheRead); put("calls", t.calls); put("repairs", t.repairs); put("fixes", t.fixes); put("errors", JsonArray(t.errors.map { JsonPrimitive(it) }))
            put("ms", t.ms); put("outcome", t.outcome); put("lessons", JsonArray(t.lessonIds.map { JsonPrimitive(it) })); put("pack", t.packHash); put("cents", t.costCents)
            put("cacheWrite", t.usage.cacheWrite); put("outputs", JsonArray(t.outputs.map { JsonPrimitive(it) }))
        }
        db.exec("INSERT OR REPLACE INTO traces(id, at, intent, outcome, tokens, json) VALUES(?,?,?,?,?,?)", t.id, t.at, t.intent.name, t.outcome, t.tokens.toLong(), json.toString())
        // Keep the newest 500 so the database can't grow without bound on a heavy user's phone.
        db.exec("DELETE FROM traces WHERE id NOT IN (SELECT id FROM traces ORDER BY at DESC LIMIT 500)")
    }

    fun traces(limit: Int = 100) = db.query("SELECT * FROM traces ORDER BY at DESC LIMIT ?", limit.toLong())
    fun setTraceOutcome(id: String, outcome: String) = db.exec("UPDATE traces SET outcome = ? WHERE id = ?", outcome, id)

    fun kv(k: String): String? = db.query("SELECT v FROM kv WHERE k = ?", k).firstOrNull()?.s("v")
    fun kv(k: String, v: String?) = if (v == null) db.exec("DELETE FROM kv WHERE k = ?", k) else db.exec("INSERT OR REPLACE INTO kv(k, v) VALUES(?,?)", k, v)

    companion object {
        const val DAY = 24L * 3600 * 1000
        val singleValued = setOf("diet", "lives_in", "city", "name", "goal", "currency", "language", "prefers_theme", "units", "age", "job", "is")
        private fun storeOf(e: Expr?): String? = (e as? Expr.Call)?.takeIf { it.callee == "store" }?.args?.firstOrNull()?.let { (it as? Expr.Lit)?.value as? String }
        private fun identOf(e: Expr?): String? = (e as? Expr.Ident)?.name
        fun date(t: Long) = java.time.Instant.ofEpochMilli(t).toString().take(10)
        fun ago(ms: Long): String = when {
            ms < 3600_000 -> "just now"
            ms < DAY -> "${ms / 3600_000}h ago"
            else -> "${ms / DAY}d ago"
        }
    }
}
