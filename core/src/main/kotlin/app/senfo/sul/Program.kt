package app.senfo.sul

/**
 * A parsed Senfo app. Built from SUL lines; every statement is keyed so a later
 * line with the same key replaces the earlier one. That makes edits ("patches")
 * just more SUL lines, and streaming just "apply each line as it arrives".
 */
data class Program(
    var meta: AppMeta = AppMeta(),
    val needs: LinkedHashSet<String> = LinkedHashSet(),
    val state: LinkedHashMap<String, Expr> = LinkedHashMap(),
    val data: LinkedHashMap<String, Expr> = LinkedHashMap(),
    val ports: LinkedHashMap<String, PortDecl> = LinkedHashMap(),
    val nodes: LinkedHashMap<String, Expr.Call> = LinkedHashMap(),
    val fns: LinkedHashMap<String, FnDecl> = LinkedHashMap(),
    var js: String? = null,
    var game: String? = null,
    var root: String? = null,
    /** Original source line for each key, used for printing back compactly. */
    val sources: LinkedHashMap<String, String> = LinkedHashMap(),
) {
    fun copyDeep(): Program = Program(
        meta.copy(extra = LinkedHashMap(meta.extra)), LinkedHashSet(needs), LinkedHashMap(state), LinkedHashMap(data),
        LinkedHashMap(ports), LinkedHashMap(nodes), LinkedHashMap(fns), js, game, root, LinkedHashMap(sources),
    )

    val isEmpty get() = nodes.isEmpty() && game == null && meta.title == null

    fun rootId(): String? = root?.takeIf { it in nodes } ?: nodes.keys.firstOrNull { it == "root" }
}

data class AppMeta(
    val title: String? = null,
    val icon: String? = null,
    val color: String? = null,
    val kind: String = "app",
    val extra: LinkedHashMap<String, Any?> = LinkedHashMap(),
)

data class PortDecl(val name: String, val direction: String, val type: String, val source: Expr?)

data class FnDecl(val name: String, val params: List<String>, val body: Expr)
