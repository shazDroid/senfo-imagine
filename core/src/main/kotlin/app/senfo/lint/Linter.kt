package app.senfo.lint

import app.senfo.catalog.Catalog
import app.senfo.sul.*

data class LintReport(
    /** Automatic fixes applied (told to the harness, not the user). */
    val fixes: MutableList<String> = mutableListOf(),
    /** Problems the model should repair. */
    val errors: MutableList<String> = mutableListOf(),
    val warnings: MutableList<String> = mutableListOf(),
) {
    val ok get() = errors.isEmpty()
    /** One short line per error, the only thing sent back to the model for a repair. */
    fun repairPrompt(parseIssues: List<ParseIssue> = emptyList()): String = buildString {
        parseIssues.forEach { appendLine("line ${it.line} `${it.text.take(80)}`: ${it.message}") }
        errors.forEach { appendLine(it) }
    }.trim()
}

/**
 * Deterministic UI linter. It fixes common model mistakes without another model call
 * (unknown component names, wrong control for the data, missing root, unreachable
 * nodes, cycles, missing capability declarations) and reports what it could not fix.
 */
object Linter {
    fun lint(p: Program, final: Boolean = true): LintReport {
        val r = LintReport()
        // 1. component names and props
        for ((id, call) in p.nodes.entries.toList()) {
            val fixed = fixCall(call, r, "`$id`")
            if (fixed != call) { p.nodes[id] = fixed; if (p.sources.containsKey(id)) p.sources[id] = "$id = " + ExprPrinter.print(fixed) }
        }
        p.fns.entries.toList().forEach { (k, f) -> val nb = fixExpr(f.body, r, "fn $k"); if (nb != f.body) { p.fns[k] = f.copy(body = nb); if (p.sources.containsKey("fn.$k")) p.sources["fn.$k"] = "fn $k(${f.params.joinToString(", ")}) = " + ExprPrinter.print(nb) } }

        // 2. root
        val referenced = HashSet<String>()
        p.nodes.forEach { (id, call) -> collectIdents(call) { if (it in p.nodes && it != id) referenced += it } }
        if (p.rootId() == null && p.nodes.isNotEmpty()) {
            val tops = p.nodes.keys.filter { it !in referenced }
            if (tops.size == 1) p.root = tops[0]
            else {
                p.nodes["root"] = Expr.Call("Column", tops.map { Expr.Ident(it) }, emptyMap())
                p.root = "root"; p.sources["root"] = "root = Column(${tops.joinToString(", ")})"
            }
            r.fixes += "added root"
        }
        // 3. cycles
        p.rootId()?.let { breakCycles(p, it, r) }
        // 4. undefined references and unreachable nodes
        if (final) {
            val known = HashSet<String>().apply { addAll(p.nodes.keys); addAll(p.state.keys); addAll(p.data.keys); addAll(p.fns.keys); addAll(p.ports.keys)
                addAll(listOf("it", "index", "key", "value", "loc", "item", "row", "PI", "E", "event", "photo")) }
            jsFunctionNames(p.js).forEach { known += it }
            val undefined = LinkedHashSet<String>()
            val lambdaParams = HashSet<String>()
            val everything = p.nodes.values + p.state.values + p.data.values + p.fns.values.map { it.body } + p.ports.values.mapNotNull { it.source }
            everything.forEach { collectLambdaParams(it, lambdaParams) }
            p.fns.values.forEach { f -> lambdaParams += f.params }
            everything.forEach { e -> collectIdents(e) { if (it !in known && it !in lambdaParams && it !in Builtins.fns) undefined += it } }
            if (undefined.isNotEmpty()) r.errors += "undefined: ${undefined.joinToString(", ")} (define them or remove the reference)"
            val reachable = HashSet<String>()
            p.rootId()?.let { walk(p, it, reachable) }
            val orphans = p.nodes.keys.filter { it !in reachable }
            if (orphans.isNotEmpty()) r.warnings += "not shown: ${orphans.joinToString(", ")}"
            if (p.nodes.isEmpty() && p.game == null) r.errors += "no components: write a root = Column(...) line"
        }
        // 5. capabilities implied by usage
        inferNeeds(p, r)
        // 6. games
        if (p.game != null && p.nodes.values.none { usesType(it, "Game") }) {
            val rid = p.rootId()
            if (rid == null) { p.nodes["root"] = Expr.Call("Game", emptyList(), emptyMap()); p.root = "root" }
            else p.nodes[rid] = p.nodes[rid]!!.let { c -> if (c.callee == "Column") c.copy(args = c.args + Expr.Call("Game", emptyList(), emptyMap())) else Expr.Call("Column", listOf(Expr.Ident(rid + "_0"), Expr.Call("Game", emptyList(), emptyMap())), emptyMap()).also { p.nodes[rid + "_0"] = c } }
            r.fixes += "added Game canvas"
        }
        if (final && p.nodes.values.any { usesType(it, "Game") } && p.game.isNullOrBlank()) r.errors += "Game() needs a `game` block (game ... end)"
        return r
    }

    private fun usesType(e: Expr, type: String): Boolean { var f = false; walkExpr(e) { if (it is Expr.Call && it.callee == type) f = true }; return f }

    private fun fixCall(call: Expr.Call, r: LintReport, where: String): Expr.Call {
        val fixed = fixExpr(call, r, where)
        return fixed as? Expr.Call ?: Expr.Call("Text", listOf(fixed), emptyMap())
    }

    /** Rewrites component calls inside any expression. */
    fun fixExpr(e: Expr, r: LintReport, where: String): Expr = when (e) {
        is Expr.Call -> if (e.callee.first().isUpperCase()) fixComponent(e, r, where) else e.copy(args = e.args.map { fixExpr(it, r, where) }, named = e.named.mapValues { fixExpr(it.value, r, where) })
        is Expr.ListLit -> e.copy(items = e.items.map { fixExpr(it, r, where) })
        is Expr.MapLit -> e.copy(entries = e.entries.map { it.first to fixExpr(it.second, r, where) })
        is Expr.Cond -> e.copy(then = fixExpr(e.then, r, where), otherwise = fixExpr(e.otherwise, r, where))
        is Expr.LambdaExpr -> e.copy(body = fixExpr(e.body, r, where))
        is Expr.Binary -> e.copy(left = fixExpr(e.left, r, where), right = fixExpr(e.right, r, where))
        else -> e
    }

    private fun fixComponent(c0: Expr.Call, r: LintReport, where: String): Expr {
        var c = c0
        val contract = Catalog.resolve(c.callee) ?: Catalog.nearest(c.callee)
        if (contract == null) {
            r.errors += "$where: unknown component ${c.callee} (use one of the listed components)"
            return Expr.Call("Text", listOf(c.args.firstOrNull() ?: Expr.Lit(c.callee)), emptyMap())
        }
        if (contract.name != c.callee) { r.fixes += "${c.callee}→${contract.name}"; c = c.copy(callee = contract.name) }
        // named props
        val slotNames = contract.slots.map { it.removeSuffix("...") }
        val named = LinkedHashMap<String, Expr>()
        for ((k, v) in c.named) {
            val key = propAlias(contract.name, k)
            if (key in contract.props || key in slotNames || key.startsWith("on")) named[key] = fixExpr(v, r, where)
            else r.warnings += "$where: ${contract.name} has no '$k' (dropped)"
        }
        // too many positional args for a fixed-slot component
        var args = c.args.map { fixExpr(it, r, where) }
        if (!contract.vararg && args.size > slotNames.size && slotNames.isNotEmpty()) {
            r.warnings += "$where: ${contract.name} takes ${slotNames.size} plain values; extra dropped"
            args = args.take(slotNames.size)
        }
        c = c.copy(args = args, named = named)
        return choiceFix(c, r)
    }

    private fun propAlias(type: String, k: String): String = when (k) {
        "onClick", "onPress", "action", "onTap" -> if (type == "Button" || type == "Keypad") "on" else "onTap"
        "children", "content" -> k
        "text", "label" -> if (type == "Text") "value" else if (type == "Badge") "text" else "label"
        "colour" -> "color"
        "variant", "kind" -> if (type == "Chart") "type" else "style"
        "items", "rows" -> if (type == "List") "items" else if (type == "Table" || type == "Chart") "data" else k
        "value", "binding", "model", "state" -> if (type in setOf("Input", "Toggle", "Slider", "Select", "Chips", "Stepper", "Rating", "Camera")) "bind" else k
        "placeholder" -> "hint"
        "columns" -> if (type == "Grid") "cols" else if (type == "Table") "cols" else k
        "spacing" -> "gap"
        "subtitle" -> "sub"
        "emoji" -> if (type == "Icon") "emoji" else "icon"
        "seconds", "duration" -> "seconds"
        else -> k
    }

    /** Right control for the choice: tiny sets become Chips, rich rows become a Table. */
    private fun choiceFix(c: Expr.Call, r: LintReport): Expr {
        if (c.callee != "Select" && c.callee != "Chips") return c
        val opts = c.named["options"] ?: (if (c.callee == "Chips") c.args.firstOrNull() else null) ?: return c
        val list = (opts as? Expr.ListLit)?.items ?: return c
        val richRows = list.isNotEmpty() && list.all { it is Expr.MapLit && it.entries.size >= 3 }
        if (richRows) {
            r.fixes += "${c.callee} of multi-field rows→Table"
            val cols = (list[0] as Expr.MapLit).entries.map { Expr.Lit(it.first) }
            return Expr.Call("Table", listOf(opts), buildMap { put("cols", Expr.ListLit(cols)); c.named["on"]?.let { put("onRow", it) } })
        }
        if (c.callee == "Select" && list.size in 2..3) {
            r.fixes += "Select of ${list.size}→Chips"
            return Expr.Call("Chips", listOf(opts), c.named.filterKeys { it != "options" && it != "label" })
        }
        if (c.callee == "Chips" && list.size > 8 && c.named["multi"] == null) {
            r.fixes += "Chips of ${list.size}→Select"
            return Expr.Call("Select", listOf(Expr.Lit("")), c.named + ("options" to opts))
        }
        return c
    }

    private fun breakCycles(p: Program, root: String, r: LintReport) {
        val visiting = HashSet<String>(); val done = HashSet<String>()
        fun dfs(id: String) {
            visiting += id
            val call = p.nodes[id] ?: return
            val refs = LinkedHashSet<String>(); collectIdents(call) { if (it in p.nodes) refs += it }
            for (ref in refs) {
                if (ref in visiting) {
                    p.nodes[id] = removeIdent(call, ref) as Expr.Call
                    if (p.sources.containsKey(id)) p.sources[id] = "$id = " + ExprPrinter.print(p.nodes.getValue(id))
                    r.fixes += "broke loop $id→$ref"
                } else if (ref !in done) dfs(ref)
            }
            visiting -= id; done += id
        }
        dfs(root)
    }

    private fun removeIdent(e: Expr, name: String): Expr = when (e) {
        is Expr.Call -> e.copy(args = e.args.filterNot { it is Expr.Ident && it.name == name }.map { removeIdent(it, name) },
            named = e.named.filterValues { !(it is Expr.Ident && it.name == name) }.mapValues { removeIdent(it.value, name) })
        is Expr.ListLit -> e.copy(items = e.items.filterNot { it is Expr.Ident && it.name == name }.map { removeIdent(it, name) })
        else -> e
    }

    private fun walk(p: Program, id: String, seen: MutableSet<String>) {
        if (!seen.add(id)) return
        p.nodes[id]?.let { collectIdents(it) { n -> if (n in p.nodes) walk(p, n, seen) } }
    }

    fun walkExpr(e: Expr, f: (Expr) -> Unit) {
        f(e)
        when (e) {
            is Expr.Template -> e.parts.forEach { if (it is Expr) walkExpr(it, f) }
            is Expr.Member -> walkExpr(e.target, f)
            is Expr.Index -> { walkExpr(e.target, f); walkExpr(e.index, f) }
            is Expr.Unary -> walkExpr(e.operand, f)
            is Expr.Binary -> { walkExpr(e.left, f); walkExpr(e.right, f) }
            is Expr.Cond -> { walkExpr(e.test, f); walkExpr(e.then, f); walkExpr(e.otherwise, f) }
            is Expr.ListLit -> e.items.forEach { walkExpr(it, f) }
            is Expr.MapLit -> e.entries.forEach { walkExpr(it.second, f) }
            is Expr.Call -> { e.args.forEach { walkExpr(it, f) }; e.named.values.forEach { walkExpr(it, f) } }
            is Expr.LambdaExpr -> walkExpr(e.body, f)
            else -> {}
        }
    }

    /** Free identifiers (roots of member chains), excluding lambda parameters. */
    fun collectIdents(e: Expr, f: (String) -> Unit) {
        walkExpr(e) { if (it is Expr.Ident) f(it.name) }
    }

    private fun collectLambdaParams(e: Expr, out: MutableSet<String>) = walkExpr(e) { if (it is Expr.LambdaExpr) out += it.params }

    fun jsFunctionNames(js: String?): List<String> =
        js?.let { Regex("""function\s+([A-Za-z_$][\w$]*)""").findAll(it).map { m -> m.groupValues[1] }.toList() } ?: emptyList()

    private fun inferNeeds(p: Program, r: LintReport) {
        val all = p.nodes.values + p.data.values + p.state.values + p.fns.values.map { it.body } + p.ports.values.mapNotNull { it.source }
        all.forEach { e ->
            walkExpr(e) { x ->
                if (x is Expr.Call) {
                    when (x.callee) {
                        "get", "post" -> urlHost(x.args.firstOrNull())?.let { h -> if (p.needs.add("http:$h")) r.fixes += "need http:$h" }
                        "Camera" -> if (p.needs.add("camera")) r.fixes += "need camera"
                        "sensor" -> ((x.args.firstOrNull() as? Expr.Lit)?.value as? String)?.let { s -> if (p.needs.add("sensor:${s.lowercase()}")) r.fixes += "need sensor:$s" }
                        "location", "Map" -> if (p.needs.add("location")) r.fixes += "need location"
                        "notify" -> if (p.needs.add("notifications")) r.fixes += "need notifications"
                    }
                }
                if (x is Expr.Ident && x.name == "loc" && "loc" !in p.data && "loc" !in p.state) { if (p.needs.add("location")) r.fixes += "need location" }
            }
        }
        if (p.game != null && Regex("""\b(tilt|accel)""").containsMatchIn(p.game!!)) p.needs += "sensor:accelerometer"
        // Models sometimes declare needs that don't exist ("sensor:none"). Each would trigger a pointless
        // permission prompt, so drop anything Senfo can't actually provide.
        p.needs.filter { !knownNeed(it) }.forEach { p.needs.remove(it); r.fixes += "dropped unknown need $it" }
    }

    private val sensors = setOf("accelerometer", "tilt", "motion", "shake", "gyroscope", "gyro", "rotation", "light", "lux", "steps", "pedometer", "step",
        "compass", "heading", "magnetometer", "magnetic", "proximity", "pressure", "barometer", "altitude")
    fun knownNeed(n: String): Boolean = when {
        n.startsWith("http:") -> n.length > 5 && !n.contains(' ')
        n.startsWith("key:") -> n.length > 4
        n.startsWith("sensor:") -> n.removePrefix("sensor:").lowercase() in sensors
        else -> n in setOf("camera", "location", "mic", "notifications", "notify", "contacts", "files", "clipboard", "voice", "speech")
    }

    fun urlHost(e: Expr?): String? {
        val s = when (e) {
            is Expr.Lit -> e.value as? String
            is Expr.Template -> e.parts.firstOrNull() as? String
            else -> null
        } ?: return null
        return Regex("""^https://([A-Za-z0-9.-]+)""").find(s)?.groupValues?.get(1)?.lowercase()
    }
}
