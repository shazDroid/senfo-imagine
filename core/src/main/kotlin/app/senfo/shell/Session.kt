package app.senfo.shell

import app.senfo.agent.*
import app.senfo.harness.*
import app.senfo.plugins.*
import app.senfo.memory.Memory
import app.senfo.memory.SavedApp
import app.senfo.runtime.*
import app.senfo.sul.Program
import app.senfo.sul.SulParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Encrypted key storage (Android Keystore on the phone). Keys never enter prompts or app state. */
interface SecretVault : SecretResolver {
    fun put(name: String, key: String)
    fun remove(name: String)
    fun names(): List<String>
}

class MemoryVault : SecretVault {
    private val m = LinkedHashMap<String, String>()
    override fun secret(name: String) = m[name]
    override fun put(name: String, key: String) { m[name] = key }
    override fun remove(name: String) { m.remove(name) }
    override fun names() = m.keys.toList()
}

data class Settings(
    val proxyUrl: String = "",
    val appToken: String = "",
    val deviceId: String = "dev-" + UUID.randomUUID().toString().take(12),
    val dark: Boolean? = null,
    val kidMode: Boolean = false,
    /** The user saved their own Anthropic or OpenRouter key in Settings (the keys themselves live in the vault). */
    val hasModelKeys: Boolean = false,
) {
    val proxyConfigured get() = proxyUrl.startsWith("https://") || proxyUrl.startsWith("http://10.0.2.2") || proxyUrl.startsWith("http://localhost")
    /** Either a Senfo proxy or the user's own keys: both can make apps. */
    val configured get() = proxyConfigured || hasModelKeys
}

sealed interface Gen {
    data object Idle : Gen
    data class Working(val ask: String, val status: String, val lines: Int = 0, val intent: Intent? = null) : Gen
    data class Failed(val ask: String, val message: String, val code: String) : Gen
}

/** The app on screen. `runtime` is live; `draft` is true while it is still being generated. */
data class OpenApp(
    val id: String?,
    val runtime: AppRuntime,
    val program: Program,
    val draft: Boolean = false,
    val missingKeys: List<String> = emptyList(),
    val denied: List<String> = emptyList(),
    val canUndo: Boolean = false,
)

/**
 * The whole app in one platform-free object: the shell UI observes it, Android and desktop
 * only provide the host bridge, the vault, the database and the model client.
 */
class Session(
    val memory: Memory,
    val lessons: LessonBook,
    private val host: HostBridge,
    val vault: SecretVault,
    private val modelFor: (Settings) -> ModelClient,
    private val scriptFactory: () -> ScriptEngine? = { null },
    private val httpFactory: (SecretResolver) -> HttpFetcher? = { s -> OkHttpFetcher(secrets = s) },
    val scope: CoroutineScope,
    packStore: PackStore? = null,
    /** The rescue harness (boot watchdog, last known good, quarantine). Null in tests and tools. */
    val rescue: Rescue? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The change graph: every self-change (pack, lesson, plugin, heal) with Undo. */
    val changes = ChangeLog(memory.db, clock).also { lessons.changes = it }
    private val packs: PackStore = packStore ?: PackStore(log = changes)
    /** Abilities Senfo wrote for itself (voice and so on). Null where no script engine exists. */
    val plugins: PluginPipeline? = scriptFactory()?.let { PluginPipeline(memory.db, changes, it, HostBridgeExecutor(host, memory.datasets), clock) }
    /** Two starts in a row that never got healthy: upgrades off, factory pack, lessons off, until repaired. */
    private val _safeMode = MutableStateFlow(rescue?.onStart() == Rescue.Mode.SAFE)
    val safeMode: StateFlow<Boolean> = _safeMode
    /** Senfo's map of itself, read before any self-upgrade. */
    val blueprint = Blueprint(changes, plugins) { packs.active }
    init { applySafeMode(); plugins?.contextFor = { blueprint.forUpgrade(it) } }
    /** Shortcuts learned from repeats (repairs, routes); each is on the timeline with Undo. */
    val patterns = PatternLibrary(memory.db, changes, clock)
    private val healer = Healer(changes, verify = { comp -> plugins?.selfTest(comp.removePrefix("plugin:").substringBefore('/')) ?: true }, library = patterns)

    /** Runs a plugin action; if it fails after its canary, the repair ladder takes over (free steps first). */
    private suspend fun runPlugin(id: String, action: String, args: List<Any?>) {
        val pl = plugins ?: return
        val r = pl.invoke(id, action, args)
        val err = r.error ?: return
        if (r.rolledBack) { _notices.tryEmit("An upgrade misbehaved, so I undid it. It's on the timeline."); return }
        val out = healer.heal("plugin:$id", RuntimeException(err))
        _notices.tryEmit(if (out.healed) "Fixed a problem with ${pl.plugin(id)?.title ?: id}: ${out.note}." else "${pl.plugin(id)?.title ?: id}: $err")
    }
    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<Settings> = _settings
    private val _apps = MutableStateFlow(memory.apps())
    val apps: StateFlow<List<SavedApp>> = _apps
    private val _open = MutableStateFlow<OpenApp?>(null)
    val open: StateFlow<OpenApp?> = _open
    private val _gen = MutableStateFlow<Gen>(Gen.Idle)
    val gen: StateFlow<Gen> = _gen
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices

    private var agent = makeAgent(_settings.value)
    private var job: Job? = null
    private val undo = HashMap<String, ArrayDeque<String>>()
    /** The last generation, so a quick correction can teach a lesson. */
    private var lastGen: Pair<String?, Trace>? = null
    private var lastGenAt = 0L
    private var saveJob: Job? = null

    /**
     * Which model client to use: the Senfo proxy when one is set (keys stay on the server), otherwise the
     * user's own keys straight from the phone.
     */
    private fun model(s: Settings): ModelClient {
        if (s.proxyConfigured) return modelFor(s)
        val keys = modelKeys()
        return if (keys.any) DirectModelClient(keys) else modelFor(s)
    }

    /** What generated apps may resolve: their own service keys, never the model keys. */
    private val appSecrets = SecretResolver { n -> if (ModelKeys.isReserved(n)) null else vault.secret(n) }

    fun modelKeys() = ModelKeys(vault.secret(ModelKeys.ANTHROPIC), vault.secret(ModelKeys.OPENROUTER))

    /** Saves (or with a blank key, removes) the user's own model key. Returns a reason if the key looks wrong. */
    fun setModelKey(provider: String, key: String): String? {
        val name = when (provider) { "anthropic" -> ModelKeys.ANTHROPIC; "openrouter" -> ModelKeys.OPENROUTER; else -> return "unknown provider" }
        val k = key.trim()
        if (k.isEmpty()) vault.remove(name)
        else {
            if (provider == "anthropic" && !k.startsWith("sk-ant-")) return "Anthropic keys start with sk-ant-"
            if (provider == "openrouter" && !k.startsWith("sk-or-")) return "OpenRouter keys start with sk-or-"
            if (k.length < 20 || k.any { it.isWhitespace() }) return "That doesn't look like a whole key"
            vault.put(name, k)
        }
        memory.log("model_key_" + (if (k.isEmpty()) "removed" else "saved"), null, mapOf("provider" to provider))
        _settings.value = _settings.value.copy(hasModelKeys = modelKeys().any)
        agent = makeAgent(_settings.value)
        return null
    }

    /** Sends a tiny request with the saved key. Null means it works. */
    suspend fun testModelKey(provider: String): String? {
        val k = modelKeys()
        val only = if (provider == "anthropic") ModelKeys(k.anthropic, null) else ModelKeys(null, k.openrouter)
        if (!only.any) return "No key saved"
        return DirectModelClient(only).check()
    }

    private fun makeAgent(s: Settings) = Agent(model(s), pack = { if (_safeMode.value) HarnessPack.default else packs.active }, traces = memory.traceSink, clock = clock)

    private fun memoryContext(): MemoryContext = if (!_safeMode.value) MemoryContextImpl(memory, lessons) else object : MemoryContext {
        override fun capsule(query: String, maxTokens: Int) = memory.capsule(query, maxTokens)
        override fun appSource(id: String) = memory.app(id)?.source
    }

    private fun applySafeMode() {
        plugins?.safeMode = _safeMode.value
        plugins?.paused = rescue?.quarantined()?.mapNotNull { changes.get(it)?.target?.removePrefix("plugin:") }?.toSet() ?: emptySet()
    }

    /** The UI calls this after the first good render plus a healthy stretch. */
    fun markHealthy() { rescue?.markHealthy(changes.heads()) }

    /**
     * "Repair" in safe mode: turn upgrades back on newest first, re-running their own tests after each,
     * until one fails. That one is quarantined and undone; the rest come back. Uses no tokens.
     */
    suspend fun repairFromSafeMode(): String {
        val r = rescue ?: return "Nothing to repair"
        val pl = plugins
        val live = changes.timeline(200).filter { it.kind == ChangeKind.PLUGIN && it.status == ChangeStatus.LIVE }.map { it.id }
        val result = r.bisect(live) { enabled ->
            pl == null || enabled.all { id -> changes.get(id)?.target?.removePrefix("plugin:")?.let { pl.selfTest(it) } ?: true }
        }
        val msg = result.culprit?.let { c ->
            val row = changes.get(c)
            changes.incident(row?.target ?: "plugin", "StartupCrash", "safe mode")
            changes.revert(c, "it failed its checks after a crash", Author.HEALER)
            "Found it: ${row?.summary?.trimEnd('.') ?: "a recent upgrade"}. I switched that one off and brought the rest back."
        } ?: "Everything checks out now. Upgrades are back on."
        r.leaveSafeMode(); _safeMode.value = false; applySafeMode()
        return msg
    }

    /** "Reset upgrades": undo every live plugin and pack change, keeping memory and apps. */
    fun resetUpgrades(): String {
        var n = 0
        // undo newest first, repeatedly, until only factory versions are live
        repeat(100) {
            val row = changes.heads().keys.filter { it.startsWith("plugin:") || it == PackStore.TARGET }.firstNotNullOfOrNull { changes.latestLive(it) } ?: return@repeat
            if (changes.revert(row.id, "you reset upgrades", Author.USER).isSuccess) n++ else return@repeat
        }
        rescue?.leaveSafeMode(); _safeMode.value = false; applySafeMode()
        return if (n == 0) "Already on the factory setup." else "Reset $n upgrade${if (n == 1) "" else "s"}. Your apps and memory are untouched."
    }

    // ---------- settings ----------
    private fun loadSettings(): Settings {
        val d = Settings()
        return Settings(memory.kv("proxyUrl") ?: d.proxyUrl, memory.kv("appToken") ?: d.appToken,
            memory.kv("deviceId") ?: d.deviceId.also { memory.kv("deviceId", it) },
            memory.kv("dark")?.toBooleanStrictOrNull(), memory.kv("kidMode") == "true", hasModelKeys = modelKeys().any)
    }

    fun updateSettings(s: Settings) {
        memory.kv("proxyUrl", s.proxyUrl.trim()); memory.kv("appToken", s.appToken.trim()); memory.kv("dark", s.dark?.toString()); memory.kv("kidMode", s.kidMode.toString())
        _settings.value = s.copy(proxyUrl = s.proxyUrl.trim(), appToken = s.appToken.trim(), hasModelKeys = modelKeys().any)
        agent = makeAgent(_settings.value)
    }

    // ---------- asking ----------
    fun ask(text0: String) {
        val text = text0.trim().take(2000)
        if (text.isEmpty()) return
        job?.cancel()
        if (selfUpgrade(text)) return
        val current = _open.value?.takeIf { !it.draft }
        val openProgram = current?.program
        memory.log("ask", current?.id, mapOf("text" to text.take(300)))
        val kid = _settings.value.kidMode
        val ask = if (kid) "$text (for a child: simple words, big buttons, no external links)" else text
        val saved = memory.appRefs()
        val pre = agent.router.route(ask, openProgram, saved)
        if (pre.intent != Intent.INSTANT && !_settings.value.configured) {
            _gen.value = Gen.Failed(text, "Add your Anthropic or OpenRouter key (or a Senfo server) in Settings to make new apps. The ready-made ones work offline.", "not_configured")
            return
        }
        _gen.value = Gen.Working(text, statusFor(pre), 0, pre.intent)
        job = scope.launch {
            val before = current?.let { it.id to it.program.copyDeep() }
            var route: Route? = null
            agent.run(ask, openProgram, saved, memoryContext()).collect { ev ->
                when (ev) {
                    is AgentEvent.Routed -> route = ev.route
                    is AgentEvent.Status -> (_gen.value as? Gen.Working)?.let { _gen.value = it.copy(status = ev.text) }
                    is AgentEvent.Partial -> {
                        (_gen.value as? Gen.Working)?.let { _gen.value = it.copy(lines = ev.lines, status = if (ev.lines > 0) "Building" else it.status) }
                        if (ev.program.rootId() != null || ev.program.game != null) showDraft(ev.program, route, current)
                    }
                    is AgentEvent.Done -> finish(text, ev, route, current, before)
                    is AgentEvent.Failed -> {
                        _gen.value = Gen.Failed(text, ev.message, ev.code)
                        // Put back what was on screen before.
                        if (current != null) { current.runtime.update(current.program); _open.value = current }
                        else if (ev.partial != null) showDraft(ev.partial, route, null) else _open.value = null
                        lastGen?.let { (_, t) -> lessons.record(t.lessonIds, win = false) }
                    }
                }
            }
        }
    }

    private fun statusFor(r: Route) = when (r.intent) {
        Intent.INSTANT -> "Opening"
        Intent.EDIT -> "Changing your app"
        Intent.GAME -> "Making your game"
        Intent.LESSON -> "Preparing your lesson"
        Intent.COMBINE -> "Connecting your apps"
        Intent.QUESTION -> "Finding the answer"
        Intent.NEW -> if (r.blueprint != null) "Starting from ${r.blueprint.name}" else "Designing your app"
    }

    private fun showDraft(p: Program, route: Route?, current: OpenApp?) {
        val o = _open.value
        if (current != null && route?.intent == Intent.EDIT) {
            current.runtime.update(p); _open.value = current.copy(program = p, draft = false)
            return
        }
        if (o != null && o.draft) { o.runtime.update(p); _open.value = o.copy(program = p) }
        else _open.value = OpenApp(null, runtime(p, null), p, draft = true)
    }

    private suspend fun finish(text: String, ev: AgentEvent.Done, route: Route?, current: OpenApp?, before: Pair<String?, Program>?) {
        val p = ev.program
        val isEdit = route?.intent == Intent.EDIT && current != null
        // Answers are cards, not apps: they don't fill Home. A follow-up on an answer stays an answer. "Keep" saves one.
        if (route?.intent == Intent.QUESTION || (isEdit && current!!.id == null)) { showAnswer(p, ev, isEdit, current); return }
        val id = memory.saveApp(p, text, id = if (isEdit) current!!.id else null, state = if (isEdit) current!!.runtime.snapshot() else null)
        if (isEdit && before != null) undo.getOrPut(id) { ArrayDeque() }.apply { addLast(app.senfo.sul.SulPrinter.print(before.second)); while (size > 20) removeFirst() }
        // Learning: a quick correction right after a new app is a signal the first try missed something.
        val prev = lastGen
        if (isEdit && prev != null && prev.first == id && clock() - lastGenAt < 3 * 60_000 && prev.second.intent != Intent.EDIT) {
            lessons.record(prev.second.lessonIds, win = false)
            scope.launch { runCatching { Reflector(model(_settings.value), lessons).reflect(prev.second, text) } }
        } else if (ev.trace.repairs > 0 && !isEdit) {
            scope.launch { runCatching { Reflector(model(_settings.value), lessons).reflect(ev.trace, null) } }
        }
        lastGen = id to ev.trace; lastGenAt = clock()
        val rt = if (isEdit) current!!.runtime.also { it.update(p) } else (_open.value?.takeIf { it.draft }?.runtime?.also { it.update(p) } ?: runtime(p, null))
        if (!isEdit) _open.value?.takeIf { it.draft && it.runtime !== rt }?.runtime?.close()
        val (missing, denied) = gate(p)
        _open.value = OpenApp(id, rt, p, draft = false, missingKeys = missing, denied = denied, canUndo = undo[id]?.isNotEmpty() == true)
        wireSaving(id, rt)
        _gen.value = Gen.Idle
        refreshApps()
        if (ev.warnings.isNotEmpty()) _notices.tryEmit("Made it, with a few rough edges")
        replyThroughPlugins(if (isEdit) "Done, I changed ${p.meta.title ?: "your app"}." else "Here is ${p.meta.title ?: "your app"}.")
    }

    private suspend fun showAnswer(p: Program, ev: AgentEvent.Done, isEdit: Boolean, current: OpenApp?) {
        lastGen = null
        val rt = if (isEdit) current!!.runtime.also { it.update(p) } else (_open.value?.takeIf { it.draft }?.runtime?.also { it.update(p) } ?: runtime(p, null))
        if (!isEdit) _open.value?.takeIf { it.draft && it.runtime !== rt }?.runtime?.close()
        val (missing, denied) = gate(p)
        _open.value = OpenApp(null, rt, p, draft = false, missingKeys = missing, denied = denied)
        _gen.value = Gen.Idle
        replyThroughPlugins(p.meta.title ?: "Here is the answer.")
    }

    /** Saves the answer card on screen to Home, so it becomes a normal app. Returns its id. */
    fun keepOpen(): String? {
        val o = _open.value?.takeIf { it.id == null && !it.draft } ?: return null
        val id = memory.saveApp(o.program, o.program.meta.title ?: "Answer", state = o.runtime.snapshot())
        _open.value = o.copy(id = id)
        wireSaving(id, o.runtime)
        refreshApps()
        _notices.tryEmit("Saved to Home")
        return id
    }

    // ---------- self-upgrades ----------
    /**
     * "Talk to me": if an ability for it exists, start it; if not, Senfo writes it as a plugin, tests it,
     * asks for any permission, and puts it live with Undo on the timeline. Returns true if it handled the request.
     */
    private fun selfUpgrade(text: String): Boolean {
        val pl = plugins ?: return false
        UpgradeIntent.direct(text, pl.installed())?.let { (p, words) ->
            scope.launch { runPlugin(p.id, "say", listOf(words)) }
            return true
        }
        UpgradeIntent.match(text, pl.installed())?.let { p ->
            scope.launch { runPlugin(p.id, "start", listOf(text)) }
            return true
        }
        if (!UpgradeIntent.isUpgrade(text)) return false
        if (!_settings.value.configured) {
            _gen.value = Gen.Failed(text, "Add your Anthropic or OpenRouter key in Settings so I can upgrade myself.", "not_configured")
            return true
        }
        _gen.value = Gen.Working(text, "Upgrading myself", 0, null)
        job = scope.launch {
            val model = ModelPluginWriter(model(_settings.value), rules = packs.active.prompt("plugin").ifBlank { ModelPluginWriter.RULES })
            var tries = 0
            val writer = PluginWriter { req, ctx, fb ->
                tries++
                _gen.value = Gen.Working(text, if (tries == 1) "Writing the upgrade" else "Fixing what the tests found", 0, null)
                model.write(req, ctx, fb).also { _gen.value = Gen.Working(text, "Testing it safely", 0, null) }
            }
            pl.reviewer = ModelPluginReviewer(model(_settings.value), tier = "fast", budget = HelperBudget())
            var result = pl.upgrade(text, writer, Author.MAIN)
            if (result is UpgradeResult.NeedsPermission) {
                val ok = result.permissions.all { host.request(it, "so ${result.plugin.title} can work") }
                result = if (ok) pl.approve(result.changeId).map { UpgradeResult.Live(it, (result as UpgradeResult.NeedsPermission).changeId, GateReport(it.tests.size, it.tests.size), tries) }
                    .getOrElse { UpgradeResult.Rejected(listOf(it.message ?: "could not finish"), tries, emptyList()) }
                else { pl.decline(result.changeId); UpgradeResult.Rejected(listOf("it needs ${result.permissions.joinToString()} and that was not allowed"), tries, emptyList()) }
            }
            when (val r = result) {
                is UpgradeResult.Live -> {
                    _gen.value = Gen.Idle
                    _notices.tryEmit("New ability: ${r.plugin.title}. ${r.report.line().replaceFirstChar { it.uppercase() }}. Undo it any time on the timeline.")
                    if ("start" in r.plugin.actions) runPlugin(r.plugin.id, "start", listOf(text))
                }
                is UpgradeResult.Rejected -> _gen.value = Gen.Failed(text, "I tried ${r.attempts} times but could not build that safely. ${r.reasons.firstOrNull() ?: ""}".trim(), "upgrade_rejected")
                is UpgradeResult.NeedsPermission -> _gen.value = Gen.Idle
            }
        }
        return true
    }

    /** Lets abilities react to results, e.g. a voice reading them aloud. */
    private fun replyThroughPlugins(text: String) {
        val pl = plugins ?: return
        pl.installed().filter { "reply" in it.actions }.forEach { p -> scope.launch { runPlugin(p.id, "reply", listOf(text)) } }
    }

    // ---------- opening apps ----------
    fun openApp(id: String) {
        val a = memory.app(id) ?: return
        _open.value?.runtime?.close()
        val p = SulParser.parse(a.source).program
        val rt = runtime(p, a.state)
        memory.touch(id)
        _open.value = OpenApp(id, rt, p, canUndo = undo[id]?.isNotEmpty() == true)
        wireSaving(id, rt)
        scope.launch { val (m, d) = gate(p); _open.value = _open.value?.takeIf { it.id == id }?.copy(missingKeys = m, denied = d) }
        refreshApps()
    }

    fun close() {
        val o = _open.value ?: return
        // Leaving a fresh app without correcting it counts as a win for the lessons it used.
        lastGen?.let { (id, t) -> if (id == o.id && clock() - lastGenAt < 30 * 60_000) { lessons.record(t.lessonIds, win = true); o.id?.let { memory.markKept(it) }; memory.setTraceOutcome(t.id, "kept"); lastGen = null } }
        o.id?.let { memory.saveState(it, o.runtime.snapshot()) }
        o.runtime.close()
        job?.cancel()
        _open.value = null
        _gen.value = Gen.Idle
        refreshApps()
    }

    fun undoLast() {
        val o = _open.value ?: return
        val id = o.id ?: return
        val src = undo[id]?.removeLastOrNull() ?: return
        val p = SulParser.parse(src).program
        o.runtime.update(p)
        memory.saveApp(p, "undo", id = id, state = o.runtime.snapshot())
        lastGen?.let { (gid, t) -> if (gid == id) { lessons.record(t.lessonIds, win = false); memory.setTraceOutcome(t.id, "undone") } }
        _open.value = o.copy(program = p, canUndo = undo[id]?.isNotEmpty() == true)
        refreshApps()
    }

    fun delete(id: String) { if (_open.value?.id == id) close(); memory.deleteApp(id); refreshApps() }
    fun pin(id: String, on: Boolean) { memory.pin(id, on); refreshApps() }
    fun dismissError() { _gen.value = Gen.Idle }
    fun cancel() { job?.cancel(); _gen.value = Gen.Idle; _open.value?.takeIf { it.draft }?.let { it.runtime.close(); _open.value = null } }

    // ---------- keys and permissions ----------
    fun saveKey(service: String, key: String): Boolean {
        if (ModelKeys.isReserved(service) || !KeyGuides.looksValid(service, key)) return false
        vault.put(service, key.trim())
        memory.log("key_saved", _open.value?.id, mapOf("service" to service))
        _open.value?.let { o -> o.runtime.update(o.program); _open.value = o.copy(missingKeys = o.missingKeys - service) }
        return true
    }

    /** Asks for every capability the app declared. Returns (missing keys, denied capabilities). */
    private suspend fun gate(p: Program): Pair<List<String>, List<String>> {
        val missing = p.needs.filter { it.startsWith("key:") }.map { it.removePrefix("key:") }.filter { vault.secret(it) == null }
        val denied = p.needs.filter { it == "camera" || it == "location" || it == "mic" || it == "notifications" || it.startsWith("sensor:") }
            .filterNot { cap -> runCatching { host.request(cap, if (cap == "notifications") "${p.meta.title ?: "This app"} sends you reminders" else "${p.meta.title ?: "This app"} uses your ${cap.removePrefix("sensor:")}") }.getOrDefault(false) }
        return missing to denied
    }

    private fun runtime(p: Program, saved: Map<String, Any?>?): AppRuntime =
        AppRuntime(p, host, memory.datasets, httpFactory(appSecrets), scriptFactory(), memory.ports, CoroutineScope(SupervisorJob() + Dispatchers.Default)).also { it.start(saved) }

    private fun wireSaving(id: String, rt: AppRuntime) {
        rt.onStateChanged = { st ->
            saveJob?.cancel()
            saveJob = scope.launch { delay(400); memory.saveState(id, st) }
        }
    }

    private fun refreshApps() { _apps.value = memory.apps() }

    // ---------- what Senfo learned ----------
    fun notify(message: String) { _notices.tryEmit(message) }
    fun timeline(limit: Int = 60) = changes.timeline(limit)
    fun undoChange(id: String): Result<String> = changes.revert(id, "you tapped Undo on the timeline")
    fun lessonsForScreen() = lessons.all().filter { it.status in setOf("trial", "active", "pending") }
    fun undoLesson(id: String) = lessons.undo(id)
    fun approveLesson(id: String) = lessons.approve(id)
    fun factsForScreen() = memory.facts()
    fun forgetFact(id: Long) = memory.forget(id)
    fun runNightly() = Nightly(memory, lessons).run().also { patterns.enforceCaps() }
    fun recentTraces(n: Int = 30) = memory.traces(n)
}
