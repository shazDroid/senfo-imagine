package app.senfo.sul

/** One problem found while parsing a line. */
data class ParseIssue(val line: Int, val text: String, val message: String)

/**
 * Line-based streaming parser for Senfo UI Language (SUL).
 *
 * Feed it text chunks as they stream from the model with [feed]; each complete
 * line is applied to [program] immediately, so the UI can render progressively.
 * Call [finish] at the end to flush the last line and any open block.
 *
 * Statements (one per line):
 * ```
 * app "Title" icon="☀️" color=#4FA3FF kind=app
 * need location, camera, http:api.open-meteo.com, key:openweather, sensor:accelerometer
 * state count = 0
 * data wx = get("https://api.example.com/x?lat={loc.lat}")
 * port out spends: Table = store("spends")
 * fn add(x) = push(items, x)
 * root = Column(hero, list)
 * hero = Hero("Hello", sub="world")
 * del hero
 * js            (multi-line JavaScript until a line that is exactly `end`)
 * game          (multi-line game script until `end`)
 * ```
 */
class SulParser(val program: Program = Program()) {
    private val buf = StringBuilder()
    private var lineNo = 0
    private var block: String? = null
    private val blockLines = ArrayList<String>()
    private var fence = false
    val issues = ArrayList<ParseIssue>()
    /** Keys touched by this parser, in order (useful to know what a patch changed). */
    val touched = LinkedHashSet<String>()
    var linesApplied = 0; private set
    private val listeners = ArrayList<(String) -> Unit>()

    fun onApplied(l: (String) -> Unit) { listeners += l }

    fun feed(chunk: String) {
        buf.append(chunk)
        while (true) {
            val nl = buf.indexOf("\n")
            if (nl < 0) break
            val line = buf.substring(0, nl)
            buf.delete(0, nl + 1)
            line(line)
        }
    }

    fun finish(): Program {
        if (buf.isNotEmpty()) { val l = buf.toString(); buf.clear(); line(l) }
        flushPending()
        if (block != null) closeBlock()
        return program
    }

    fun line(raw0: String) {
        lineNo++
        val raw = raw0.trimEnd('\r')
        if (block != null) {
            if (raw.trim() == "end" || raw.trim() == "```") { closeBlock(); return }
            blockLines += raw; return
        }
        val line = raw.trim()
        if (line.startsWith("```")) { fence = !fence; return } // tolerate markdown fences
        if (line.isEmpty() || line.startsWith("# ") || line == "#" || line.startsWith("//")) return
        // Models sometimes wrap one statement over several lines: `card = Card(` … `)`. Join until the brackets close.
        if (pending.isNotEmpty()) {
            if (startsStatement(line) || pendingLines >= MAX_JOIN) flushPending()
            else {
                pending.append(' ').append(line); pendingLines++
                if (openBrackets(pending) <= 0) flushPending()
                return
            }
        }
        if (openBrackets(line) > 0) { pending.append(line); pendingLines = 1; pendingLineNo = lineNo; return }
        applySafely(line)
    }

    private val pending = StringBuilder()
    private var pendingLines = 0
    private var pendingLineNo = 0

    private fun flushPending() {
        if (pending.isEmpty()) return
        val l = pending.toString(); pending.clear(); pendingLines = 0
        val keep = lineNo; lineNo = pendingLineNo
        applySafely(l)
        lineNo = keep
    }

    private val keywordStart = Regex("""^(state|data|fn|need|port|app|del)\s""")
    private val nodeStart = Regex("""^[a-z_][\w]*\s+=\s+[A-Z]\w*\(""")
    private fun startsStatement(line: String) = keywordStart.containsMatchIn(line) || line == "js" || line == "game" || nodeStart.containsMatchIn(line)

    /** Opening minus closing brackets outside string literals. */
    private fun openBrackets(s: CharSequence): Int {
        var n = 0; var inStr = false; var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inStr) { if (c == '\\') i++ else if (c == '"') inStr = false }
            else when (c) { '"' -> inStr = true; '(', '[', '{' -> n++; ')', ']', '}' -> n-- }
            i++
        }
        return n
    }

    private fun applySafely(line: String) {
        try {
            apply(line)
        } catch (e: SulSyntaxError) {
            issues += ParseIssue(lineNo, line, e.message ?: "syntax error")
        } catch (e: Exception) {
            issues += ParseIssue(lineNo, line, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun closeBlock() {
        val text = blockLines.joinToString("\n")
        when (block) {
            "js" -> { program.js = mergeJs(program.js, text); mark("js", "js\n$text\nend") }
            "game" -> { program.game = text; mark("game", "game\n$text\nend") }
        }
        block = null; blockLines.clear()
    }

    /** New JS functions replace same-named old ones; others are kept. */
    private fun mergeJs(old: String?, new: String): String {
        if (old.isNullOrBlank()) return new
        val newNames = Regex("""function\s+([A-Za-z_$][\w$]*)""").findAll(new).map { it.groupValues[1] }.toSet()
        if (newNames.isEmpty()) return old + "\n" + new
        val kept = splitFunctions(old).filter { (name, _) -> name == null || name !in newNames }.joinToString("\n") { it.second }
        return (kept + "\n" + new).trim()
    }

    private fun splitFunctions(src: String): List<Pair<String?, String>> {
        val out = ArrayList<Pair<String?, String>>()
        val re = Regex("""(?m)^\s*function\s+([A-Za-z_$][\w$]*)""")
        val starts = re.findAll(src).map { it.range.first to it.groupValues[1] }.toList()
        if (starts.isEmpty()) return listOf(null to src)
        if (starts[0].first > 0) out += null to src.substring(0, starts[0].first)
        starts.forEachIndexed { i, (s, name) ->
            val e = if (i + 1 < starts.size) starts[i + 1].first else src.length
            out += name to src.substring(s, e).trimEnd()
        }
        return out
    }

    private fun mark(key: String, src: String) {
        program.sources[key] = src
        touched += key; linesApplied++
        listeners.forEach { it(key) }
    }

    private fun apply(line: String) {
        val word = line.takeWhile { it.isLetterOrDigit() || it == '_' || it == '$' }
        val rest = line.substring(word.length).trimStart()
        when {
            word == "js" && rest.isEmpty() -> { block = "js"; return }
            word == "game" && rest.isEmpty() -> { block = "game"; return }
            word == "app" && !rest.startsWith("=") -> {
                val (pos, named) = ExprParser.parseArgs(rest)
                val ev = Evaluator.constant
                val m = program.meta
                val title = pos.firstOrNull()?.let { Values.str(ev.eval(it)) } ?: m.title
                val extra = LinkedHashMap(m.extra)
                named.forEach { (k, v) -> if (k !in setOf("icon", "color", "colour", "kind", "mood", "title")) extra[k] = ev.eval(v) }
                val newMeta = m.copy(
                    title = named["title"]?.let { Values.str(ev.eval(it)) } ?: title,
                    icon = named["icon"]?.let { Values.str(ev.eval(it)) } ?: m.icon,
                    color = (named["color"] ?: named["colour"] ?: named["mood"])?.let { Values.str(ev.eval(it)) } ?: m.color,
                    kind = named["kind"]?.let { Values.str(ev.eval(it)) } ?: m.kind,
                    extra = extra,
                )
                setMeta(newMeta)
                mark("app", line)
            }
            word == "need" && !rest.startsWith("=") -> {
                rest.split(',').map { it.trim().trim('"') }.filter { it.isNotEmpty() }.forEach { program.needs += it.lowercase().let { n -> if (n.startsWith("http:") || n.startsWith("key:")) it.trim() else n } }
                mark("need", "need " + program.needs.joinToString(", "))
            }
            word == "state" && !rest.startsWith("=") -> {
                val (name, ex) = assignment(rest)
                program.state[name] = ex; mark("state.$name", line)
            }
            word == "data" && !rest.startsWith("=") -> {
                val (name, ex) = assignment(rest)
                program.data[name] = ex; mark("data.$name", line)
            }
            word == "port" && !rest.startsWith("=") -> port(rest, line)
            word == "fn" && !rest.startsWith("=") -> fn(rest, line)
            word == "del" && !rest.startsWith("=") -> rest.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.forEach { delete(it) }
            word == "root" && rest.startsWith("=") && isBareIdent(rest.substring(1).trim()) -> {
                program.root = rest.substring(1).trim(); mark("root", line)
            }
            word.isNotEmpty() && rest.startsWith("=") && !rest.startsWith("==") -> {
                val ex = ExprParser.parse(rest.substring(1).trim())
                if (ex is Expr.Call && !ex.callee.first().isUpperCase() && word != "root" && (ex.callee in Builtins.fns || ex.callee in setOf("get", "location", "sensor", "store", "port"))) {
                    // `rings = map(range(3), ...)` is a computed value, same as `data rings = ...`
                    program.data[word] = ex; mark("data.$word", line); return
                }
                val call = when {
                    ex is Expr.Call && ex.callee.first().isUpperCase() -> ex
                    ex is Expr.Call -> throw SulSyntaxError("'${ex.callee}' is not a component (components start with a capital letter)")
                    else -> Expr.Call("Text", listOf(ex), emptyMap()) // `x = "hello"` shows text
                }
                program.nodes[word] = call
                if (word == "root") program.root = "root"
                mark(word, line)
            }
            else -> throw SulSyntaxError("can't read this line")
        }
    }

    private fun setMeta(m: AppMeta) { program.meta = m }

    private fun isBareIdent(s: String) = s.isNotEmpty() && s.all { it.isLetterOrDigit() || it == '_' } && !s.first().isDigit()

    private fun assignment(rest: String): Pair<String, Expr> {
        val eq = rest.indexOf('=')
        if (eq <= 0) throw SulSyntaxError("expected name = value")
        val name = rest.substring(0, eq).trim()
        if (!isBareIdent(name)) throw SulSyntaxError("bad name '$name'")
        return name to ExprParser.parse(rest.substring(eq + 1).trim())
    }

    private fun port(rest: String, line: String) {
        // port out spends: Table = expr    |    port in budget: Number
        val m = Regex("""^(in|out)\s+([A-Za-z_]\w*)\s*(?::\s*([A-Za-z_<>\[\], ]+?))?\s*(?:=\s*(.+))?$""").find(rest)
            ?: throw SulSyntaxError("expected: port out name: Type = value")
        val (dir, name, type, src) = m.destructured
        program.ports[name] = PortDecl(name, dir, type.ifBlank { "Any" }.trim(), src.takeIf { it.isNotBlank() }?.let { ExprParser.parse(it) })
        mark("port.$name", line)
    }

    private fun fn(rest: String, line: String) {
        val m = Regex("""^([A-Za-z_]\w*)\s*(?:\(([^)]*)\))?\s*=\s*(.+)$""").find(rest)
            ?: throw SulSyntaxError("expected: fn name(args) = action")
        val (name, params, body) = m.destructured
        program.fns[name] = FnDecl(name, params.split(',').map { it.trim() }.filter { it.isNotEmpty() }, ExprParser.parse(body))
        mark("fn.$name", line)
    }

    private fun delete(id: String) {
        val removed = program.nodes.remove(id) != null || program.state.remove(id) != null ||
            program.data.remove(id) != null || program.fns.remove(id) != null || program.ports.remove(id) != null
        program.sources.keys.removeAll { it == id || it.endsWith(".$id") }
        if (program.root == id) program.root = null
        if (!removed) issues += ParseIssue(lineNo, "del $id", "nothing named '$id' to delete")
        touched += "-$id"; linesApplied++
        listeners.forEach { it("-$id") }
    }

    companion object {
        const val MAX_JOIN = 40
        fun parse(src: String, into: Program = Program()): SulParser = SulParser(into).apply { feed(src); finish() }
    }
}
