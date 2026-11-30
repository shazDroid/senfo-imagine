package app.senfo.sul

/** Prints a [Program] back as compact SUL, used to show the model an app it should edit. */
object SulPrinter {
    fun print(p: Program): String = buildString {
        val src = p.sources
        src["app"]?.let { appendLine(it) } ?: p.meta.title?.let { appendLine("app \"$it\"" + (p.meta.icon?.let { i -> " icon=\"$i\"" } ?: "") + (p.meta.color?.let { c -> " color=$c" } ?: "")) }
        if (p.needs.isNotEmpty()) appendLine("need " + p.needs.joinToString(", "))
        p.state.keys.forEach { k -> appendLine(src["state.$k"] ?: "state $k = …") }
        p.data.keys.forEach { k -> appendLine(src["data.$k"] ?: "data $k = …") }
        p.ports.keys.forEach { k -> src["port.$k"]?.let { appendLine(it) } }
        p.fns.keys.forEach { k -> src["fn.$k"]?.let { appendLine(it) } }
        // root first, then the rest in definition order
        val rid = p.rootId()
        if (p.root != null && p.root != "root" && src["root"] != null) appendLine(src["root"])
        rid?.let { src[it]?.let { s -> appendLine(s) } }
        p.nodes.keys.filter { it != rid }.forEach { k -> src[k]?.let { appendLine(it) } }
        p.js?.let { appendLine("js"); appendLine(it); appendLine("end") }
        p.game?.let { appendLine("game"); appendLine(it); appendLine("end") }
    }.trimEnd()

    /** A short signature of the app (title, ports, state names) — what memory and "combine" prompts carry. */
    fun signature(p: Program): String = buildString {
        append(p.meta.title ?: "Untitled")
        if (p.ports.isNotEmpty()) append(" ports: " + p.ports.values.joinToString(", ") { "${it.direction} ${it.name}:${it.type}" })
        if (p.state.isNotEmpty()) append(" state: " + p.state.keys.take(8).joinToString(","))
        val stores = (p.data.values + p.ports.values.mapNotNull { it.source }).mapNotNull { e -> (e as? Expr.Call)?.takeIf { it.callee == "store" }?.args?.firstOrNull() }
            .mapNotNull { (it as? Expr.Lit)?.value as? String }.distinct()
        if (stores.isNotEmpty()) append(" stores: " + stores.joinToString(","))
    }
}
