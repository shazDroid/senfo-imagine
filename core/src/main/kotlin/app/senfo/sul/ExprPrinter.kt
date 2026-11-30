package app.senfo.sul

/** Prints an expression back to SUL source (used after the linter rewrites a node). Round-trips through [ExprParser]. */
object ExprPrinter {
    fun print(e: Expr): String = when (e) {
        is Expr.Lit -> lit(e.value)
        is Expr.Template -> "\"" + e.parts.joinToString("") { p -> if (p is String) esc(p) else "{" + print(p as Expr) + "}" } + "\""
        is Expr.Ident -> e.name
        is Expr.Member -> wrap(e.target) + "." + e.name
        is Expr.Index -> wrap(e.target) + "[" + print(e.index) + "]"
        is Expr.Unary -> e.op + wrap(e.operand)
        is Expr.Binary -> wrap(e.left) + " " + e.op + " " + wrap(e.right)
        is Expr.Cond -> wrap(e.test) + " ? " + wrap(e.then) + " : " + wrap(e.otherwise)
        is Expr.ListLit -> "[" + e.items.joinToString(", ") { print(it) } + "]"
        is Expr.MapLit -> "{" + e.entries.joinToString(", ") { (k, v) -> key(k) + ": " + print(v) } + "}"
        is Expr.Call -> e.callee + "(" + (e.args.map { print(it) } + e.named.map { (k, v) -> "$k=" + print(v) }).joinToString(", ") + ")"
        is Expr.LambdaExpr -> (if (e.params.size == 1) e.params[0] else "(" + e.params.joinToString(", ") + ")") + " => " + print(e.body)
    }

    private fun wrap(e: Expr) = when (e) { is Expr.Binary, is Expr.Cond, is Expr.LambdaExpr, is Expr.Unary -> "(" + print(e) + ")"; else -> print(e) }
    private fun key(k: String) = if (k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) k else "\"" + esc(k) + "\""
    private fun lit(v: Any?): String = when (v) {
        null -> "null"
        is Boolean -> v.toString()
        is Number -> Values.fmtNum(v.toDouble())
        is String -> if (v.matches(Regex("#[0-9A-Fa-f]{3,8}"))) v else "\"" + esc(v) + "\""
        else -> "\"" + esc(v.toString()) + "\""
    }
    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("{", "\\{")
}
