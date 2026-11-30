package app.senfo.sul

import kotlinx.serialization.json.*
import kotlin.math.abs
import kotlin.math.floor

/**
 * Runtime values in Senfo are plain Kotlin values:
 * null, Boolean, Double (all numbers), String, List<Any?>, Map<String, Any?>,
 * plus [NodeValue] (a reference to a UI component) and [Lambda].
 */
object Values {
    fun truthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Double -> v != 0.0 && !v.isNaN()
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        is Collection<*> -> v.isNotEmpty()
        is Map<*, *> -> v.isNotEmpty()
        else -> true
    }

    fun num(v: Any?): Double = when (v) {
        null -> 0.0
        is Double -> v
        is Number -> v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        is String -> v.trim().replace(",", "").toDoubleOrNull() ?: 0.0
        else -> 0.0
    }

    fun numOrNull(v: Any?): Double? = when (v) {
        null -> null
        is Double -> v
        is Number -> v.toDouble()
        is String -> v.trim().replace(",", "").toDoubleOrNull()
        is Boolean -> if (v) 1.0 else 0.0
        else -> null
    }

    fun fmtNum(d: Double): String {
        if (d.isNaN()) return "–"
        if (d.isInfinite()) return if (d > 0) "∞" else "-∞"
        if (d == floor(d) && abs(d) < 1e15) return d.toLong().toString()
        val s = "%.6f".format(java.util.Locale.ROOT, d).trimEnd('0').trimEnd('.')
        return s
    }

    fun str(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is Double -> fmtNum(v)
        is Number -> fmtNum(v.toDouble())
        is Boolean -> v.toString()
        is List<*> -> v.joinToString(", ") { str(it) }
        is Map<*, *> -> toJson(v).toString()
        is NodeValue -> "<${v.type}>"
        else -> v.toString()
    }

    fun list(v: Any?): List<Any?> = when (v) {
        null -> emptyList()
        is List<*> -> v
        is Map<*, *> -> {
            // A map of parallel arrays (common in JSON APIs, e.g. {time:[..], temp:[..]})
            // becomes a list of row maps so charts and tables can use it directly.
            val arrays = v.entries.filter { it.value is List<*> }
            if (arrays.isNotEmpty() && arrays.size == v.size) {
                val n = arrays.maxOf { (it.value as List<*>).size }
                (0 until n).map { i -> arrays.associate { e -> e.key.toString() to (e.value as List<*>).getOrNull(i) } }
            } else listOf(v)
        }
        else -> listOf(v)
    }

    fun equal(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a == null && b == null
        if (a is Boolean || b is Boolean) return a is Boolean && b is Boolean && a == b
        if (a is Number || b is Number) {
            val x = numOrNull(a); val y = numOrNull(b)
            return x != null && y != null && x == y
        }
        if (a is String && b is String) return a == b
        return normalize(a) == normalize(b)
    }

    fun compare(a: Any?, b: Any?): Int {
        if (a is String && b is String) {
            val nx = a.toDoubleOrNull(); val ny = b.toDoubleOrNull()
            if (nx != null && ny != null) return nx.compareTo(ny)
            return a.compareTo(b, ignoreCase = true)
        }
        if (a == null && b != null) return -1
        if (b == null && a != null) return 1
        val x = numOrNull(a); val y = numOrNull(b)
        if (x != null && y != null) return x.compareTo(y)
        return str(a).compareTo(str(b))
    }

    /** Normalise numbers to Double recursively (JSON longs, ints). */
    fun normalize(v: Any?): Any? = when (v) {
        is Double -> v
        is Number -> v.toDouble()
        is List<*> -> v.map { normalize(it) }
        is Map<*, *> -> v.entries.associate { it.key.toString() to normalize(it.value) }
        else -> v
    }

    fun fromJson(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            e.isString -> e.content
            e.booleanOrNull != null -> e.boolean
            else -> e.doubleOrNull ?: e.content
        }
        is JsonArray -> e.map { fromJson(it) }
        is JsonObject -> LinkedHashMap<String, Any?>().apply { e.forEach { (k, v) -> put(k, fromJson(v)) } }
    }

    fun toJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is Boolean -> JsonPrimitive(v)
        is Double -> if (v == floor(v) && abs(v) < 1e15) JsonPrimitive(v.toLong()) else JsonPrimitive(v)
        is Number -> toJson(v.toDouble())
        is String -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { toJson(it) })
        is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value) })
        is NodeValue -> JsonPrimitive("<${v.type}>")
        else -> JsonPrimitive(v.toString())
    }

    fun parseJson(s: String): Any? = fromJson(Json.parseToJsonElement(s))

    /** Deep copy so state snapshots are never shared. */
    fun copy(v: Any?): Any? = when (v) {
        is List<*> -> v.mapTo(ArrayList()) { copy(it) }
        is Map<*, *> -> LinkedHashMap<String, Any?>().apply { v.forEach { (k, x) -> put(k.toString(), copy(x)) } }
        else -> v
    }

    fun typeName(v: Any?): String = when (v) {
        null -> "null"; is Boolean -> "bool"; is Number -> "number"; is String -> "text"
        is List<*> -> "list"; is Map<*, *> -> "object"; is NodeValue -> "component"; else -> "value"
    }
}

/** A UI component instance produced by evaluating `Type(args)` or a node id. */
data class NodeValue(
    val type: String,
    val positional: List<Expr>,
    val named: Map<String, Expr>,
    /** Id of the definition line, or null for inline components. */
    val id: String? = null,
    /** Local variables captured where an inline component was created (e.g. `it` in a list item). */
    val locals: Map<String, Any?> = emptyMap(),
)

/** `x => expr` closure. */
data class Lambda(val params: List<String>, val body: Expr, val locals: Map<String, Any?>)
