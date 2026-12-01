package app.senfo.sul

/** Marker for "name not found" so null values stay distinguishable. */
object Missing

class EvalError(message: String) : Exception(message)

/**
 * Evaluates SUL expressions. Pure: it never changes state (actions live in the runtime).
 * [resolve] looks up free names (state, data, node ids); [locals] hold lambda and list-item vars.
 */
class Evaluator(
    val resolve: (String) -> Any? = { Missing },
    val locals: Map<String, Any?> = emptyMap(),
    val unknownNames: MutableSet<String>? = null,
) {
    companion object {
        /** An evaluator with no state, for literal-ish metadata. */
        val constant = Evaluator()
        const val MAX_LIST = 100_000
    }

    fun withLocals(extra: Map<String, Any?>): Evaluator = Evaluator(resolve, locals + extra, unknownNames)

    fun eval(e: Expr): Any? = when (e) {
        is Expr.Lit -> e.value
        is Expr.Template -> buildString { e.parts.forEach { p -> append(if (p is Expr) Values.str(eval(p)) else p as String) } }
        is Expr.Ident -> lookup(e.name)
        is Expr.Member -> member(eval(e.target), e.name)
        is Expr.Index -> index(eval(e.target), eval(e.index))
        is Expr.Unary -> when (e.op) {
            "!" -> !Values.truthy(eval(e.operand))
            "-" -> -Values.num(eval(e.operand))
            else -> throw EvalError("bad operator ${e.op}")
        }
        is Expr.Binary -> binary(e)
        is Expr.Cond -> if (Values.truthy(eval(e.test))) eval(e.then) else eval(e.otherwise)
        is Expr.ListLit -> e.items.map { eval(it) }
        is Expr.MapLit -> LinkedHashMap<String, Any?>().apply { e.entries.forEach { (k, v) -> put(k, eval(v)) } }
        is Expr.LambdaExpr -> Lambda(e.params, e.body, locals)
        is Expr.Call -> call(e)
    }

    fun lookup(name: String): Any? {
        if (name in locals) return locals[name]
        val v = resolve(name)
        if (v !== Missing) return v
        when (name) {
            "PI", "pi" -> return Math.PI
            "E" -> return Math.E
        }
        unknownNames?.add(name)
        return null
    }

    fun member(t: Any?, name: String): Any? = when (t) {
        null -> null
        is Map<*, *> -> if (t.containsKey(name)) t[name] else when (name) {
            "length", "size", "count" -> t.size.toDouble(); "keys" -> t.keys.map { it.toString() }; "values" -> t.values.toList()
            else -> null
        }
        is List<*> -> when (name) {
            "length", "size", "count" -> t.size.toDouble()
            "first" -> t.firstOrNull(); "last" -> t.lastOrNull()
            else -> name.toIntOrNull()?.let { t.getOrNull(it) } ?: t.map { member(it, name) } // pluck
        }
        is String -> when (name) { "length", "size" -> t.length.toDouble(); "upper" -> t.uppercase(); "lower" -> t.lowercase(); else -> null }
        else -> null
    }

    fun index(t: Any?, i: Any?): Any? = when (t) {
        is List<*> -> { val n = Values.num(i).toInt(); t.getOrNull(if (n < 0) t.size + n else n) }
        is Map<*, *> -> if (i is Number && !t.containsKey(Values.str(i))) Values.list(t).let { rows -> if (rows.size == 1 && rows[0] === t) null else rows.getOrNull(i.toInt()) } else t[Values.str(i)]
        is String -> { val n = Values.num(i).toInt(); t.getOrNull(if (n < 0) t.length + n else n)?.toString() }
        else -> null
    }

    private fun binary(e: Expr.Binary): Any? {
        when (e.op) {
            "&&" -> { val l = eval(e.left); return if (!Values.truthy(l)) l else eval(e.right) }
            "||" -> { val l = eval(e.left); return if (Values.truthy(l)) l else eval(e.right) }
            "??" -> return eval(e.left) ?: eval(e.right)
        }
        val a = eval(e.left); val b = eval(e.right)
        return when (e.op) {
            "+" -> when {
                a is String || b is String -> Values.str(a) + Values.str(b)
                a is List<*> && b is List<*> -> a + b
                a is List<*> -> a + listOf(b)
                a is Map<*, *> && b is Map<*, *> -> LinkedHashMap<String, Any?>().apply { a.forEach { (k, v) -> put(k.toString(), v) }; b.forEach { (k, v) -> put(k.toString(), v) } }
                else -> Values.num(a) + Values.num(b)
            }
            "-" -> Values.num(a) - Values.num(b)
            "*" -> if (a is String && b is Number) a.repeat(Values.num(b).toInt().coerceIn(0, 1000)) else Values.num(a) * Values.num(b)
            "/" -> Values.num(a) / Values.num(b)
            "%" -> Values.num(a) % Values.num(b)
            "==" -> Values.equal(a, b)
            "!=" -> !Values.equal(a, b)
            "<" -> Values.compare(a, b) < 0
            ">" -> Values.compare(a, b) > 0
            "<=" -> Values.compare(a, b) <= 0
            ">=" -> Values.compare(a, b) >= 0
            else -> throw EvalError("bad operator ${e.op}")
        }
    }

    private fun call(e: Expr.Call): Any? {
        if (e.callee.first().isUpperCase()) return NodeValue(e.callee, e.args, e.named, null, locals)
        // a local lambda called by name
        (locals[e.callee] as? Lambda ?: (resolve(e.callee) as? Lambda))?.let { l -> return invoke(l, e.args.map { eval(it) }) }
        val f = Builtins.fns[e.callee] ?: Builtins.fns[e.callee.lowercase()]
            ?: throw EvalError("unknown function '${e.callee}'")
        return f(this, e.args.map { eval(it) }, e.named.mapValues { eval(it.value) })
    }

    fun invoke(fn: Any?, args: List<Any?>): Any? = when (fn) {
        is Lambda -> {
            val m = HashMap<String, Any?>(fn.locals)
            fn.params.forEachIndexed { i, p -> m[p] = args.getOrNull(i) }
            if (fn.params.isEmpty()) m["it"] = args.firstOrNull()
            Evaluator(resolve, locals + m, unknownNames).eval(fn.body)
        }
        is String -> args.firstOrNull().let { member(it, fn) } // field name shortcut
        null -> args.firstOrNull()
        else -> throw EvalError("not a function")
    }
}
