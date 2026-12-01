package app.senfo.plugins

import app.senfo.harness.Author
import app.senfo.harness.ChangeKind
import app.senfo.harness.ChangeLog
import app.senfo.harness.GateReport
import app.senfo.memory.SqlDb
import app.senfo.runtime.ScriptEngine
import app.senfo.sul.Values

class RateLimited(message: String) : Exception(message)

/** Static safety checks. Nothing here runs the plugin. */
object PluginGate {
    const val MAX_SOURCE = 16 * 1024
    const val MAX_TESTS = 12
    private val ID = Regex("^[a-z][a-z0-9-]{1,30}$")
    private val FORBIDDEN = listOf("eval(", "Function(", "import(", "require(", "globalThis", "__fx", "__t(", "__ticks", "__deadline",
        "XMLHttpRequest", "fetch(", "WebSocket", "constructor.constructor", "process.", "Java.")
    private val CALL = Regex("""bridge\.call\(\s*["']([a-z.]+)["']""")

    /** Problems that send the plugin back to Write. Empty means it may go to Test. */
    fun check(p: PluginManifest, installed: Collection<PluginManifest>): List<String> = buildList {
        if (!ID.matches(p.id)) add("id must be lowercase letters, digits and dashes")
        if (p.source.isBlank()) add("source is empty")
        if (p.source.length > MAX_SOURCE) add("source is ${p.source.length} chars, limit $MAX_SOURCE")
        if (p.actions.isEmpty()) add("no actions exported")
        if (p.tests.isEmpty()) add("needs at least one test")
        if (p.tests.size > MAX_TESTS) add("at most $MAX_TESTS tests")
        FORBIDDEN.filter { it in p.source }.forEach { add("source uses forbidden '$it'") }
        p.actions.filterNot { Regex("""function\s+${Regex.escape(it)}\s*\(""").containsMatchIn(p.source) }.forEach { add("action $it is not defined as a function") }
        p.bridge.filter { Bridge.get(it) == null }.forEach { add("no bridge call named $it (see the bridge list)") }
        CALL.findAll(p.source).map { it.groupValues[1] }.toSet().filter { it !in p.bridge }.forEach { add("source calls $it but the manifest does not declare it") }
        if ("bridge.call(" in p.source && CALL.findAll(p.source).none()) add("bridge.call must name the call with a string literal")
        val needed = p.bridge.mapNotNull { Bridge.get(it)?.permission }.toSet()
        (needed - p.permissions.toSet()).forEach { add("declare permission $it") }
        p.tests.filter { it.call !in p.actions && !Regex("""function\s+${Regex.escape(it.call)}\s*\(""").containsMatchIn(p.source) }.forEach { add("test calls unknown function ${it.call}") }
        // Reuse before writing: a plugin that only repeats another one is rejected.
        installed.firstOrNull { it.id != p.id && it.actions.toSet() == p.actions.toSet() && it.bridge.toSet() == p.bridge.toSet() }
            ?.let { add("duplicates plugin ${it.id}; update that one instead") }
    }
}

/** Runs a plugin's own tests in the sandbox. */
class PluginTester(private val engine: ScriptEngine) {
    data class Outcome(val passed: Int, val total: Int, val failures: List<String>)

    suspend fun run(p: PluginManifest): Outcome {
        val fails = ArrayList<String>()
        for ((i, t) in p.tests.withIndex()) {
            val r = runCatching { engine.call(p.source, t.call, t.args, t.state) }
            r.exceptionOrNull()?.let { fails += "test ${i + 1} (${t.call}) threw: ${it.message}"; continue }
            val res = r.getOrThrow()
            t.bridge?.let { want ->
                val got = res.effects.filter { Values.str(it.getOrNull(0)) == "bridge" }.map { Values.str(it.getOrNull(1)) }
                if (got != want) fails += "test ${i + 1} (${t.call}) expected bridge calls $want, got $got"
            }
            if (t.returns !== PluginTest.NO_VALUE && Values.toJson(t.returns).toString() != Values.toJson(res.value).toString())
                fails += "test ${i + 1} (${t.call}) expected ${Values.toJson(t.returns)}, got ${Values.toJson(res.value)}"
        }
        return Outcome(p.tests.size - fails.size, p.tests.size, fails)
    }
}

/** Writes (or rewrites) a plugin from a request. The model-backed one lives in [ModelPluginWriter]. */
fun interface PluginWriter {
    suspend fun write(request: String, context: String, feedback: List<String>): String
}

sealed interface UpgradeResult {
    data class Live(val plugin: PluginManifest, val changeId: String, val report: GateReport, val attempts: Int) : UpgradeResult
    data class NeedsPermission(val plugin: PluginManifest, val changeId: String, val permissions: List<String>) : UpgradeResult
    data class Rejected(val reasons: List<String>, val attempts: Int, val changeIds: List<String>) : UpgradeResult
}

/**
 * The self-upgrade pipeline: Backup, Write, Test, Gate, Canary, then Live or Heal.
 *
 *  - Backup: the change log keeps the live version by hash before anything moves.
 *  - Write: the writer produces a manifest; a failure at Gate or Test goes back to Write at most twice.
 *  - Gate: static safety checks, then the user's OK for any permission not granted yet.
 *  - Canary: the first [CANARY_USES] calls are watched; a crash rolls the plugin back automatically and
 *    files an incident that blames this change.
 */
class PluginPipeline(
    private val db: SqlDb,
    val changes: ChangeLog,
    private val engine: ScriptEngine,
    private val executor: BridgeExecutor,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val tester = PluginTester(engine)
    private val plugins = LinkedHashMap<String, PluginManifest>()
    private val canary = HashMap<String, IntArray>() // changeId -> [uses, failures]
    private val breaker = HashMap<String, ArrayDeque<Long>>() // plugin id -> recent failure times
    private val calls = HashMap<String, ArrayDeque<Long>>() // bridge name -> recent call times

    init {
        db.exec("CREATE TABLE IF NOT EXISTS grants(permission TEXT PRIMARY KEY, at INTEGER)")
        db.exec("CREATE TABLE IF NOT EXISTS kv(k TEXT PRIMARY KEY, v TEXT)")
        changes.onApply(ChangeKind.PLUGIN) { target, hash -> load(target.removePrefix("plugin:"), changes.blob(hash)) }
        db.query("SELECT target, hash FROM heads WHERE target LIKE 'plugin:%'").forEach { load(it["target"].toString().removePrefix("plugin:"), changes.blob(it["hash"]?.toString())) }
    }

    private fun load(id: String, body: String?) {
        val p = body?.takeIf { it != ABSENT }?.let { runCatching { PluginManifest.parse(it) }.getOrNull() }
        if (p == null) plugins.remove(id) else plugins[id] = p
    }

    /** Safe mode switches every plugin off; quarantined ones stay off until released. */
    var safeMode = false
    var paused: Set<String> = emptySet()
    /** What the writer sees about Senfo itself; the session plugs in the full self-blueprint. */
    var contextFor: ((request: String) -> String)? = null
    /** Optional clean-context reviewer, run after the tests pass; its blocking findings go back to the writer. */
    var reviewer: PluginReviewer? = null
    fun installed(): List<PluginManifest> = if (safeMode) emptyList() else plugins.values.filter { it.id !in paused }
    fun allInstalled(): List<PluginManifest> = plugins.values.toList()
    /** Runs a plugin's own tests again, for the verifier after a heal and for bisection. */
    suspend fun selfTest(id: String): Boolean = plugins[id]?.let { tester.run(it).failures.isEmpty() } ?: true
    fun plugin(id: String) = plugins[id]

    // ---- permissions ----
    fun granted(): Set<String> = db.query("SELECT permission FROM grants").map { it["permission"].toString() }.toSet()
    fun grant(permission: String) = db.exec("INSERT OR REPLACE INTO grants(permission, at) VALUES(?, ?)", permission, clock())

    // ---- the pipeline ----
    suspend fun upgrade(request: String, writer: PluginWriter, author: Author = Author.MAIN, triggeredBy: String? = null): UpgradeResult {
        val feedback = ArrayList<String>()
        val tried = ArrayList<String>()
        var attempt = 0
        while (attempt <= MAX_REWRITES) {
            attempt++
            val text = runCatching { writer.write(request, contextFor?.invoke(request) ?: blueprint(), feedback.toList()) }.getOrElse { return UpgradeResult.Rejected(listOf("writer failed: ${it.message}"), attempt, tried) }
            val p = runCatching { PluginManifest.parse(text) }.getOrElse { feedback.clear(); feedback += "could not read the manifest: ${it.message}"; continue }
            val target = "plugin:${p.id}"
            // Backup: the current version (or "absent") is the head the change log will restore on Undo.
            changes.seed(ChangeKind.PLUGIN, target, ABSENT, "before the ${p.id} plugin existed")
            val id = changes.propose(ChangeKind.PLUGIN, target, p.toJson(), request.take(120), author = author, triggeredBy = triggeredBy)
            tried += id
            val problems = PluginGate.check(p, plugins.values)
            if (problems.isNotEmpty()) { changes.reject(id, GateReport(0, 1, problems.take(4))); feedback.clear(); feedback += problems; continue }
            changes.markTesting(id)
            val out = tester.run(p)
            if (out.failures.isNotEmpty()) { changes.reject(id, GateReport(out.passed, out.total, out.failures.take(3))); feedback.clear(); feedback += out.failures; continue }
            val findings = reviewer?.let { r -> runCatching { r.review(p, request) }.getOrDefault(emptyList()) } ?: emptyList()
            if (findings.isNotEmpty()) { changes.reject(id, GateReport(out.passed, out.total, listOf("review: " + findings.first()))); feedback.clear(); feedback += findings.map { "reviewer: $it" }; continue }
            val report = GateReport(out.passed, out.total, if (reviewer != null) listOf("reviewed") else emptyList())
            val missing = p.permissions.filter { it !in granted() }
            if (missing.isNotEmpty()) { pending[id] = p to report; return UpgradeResult.NeedsPermission(p, id, missing) }
            goLive(id, report)
            return UpgradeResult.Live(p, id, report, attempt)
        }
        return UpgradeResult.Rejected(feedback.toList(), attempt, tried)
    }

    private val pending = HashMap<String, Pair<PluginManifest, GateReport>>()

    /** The user said yes to the permissions a plugin asked for. */
    fun approve(changeId: String): Result<PluginManifest> = runCatching {
        val (p, report) = pending.remove(changeId) ?: error("nothing is waiting under $changeId")
        p.permissions.forEach(::grant)
        goLive(changeId, report)
        p
    }

    fun decline(changeId: String) { pending.remove(changeId)?.let { changes.reject(changeId, GateReport(0, 1, listOf("you said no to its permissions"))) } }

    private fun goLive(id: String, report: GateReport) {
        changes.markLive(id, report)
        canary[id] = intArrayOf(0, 0)
    }

    // ---- running plugins ----
    data class CallResult(val value: Any?, val error: String? = null, val rolledBack: Boolean = false)

    /** Calls a plugin action, runs its bridge calls, and watches the outcome (canary and circuit breaker). */
    suspend fun invoke(pluginId: String, action: String, args: List<Any?> = emptyList()): CallResult {
        val p = plugins[pluginId] ?: return CallResult(null, "no plugin $pluginId")
        if (action !in p.actions) return CallResult(null, "$pluginId has no action $action")
        if (isOpen(pluginId)) return CallResult(null, "$pluginId is paused after repeated failures")
        if (safeMode || pluginId in paused) return CallResult(null, "$pluginId is off while Senfo is in safe mode")
        val headId = changes.latestLive("plugin:$pluginId")?.id
        return try {
            val value = runAction(p, action, args, depth = 0)
            headId?.let { watch(it, ok = true) }
            CallResult(value)
        } catch (e: RateLimited) {
            // The kernel's own limit, not the plugin's fault: never counts against its canary or breaker.
            CallResult(null, e.message)
        } catch (e: Exception) {
            val msg = e.message ?: "plugin error"
            val rolled = headId?.let { watch(it, ok = false, error = msg, plugin = p) } ?: false
            trip(pluginId)
            CallResult(null, msg, rolled)
        }
    }

    private suspend fun runAction(p: PluginManifest, fn: String, args: List<Any?>, depth: Int): Any? {
        val state = pluginState(p.id)
        val r = engine.call(p.source, fn, args, state)
        r.state?.let { saveState(p.id, it) }
        for (fx in r.effects) {
            if (Values.str(fx.getOrNull(0)) != "bridge") continue
            val name = Values.str(fx.getOrNull(1))
            // Runtime enforcement, even though the gate checked the source: declared, permitted, within rate.
            val fnDef = Bridge.get(name) ?: throw SecurityException("unknown bridge call $name")
            if (name !in p.bridge) throw SecurityException("${p.id} did not declare $name")
            fnDef.permission?.let { if (it !in granted()) throw SecurityException("${p.id} needs permission $it") }
            rate(fnDef)
            @Suppress("UNCHECKED_CAST")
            val result = executor.call(name, (fx.getOrNull(2) as? Map<String, Any?>) ?: emptyMap())
            val cb = fx.getOrNull(3)?.let { Values.str(it) }
            if (cb != null && depth < 3) runAction(p, cb, listOf(Values.normalize(result)), depth + 1)
        }
        return r.value
    }

    private fun rate(f: BridgeFn) {
        val now = clock(); val q = calls.getOrPut(f.name) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() > 60_000) q.removeFirst()
        if (q.size >= f.perMinute) throw RateLimited("${f.name} is limited to ${f.perMinute} calls a minute")
        q.addLast(now)
    }

    /** Canary: the first uses after going live. Any crash in that window rolls the change back. */
    private fun watch(changeId: String, ok: Boolean, error: String? = null, plugin: PluginManifest? = null): Boolean {
        val c = canary[changeId] ?: return false
        c[0]++; if (!ok) c[1]++
        if (!ok && plugin != null) {
            val inc = changes.incident("plugin:${plugin.id}", error?.substringBefore(':')?.take(60) ?: "error", "action")
            val rid = changes.revert(changeId, "it crashed during its first $CANARY_USES uses: ${error?.take(80)}", Author.HEALER).getOrNull()
            canary.remove(changeId)
            if (rid != null) { changes.heal(inc, rid); return true }
            return false
        }
        if (c[0] >= CANARY_USES) {
            changes.recordMetrics(changeId, "after", c[0].toLong(), (c[0] - c[1]).toLong())
            canary.remove(changeId)
        }
        return false
    }

    /** Circuit breaker: 3 failures in 10 minutes pauses a plugin for 30 minutes. */
    private fun trip(id: String) {
        val q = breaker.getOrPut(id) { ArrayDeque() }
        q.addLast(clock())
    }
    private fun isOpen(id: String): Boolean {
        val q = breaker[id] ?: return false
        val now = clock()
        while (q.isNotEmpty() && now - q.first() > 10 * 60_000) q.removeFirst()
        if (q.size < 3) return false
        return now - q.last() < 30 * 60_000
    }

    fun inCanary(changeId: String) = canary.containsKey(changeId)

    // ---- plugin-private state ----
    private fun pluginState(id: String): Map<String, Any?> =
        db.query("SELECT v FROM kv WHERE k = ?", "plugin.state.$id").firstOrNull()?.get("v")?.toString()
            ?.let { @Suppress("UNCHECKED_CAST") (Values.parseJson(it) as? Map<String, Any?>) } ?: emptyMap()
    private fun saveState(id: String, s: Map<String, Any?>) {
        val json = Values.toJson(s).toString()
        if (json.length <= 64 * 1024) db.exec("INSERT OR REPLACE INTO kv(k, v) VALUES(?, ?)", "plugin.state.$id", json)
    }

    // ---- self-blueprint (layer 1 index) ----
    /** What exists and what may change: the bridge and the installed plugins, one line each. */
    fun blueprint(): String = buildString {
        appendLine("BRIDGE (plugins call bridge.call(name, {args}, callbackFnName?)):")
        appendLine(Bridge.index())
        if (plugins.isNotEmpty()) {
            appendLine("INSTALLED PLUGINS (update one instead of writing a duplicate):")
            plugins.values.forEach { appendLine(it.line()) }
        }
    }.trimEnd()

    companion object {
        const val MAX_REWRITES = 2
        const val CANARY_USES = 20
        const val ABSENT = "absent"
    }
}
