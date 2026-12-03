package app.senfo.ui.render

import app.senfo.catalog.Catalog
import app.senfo.runtime.AppRuntime
import app.senfo.runtime.Load
import app.senfo.sul.*

/** Everything a component needs while rendering: the runtime, local vars (`it`, `index`) and a version to force refresh. */
data class RenderCtx(val rt: AppRuntime, val locals: Map<String, Any?> = emptyMap(), val version: Long = 0, val depth: Int = 0) {
    fun ev() = rt.evaluator(locals)
    fun with(extra: Map<String, Any?>) = copy(locals = locals + extra, depth = depth + 1)
    fun deeper() = copy(depth = depth + 1)
}

/** Reads a component's arguments by slot name, positional or named, evaluating lazily and safely. */
class Props(val node: NodeValue, val ctx: RenderCtx) {
    private val contract = Catalog.resolve(node.type)
    private val slots = contract?.slots?.map { it.removeSuffix("...") } ?: emptyList()
    private val ev = ctx.rt.evaluator(ctx.locals + node.locals)
    val locals: Map<String, Any?> get() = ctx.locals + node.locals

    fun expr(name: String): Expr? {
        node.named[name]?.let { return it }
        val i = slots.indexOf(name)
        if (i >= 0 && !(contract!!.vararg && i == slots.size - 1)) return node.positional.getOrNull(i)
        return null
    }

    fun has(name: String) = expr(name) != null
    fun value(name: String): Any? = expr(name)?.let { e -> ctx.rt.safe { ev.eval(e) } }
    fun str(name: String, d: String = ""): String = value(name)?.let { Values.str(it) } ?: d
    fun strOrNull(name: String): String? = value(name)?.let { Values.str(it) }
    fun num(name: String, d: Double): Double = value(name)?.let { Values.numOrNull(it) } ?: d
    fun bool(name: String, d: Boolean = false): Boolean = expr(name)?.let { Values.truthy(value(name)) } ?: d
    fun list(name: String): List<Any?> = Values.list(value(name))

    /** Children: the vararg slot plus anything positional beyond fixed slots. */
    fun children(): List<Any?> {
        if (contract?.vararg != true) return emptyList()
        val fixed = slots.size - 1
        return node.positional.drop(fixed).flatMap { e ->
            when (val v = ctx.rt.safe { ev.eval(e) }) { is List<*> -> v; null -> emptyList(); else -> listOf(v) }
        }
    }

    /** True if the value is still loading (shows a shimmer instead of an empty widget). */
    fun loading(name: String): Boolean {
        if (value(name) != null) return false
        val e = expr(name) ?: return false
        var busy = false
        app.senfo.lint.Linter.collectIdents(e) { if (ctx.rt.statusOf(it)?.load == Load.LOADING) busy = true }
        return busy
    }

    fun failed(name: String): String? {
        val e = expr(name) ?: return null
        var err: String? = null
        app.senfo.lint.Linter.collectIdents(e) { ctx.rt.statusOf(it)?.let { s -> if (s.load == Load.ERROR) err = s.error } }
        return err
    }

    fun fire(name: String, extra: Map<String, Any?> = emptyMap()) = ctx.rt.fire(expr(name), locals + extra)
    fun assignBind(v: Any?) { expr("bind")?.let { ctx.rt.assign(it, v, locals) } }
    fun bound(): Any? = expr("bind")?.let { e -> ctx.rt.safe { ev.eval(e) } }
}
