package app.senfo.runtime

import app.senfo.lint.Linter
import app.senfo.sul.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Load { IDLE, LOADING, READY, ERROR }
data class DataStatus(val load: Load, val error: String? = null)

/**
 * Runs one generated app: holds its state, loads its data sources, evaluates bindings for the
 * renderer and executes actions. Every change bumps [version], which the UI observes.
 */
class AppRuntime(
    program: Program,
    val host: HostBridge = NoHost,
    val datasets: DatasetStore = InMemoryDatasets(),
    val http: HttpFetcher? = null,
    val script: ScriptEngine? = null,
    val ports: PortResolver = PortResolver { null },
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    var program: Program = program; private set
    val state = LinkedHashMap<String, Any?>()
    private val data = LinkedHashMap<String, Any?>()
    val status = LinkedHashMap<String, DataStatus>()
    private val sources = HashMap<String, Expr>()
    private val jobs = HashMap<String, Job>()
    private val sensors = HashMap<String, AutoCloseable>()
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version
    private val _errors = MutableStateFlow<List<String>>(emptyList())
    /** Runtime problems (shown as a small chip, and fed to the repair loop). */
    val errors: StateFlow<List<String>> = _errors
    /** Names read but never defined, gathered while rendering. */
    val unknownNames: MutableSet<String> = java.util.Collections.synchronizedSet(LinkedHashSet())
    /** Called after state changes, e.g. to persist. */
    var onStateChanged: ((Map<String, Any?>) -> Unit)? = null
    /** Records every user action for the zero-token event log. */
    var onAction: ((String) -> Unit)? = null
    private val lock = Any()
    private val jsMutex = kotlinx.coroutines.sync.Mutex()

    fun bump() { _version.value = _version.value + 1 }

    fun reportError(msg: String) {
        val m = msg.take(160)
        if (m !in _errors.value) _errors.value = (_errors.value + m).takeLast(8)
    }

    fun clearErrors() { _errors.value = emptyList() }

    // ---------------------------------------------------------------- lifecycle

    /** Initialise state (optionally from a saved snapshot) and start data sources. */
    fun start(saved: Map<String, Any?>? = null) {
        synchronized(lock) {
            val ev = evaluator()
            for ((k, e) in program.state) {
                state[k] = if (saved != null && saved.containsKey(k)) Values.copy(saved[k]) else safe { Values.copy(ev.eval(e)) }
            }
        }
        ensureImplicitLocation()
        program.data.forEach { (k, e) -> startSource(k, e) }
        bump()
    }

    /** Swap in an edited program, keeping state that still exists and reloading changed sources. */
    fun update(newProgram: Program) {
        val old = program
        program = newProgram
        synchronized(lock) {
            state.keys.retainAll(newProgram.state.keys)
            val ev = evaluator()
            for ((k, e) in newProgram.state) {
                if (k !in state || old.state[k] != e) state[k] = safe { Values.copy(ev.eval(e)) }
            }
        }
        ensureImplicitLocation()
        (old.data.keys - newProgram.data.keys).forEach { stop(it); data.remove(it); status.remove(it); sources.remove(it) }
        newProgram.data.forEach { (k, e) -> if (old.data[k] != e || k !in sources) startSource(k, e) }
        unknownNames.clear()
        clearErrors()
        bump()
    }

    fun stopAll() {
        jobs.values.forEach { it.cancel() }; jobs.clear()
        sensors.values.forEach { runCatching { it.close() } }; sensors.clear()
    }

    fun close() { stopAll(); scope.cancel() }

    private fun ensureImplicitLocation() {
        if ("location" in program.needs && "loc" !in program.data && "loc" !in program.state) {
            program.data["loc"] = Expr.Call("location", emptyList(), emptyMap())
        }
    }

    // ---------------------------------------------------------------- data sources

    private fun stop(k: String) { jobs.remove(k)?.cancel(); sensors.remove(k)?.let { runCatching { it.close() } } }

    private fun startSource(name: String, e: Expr) {
        stop(name)
        sources[name] = e
        val call = e as? Expr.Call
        when (call?.callee) {
            "get" -> {
                val every = call.named["every"]?.let { Values.num(evaluator().eval(it)) } ?: 0.0
                jobs[name] = scope.launch {
                    do {
                        fetch(name, call)
                        if (every >= 5) delay((every * 1000).toLong()) // poll no faster than every 5 s
                    } while (every >= 5 && isActive)
                }
            }
            "location" -> jobs[name] = scope.launch {
                status[name] = DataStatus(Load.LOADING); bump()
                val ok = host.request("location", "to show things near you")
                val v = if (ok) host.location() else null
                data[name] = v
                status[name] = if (v != null) DataStatus(Load.READY) else DataStatus(Load.ERROR, if (ok) "location unavailable" else "location permission denied")
                bump(); refetchDependents(name)
            }
            "sensor" -> {
                val ev = evaluator()
                val sensorName = Values.str(call.args.firstOrNull()?.let { ev.eval(it) })
                val hz = (call.named["hz"]?.let { Values.num(ev.eval(it)) } ?: 10.0).coerceIn(0.5, 60.0)
                jobs[name] = scope.launch {
                    status[name] = DataStatus(Load.LOADING); bump()
                    val handle = host.sensor(sensorName, hz) { v -> data[name] = v; status[name] = DataStatus(Load.READY); bump() }
                    if (handle == null) { status[name] = DataStatus(Load.ERROR, "no $sensorName sensor on this phone"); bump() }
                    else sensors[name] = handle
                }
            }
            else -> { /* store(), port(), and plain expressions are computed on read */ }
        }
    }

    private suspend fun fetch(name: String, call: Expr.Call) {
        val f = http ?: run { status[name] = DataStatus(Load.ERROR, "offline"); bump(); return }
        status[name] = DataStatus(Load.LOADING); bump()
        try {
            // wait briefly for values the URL depends on (e.g. location)
            val deps = HashSet<String>(); Linter.collectIdents(call) { deps += it }
            repeat(40) { if (deps.none { status[it]?.load == Load.LOADING }) return@repeat; delay(100) }
            val ev = evaluator()
            val url = Values.str(ev.eval(call.args.first()))
            if (Regex("""=\s*(&|$)|null|undefined""").containsMatchIn(url) && deps.any { it in sources && data[it] == null }) {
                status[name] = DataStatus(Load.ERROR, "waiting for ${deps.first { it in sources && data[it] == null }}"); bump(); return
            }
            @Suppress("UNCHECKED_CAST")
            val headers = (call.named["headers"]?.let { ev.eval(it) } as? Map<String, Any?>)?.mapValues { Values.str(it.value) } ?: emptyMap()
            val hosts = program.needs.filter { it.startsWith("http:") }.map { it.removePrefix("http:") }.toSet()
            val v = Values.normalize(f.get(url, headers, hosts))
            val pick = call.named["path"]?.let { Values.str(evaluator().eval(it)) }
            data[name] = if (pick != null) pick.split('.').fold(v) { acc, k -> evaluator().member(acc, k) } else v
            status[name] = DataStatus(Load.READY)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            status[name] = DataStatus(Load.ERROR, e.message ?: "couldn't load")
            reportError("$name: ${e.message ?: "load failed"}")
        }
        bump()
    }

    private fun refetchDependents(changed: String) {
        sources.forEach { (k, e) ->
            if (e is Expr.Call && e.callee == "get") {
                var uses = false; Linter.collectIdents(e) { if (it == changed) uses = true }
                if (uses) startSource(k, e)
            }
        }
    }

    fun refresh(name: String? = null) {
        if (name == null) sources.forEach { (k, e) -> startSource(k, e) } else sources[name]?.let { startSource(name, it) }
        bump()
    }

    // ---------------------------------------------------------------- evaluation

    fun evaluator(locals: Map<String, Any?> = emptyMap()): Evaluator = Evaluator(resolve = ::resolve, locals = locals, unknownNames = unknownNames)

    private val computing = ThreadLocal.withInitial { HashSet<String>() }
    private val ambient = ThreadLocal<Map<String, Any?>>()

    /**
     * Evaluates with extra names (like a canvas's `t`, `w`, `h`) visible to computed values too,
     * so `dots = map(range(9), i => ... t ...)` can be defined once and animate inside a Draw.
     */
    fun <T> withAmbient(locals: Map<String, Any?>, block: () -> T): T {
        val prev = ambient.get(); ambient.set(locals)
        try { return block() } finally { if (prev == null) ambient.remove() else ambient.set(prev) }
    }

    fun resolve(name: String): Any? {
        synchronized(lock) { if (state.containsKey(name)) return state[name] }
        if (data.containsKey(name)) return data[name]
        val src = sources[name] ?: program.data[name]
        if (src != null) {
            val call = src as? Expr.Call
            return when (call?.callee) {
                "get", "location", "sensor" -> data[name]
                "store" -> datasets.rows(Values.str(evaluator().eval(call.args.first())))
                "port" -> ports.read(Values.str(evaluator().eval(call.args.first())))
                else -> { // computed value; guard against self-reference
                    val busy = computing.get()
                    if (!busy.add(name)) return null
                    try { safe { evaluator(ambient.get() ?: emptyMap()).eval(src) } } finally { busy.remove(name) }
                }
            }
        }
        program.ports[name]?.let { p -> return if (p.source != null) safe { evaluator().eval(p.source) } else ports.read("${program.meta.title}.$name") }
        if (name in program.nodes) return NodeValue(program.nodes[name]!!.callee, program.nodes[name]!!.args, program.nodes[name]!!.named, name)
        if (name in program.fns) return Missing // fns are actions, not values
        return Missing
    }

    fun statusOf(name: String) = status[name]

    /** Evaluate for display; errors become null and are reported, never crash. */
    fun safe(block: () -> Any?): Any? = try { block() } catch (e: Exception) { reportError(e.message ?: "error"); null }

    // ---------------------------------------------------------------- actions

    /** Run an action expression (from `on=...`), with item locals like `it`, `key`, `value`. */
    fun fire(action: Expr?, locals: Map<String, Any?> = emptyMap()) {
        if (action == null) return
        onAction?.invoke(describe(action))
        try { run(action, locals) } catch (e: Exception) { reportError(e.message ?: "action failed") }
        changed()
    }

    private fun describe(e: Expr): String = when (e) { is Expr.Call -> e.callee; is Expr.Ident -> e.name; is Expr.ListLit -> e.items.joinToString("+") { describe(it) }; else -> "action" }

    private fun changed() { bump(); onStateChanged?.invoke(snapshot()) }

    fun snapshot(): Map<String, Any?> = synchronized(lock) { Values.copy(state) as Map<String, Any?> }

    private fun run(e: Expr, locals: Map<String, Any?>) {
        when (e) {
            is Expr.ListLit -> e.items.forEach { run(it, locals) }
            is Expr.Cond -> if (Values.truthy(evaluator(locals).eval(e.test))) run(e.then, locals) else run(e.otherwise, locals)
            is Expr.Ident -> when {
                e.name in program.fns -> runFn(e.name, emptyList(), locals)
                e.name in jsFunctions() -> runJs(e.name, emptyList())
                locals[e.name] is Lambda -> evaluator(locals).invoke(locals[e.name], emptyList())
                else -> reportError("no action named ${e.name}")
            }
            is Expr.Binary -> if (e.op == "&&") { if (Values.truthy(evaluator(locals).eval(e.left))) run(e.right, locals) } else evaluator(locals).eval(e)
            is Expr.Call -> call(e, locals)
            else -> evaluator(locals).eval(e)
        }
    }

    private fun jsFunctions(): Set<String> = Linter.jsFunctionNames(program.js).toSet()

    private fun runFn(name: String, args: List<Any?>, locals: Map<String, Any?>) {
        val f = program.fns[name]!!
        val l = HashMap(locals); f.params.forEachIndexed { i, p -> l[p] = args.getOrNull(i) }
        run(f.body, l)
    }

    private fun runJs(fn: String, args: List<Any?>) {
        val eng = script ?: run { reportError("logic engine unavailable"); return }
        val src = program.js ?: return
        scope.launch {
            jsMutex.lock()
            try {
                val snap = snapshot()
                val r = eng.call(src, fn, args, snap)
                r.state?.let { s -> synchronized(lock) { s.forEach { (k, v) -> if (k in program.state) state[k] = Values.normalize(v) } } }
                r.effects.forEach { effect(it) }
                r.later?.let { l -> scope.launch { applyLater(r.state, l) } }
            } catch (e: Exception) { reportError(e.message ?: "logic error") } finally { jsMutex.unlock() }
            changed()
        }
    }

    /** After the delay, apply only what the timers changed, so taps made meanwhile are kept. */
    private suspend fun applyLater(before: Map<String, Any?>?, l: ScriptResult.Later) {
        kotlinx.coroutines.delay(l.ms)
        jsMutex.lock()
        try {
            l.state?.let { s -> synchronized(lock) { s.forEach { (k, v) -> if (k in program.state && v != before?.get(k)) state[k] = Values.normalize(v) } } }
            l.effects.forEach { effect(it) }
        } finally { jsMutex.unlock() }
        changed()
    }

    private fun effect(fx: List<Any?>) {
        when (Values.str(fx.getOrNull(0))) {
            "toast" -> host.toast(Values.str(fx.getOrNull(1)))
            "haptic" -> host.haptic(Values.str(fx.getOrNull(1)))
            "ask" -> host.ask(Values.str(fx.getOrNull(1)))
            "speak" -> host.speak(Values.str(fx.getOrNull(1)))
            "open" -> openSafe(Values.str(fx.getOrNull(1)))
            "save" -> (fx.getOrNull(2) as? Map<*, *>)?.let { row -> datasets.append(Values.str(fx[1]), row.entries.associate { it.key.toString() to Values.normalize(it.value) }) }
        }
    }

    private fun openSafe(url: String) { if (url.startsWith("https://") || url.startsWith("geo:") || url.startsWith("tel:") || url.startsWith("mailto:")) host.openUrl(url) else reportError("can only open https links") }

    private fun call(c: Expr.Call, locals: Map<String, Any?>) {
        val ev = evaluator(locals)
        fun arg(i: Int) = c.args.getOrNull(i)?.let { ev.eval(it) }
        fun named(k: String) = c.named[k]?.let { ev.eval(it) }
        // the app's own functions win over built-in action names
        if (c.callee in program.fns) { runFn(c.callee, c.args.map { ev.eval(it) }, locals); return }
        if (c.callee in jsFunctions()) { runJs(c.callee, c.args.map { ev.eval(it) }); return }
        when (c.callee) {
            "set" -> assign(c.args.getOrNull(0) ?: return, arg(1), locals)
            "inc", "dec" -> { val t = c.args.getOrNull(0) ?: return; val by = c.args.getOrNull(1)?.let { Values.num(ev.eval(it)) } ?: 1.0
                var v = Values.num(ev.eval(t)) + if (c.callee == "inc") by else -by
                named("max")?.let { v = minOf(v, Values.num(it)) }; named("min")?.let { v = maxOf(v, Values.num(it)) }
                assign(t, v, locals) }
            "toggle" -> { val t = c.args.getOrNull(0) ?: return; assign(t, !Values.truthy(ev.eval(t)), locals) }
            "push", "add" -> { val t = c.args.getOrNull(0) ?: return
                if (c.callee == "add" && t is Expr.Lit && t.value is String) { datasets.append(t.value, rowOf(arg(1))); return }
                val list = Values.list(ev.eval(t)).toMutableList(); list += Values.copy(arg(1)); assign(t, list, locals) }
            "prepend" -> { val t = c.args.getOrNull(0) ?: return; val list = Values.list(ev.eval(t)).toMutableList(); list.add(0, Values.copy(arg(1))); assign(t, list, locals) }
            "remove" -> { val t = c.args.getOrNull(0) ?: return; val what = c.args.getOrNull(1)
                val list = Values.list(ev.eval(t)).toMutableList()
                when (val w = what?.let { ev.eval(it) }) {
                    is Lambda -> list.removeAll { Values.truthy(ev.invoke(w, listOf(it))) }
                    is Double -> if (w.toInt() in list.indices) list.removeAt(w.toInt())
                    else -> list.removeAll { Values.equal(it, w) || (it is Map<*, *> && w is Map<*, *> && it["id"] != null && it["id"] == w["id"]) }
                }
                assign(t, list, locals) }
            "clear" -> { val t = c.args.getOrNull(0) ?: return
                if (t is Expr.Lit && t.value is String) datasets.clear(t.value) else assign(t, when (ev.eval(t)) { is List<*> -> emptyList<Any?>(); is Map<*, *> -> emptyMap<String, Any?>(); is Double -> 0.0; else -> "" }, locals) }
            "reset" -> synchronized(lock) { val e2 = evaluator(); program.state.forEach { (k, e) -> state[k] = safe { Values.copy(e2.eval(e)) } } }
            "save" -> datasets.append(Values.str(arg(0)), rowOf(arg(1)))
            "update" -> datasets.update(Values.str(arg(0)), Values.str(arg(1)), rowOf(arg(2)))
            "delete" -> datasets.delete(Values.str(arg(0)), Values.str((arg(1) as? Map<*, *>)?.get("id") ?: arg(1)))
            "toast" -> host.toast(Values.str(arg(0)))
            "haptic" -> host.haptic(Values.str(arg(0) ?: "tick"))
            "speak", "say" -> host.speak(Values.str(arg(0)))
            "open" -> openSafe(Values.str(arg(0)))
            "copy" -> host.copy(Values.str(arg(0)))
            "share" -> host.share(Values.str(arg(0)))
            "ask" -> host.ask(Values.str(arg(0)))
            "notify" -> { val every = named("every")?.let { Values.num(it).toLong() } ?: 0L
                host.notify(Values.str(arg(0)), Values.str(arg(1)), (named("after")?.let { Values.num(it) } ?: arg(2)?.let { Values.num(it) } ?: if (every > 0) every.toDouble() else 0.0).toLong(), every) }
            "stopNotify", "cancelNotify" -> host.stopNotify(Values.str(arg(0)))
            "refresh", "reload" -> refresh(c.args.getOrNull(0)?.let { (it as? Expr.Ident)?.name ?: Values.str(ev.eval(it)) })
            "after", "delay" -> { val secs = Values.num(arg(0)); val act = c.args.getOrNull(1) ?: return
                scope.launch { delay((secs * 1000).toLong().coerceIn(0, 3_600_000)); fire(act, locals) } }
            "importCsv" -> { val ds = Values.str(arg(0)); scope.launch {
                val text = host.pickText("text/*") ?: return@launch
                val rows = Csv.parse(text); rows.forEach { datasets.append(ds, it) }
                host.toast("Imported ${rows.size} rows"); changed() } }
            "if" -> if (Values.truthy(arg(0))) c.args.getOrNull(1)?.let { run(it, locals) } else c.args.getOrNull(2)?.let { run(it, locals) }
            else -> when {
                c.callee in program.fns -> runFn(c.callee, c.args.map { ev.eval(it) }, locals)
                c.callee in jsFunctions() -> runJs(c.callee, c.args.map { ev.eval(it) })
                else -> ev.eval(c) // pure expression, e.g. a lambda call
            }
        }
    }

    private fun rowOf(v: Any?): Map<String, Any?> = when (v) {
        is Map<*, *> -> v.entries.associate { it.key.toString() to Values.copy(it.value) }
        null -> emptyMap()
        else -> mapOf("value" to v)
    }

    /** Assign to a path like `count`, `form.name`, `items[2].done`, or `it.done` inside a list item. */
    fun assign(target: Expr, value: Any?, locals: Map<String, Any?> = emptyMap()) {
        synchronized(lock) {
            val path = ArrayList<Any>()
            var t = target
            val ev = evaluator(locals)
            while (true) {
                when (t) {
                    is Expr.Member -> { path.add(0, t.name); t = t.target }
                    is Expr.Index -> { path.add(0, ev.eval(t.index) ?: 0.0); t = t.target }
                    is Expr.Ident -> break
                    else -> { reportError("can't change this value"); return }
                }
            }
            val rootName = (t as Expr.Ident).name
            // `it.done` inside a List item: write through to the source list element
            val itemRef = locals["\$ref:$rootName"] as? ItemRef
            if (itemRef != null) {
                val base = ArrayList<Any>(itemRef.path); base.addAll(path)
                writePath(itemRef.root, base, value); return
            }
            if (rootName !in state) {
                if (rootName in program.data || rootName in program.nodes) { reportError("$rootName can't be changed (it's not state)"); return }
                state[rootName] = null // tolerate a missing `state` line
            }
            writePath(rootName, path, value)
        }
    }

    private fun writePath(root: String, path: List<Any>, value: Any?) {
        if (path.isEmpty()) { state[root] = Values.normalize(Values.copy(value)); return }
        state[root] = setIn(state[root], path, 0, Values.normalize(Values.copy(value)))
    }

    private fun setIn(container: Any?, path: List<Any>, i: Int, value: Any?): Any? {
        val key = path[i]
        val last = i == path.size - 1
        return when {
            key is Double || (container is List<*> && key is String && key.toIntOrNull() != null) -> {
                val idx = Values.num(key).toInt()
                val list = Values.list(container).toMutableList()
                while (list.size <= idx && idx < 10_000) list += null
                if (idx < 0 || idx >= list.size) return container
                list[idx] = if (last) value else setIn(list[idx], path, i + 1, value); list
            }
            else -> {
                val m = LinkedHashMap<String, Any?>(); (container as? Map<*, *>)?.forEach { (k, v) -> m[k.toString()] = v }
                val k = Values.str(key)
                m[k] = if (last) value else setIn(m[k], path, i + 1, value); m
            }
        }
    }

    /** Item locals for a List row so `bind=it.done` and `set(it.done, true)` write back to the list. */
    fun itemLocals(listExpr: Expr?, index: Int, item: Any?, base: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val m = HashMap(base)
        m["it"] = item; m["item"] = item; m["index"] = index.toDouble()
        val root = rootPath(listExpr, base)
        if (root != null) m["\$ref:it"] = ItemRef(root.first, root.second + index.toDouble())
        if (root != null) m["\$ref:item"] = m["\$ref:it"]
        return m
    }

    private fun rootPath(e: Expr?, locals: Map<String, Any?>): Pair<String, List<Any>>? {
        var t = e ?: return null; val path = ArrayList<Any>()
        while (true) {
            when (t) {
                is Expr.Member -> { path.add(0, t.name); t = t.target }
                is Expr.Index -> { path.add(0, evaluator(locals).eval(t.index) ?: 0.0); t = t.target }
                is Expr.Ident -> {
                    (locals["\$ref:${t.name}"] as? ItemRef)?.let { return it.root to (it.path + path) }
                    return if (t.name in state) t.name to path else null
                }
                else -> return null
            }
        }
    }

    data class ItemRef(val root: String, val path: List<Any>)
}

/** Tiny CSV reader for imports (quoted fields, header row, numbers detected). */
object Csv {
    fun parse(text: String): List<Map<String, Any?>> {
        val rows = ArrayList<List<String>>()
        var field = StringBuilder(); var row = ArrayList<String>(); var q = false; var i = 0
        val delim = if (text.lineSequence().firstOrNull()?.count { it == ';' } ?: 0 > (text.lineSequence().firstOrNull()?.count { it == ',' } ?: 0)) ';' else ','
        while (i < text.length) {
            val c = text[i]
            when {
                q && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { field.append('"'); i++ }
                c == '"' -> q = !q
                !q && c == delim -> { row += field.toString(); field = StringBuilder() }
                !q && (c == '\n' || c == '\r') -> { if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++; row += field.toString(); field = StringBuilder(); if (row.any { it.isNotBlank() }) rows += row; row = ArrayList() }
                else -> field.append(c)
            }
            i++
        }
        row += field.toString(); if (row.any { it.isNotBlank() }) rows += row
        if (rows.size < 2) return emptyList()
        val header = rows[0].map { it.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "col" } }
        return rows.drop(1).take(50_000).map { r -> header.indices.associate { j ->
            val raw = r.getOrNull(j)?.trim() ?: ""
            header[j] to (raw.replace(",", "").toDoubleOrNull()?.takeIf { raw.isNotEmpty() && !raw.startsWith("0") || raw == "0" || raw.contains('.') } ?: raw)
        } }
    }
}
