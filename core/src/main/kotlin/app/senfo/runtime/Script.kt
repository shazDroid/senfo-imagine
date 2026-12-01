package app.senfo.runtime

/** What a JS handler did: the new state, queued host effects, and its return value. */
data class ScriptResult(val state: Map<String, Any?>?, val effects: List<List<Any?>>, val value: Any?)

class ScriptError(message: String) : Exception(message)

/**
 * Sandboxed logic engine for generated apps (QuickJS on the phone). It has no network, files
 * or device access: handlers get a JSON copy of `state`, change it, and may queue effects
 * through `host.*` (toast, haptic, ask, speak, save) which the kernel then checks and runs.
 */
interface ScriptEngine : AutoCloseable {
    suspend fun call(source: String, fn: String, args: List<Any?>, state: Map<String, Any?>): ScriptResult
    override fun close() {}
}

object JsGuard {
    /** Prelude defining the effect queue and loop guard. */
    fun prelude(deadlineMs: Long, maxTicks: Long) = """
        var __fx = [];
        var __ticks = 0, __deadline = Date.now() + $deadlineMs;
        function __t(){ if (++__ticks > $maxTicks || (__ticks % 1000 === 0 && Date.now() > __deadline)) throw new Error("Logic took too long"); return true; }
        var host = {
          toast: function(m){ __fx.push(["toast", String(m)]); },
          haptic: function(k){ __fx.push(["haptic", k || "tick"]); },
          ask: function(m){ __fx.push(["ask", String(m)]); },
          speak: function(m){ __fx.push(["speak", String(m)]); },
          save: function(ds, row){ __fx.push(["save", String(ds), row]); },
          open: function(u){ __fx.push(["open", String(u)]); }
        };
        var bridge = { call: function(n, a, cb){ __fx.push(["bridge", String(n), (a === undefined ? null : a), (cb ? String(cb) : null)]); } };
        var console = { log: function(){}, warn: function(){}, error: function(){} };
    """.trimIndent()

    /**
     * Makes every loop call `__t()` in its condition so an endless loop throws instead of
     * freezing the phone: `while (c)` → `while (__t() && (c))`, `for (a; b; c)` → `for (a; __t() && (b); c)`.
     * Strings and comments are skipped.
     */
    fun instrument(src: String): String {
        val out = StringBuilder(src.length + 64)
        var i = 0
        fun isIdent(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'
        while (i < src.length) {
            val c = src[i]
            // strings and template literals
            if (c == '"' || c == '\'' || c == '`') {
                val st = i; i++
                while (i < src.length && src[i] != c) { if (src[i] == '\\') i++; i++ }
                i++; out.append(src, st, minOf(i, src.length)); continue
            }
            if (c == '/' && i + 1 < src.length && src[i + 1] == '/') { val e = src.indexOf('\n', i).let { if (it < 0) src.length else it }; out.append(src, i, e); i = e; continue }
            if (c == '/' && i + 1 < src.length && src[i + 1] == '*') { val e = src.indexOf("*/", i + 2).let { if (it < 0) src.length else it + 2 }; out.append(src, i, e); i = e; continue }
            val kw = when { src.startsWith("while", i) -> "while"; src.startsWith("for", i) -> "for"; else -> null }
            if (kw != null && (i == 0 || !isIdent(src[i - 1])) && (i + kw.length >= src.length || !isIdent(src[i + kw.length]))) {
                var j = i + kw.length
                while (j < src.length && src[j].isWhitespace()) j++
                if (j < src.length && src[j] == '(') {
                    val close = matchParen(src, j)
                    if (close > j) {
                        val inner = src.substring(j + 1, close)
                        val rewritten = if (kw == "while") "__t() && ($inner)" else {
                            val parts = splitTopLevel(inner, ';')
                            if (parts.size == 3) "${parts[0]}; __t() && (${parts[1].ifBlank { "true" }}); ${parts[2]}" else inner
                        }
                        out.append(kw).append(src, i + kw.length, j).append('(').append(rewritten).append(')')
                        i = close + 1; continue
                    }
                }
            }
            out.append(c); i++
        }
        return out.toString()
    }

    private fun matchParen(s: String, open: Int): Int {
        var depth = 0; var i = open
        while (i < s.length) {
            when (val c = s[i]) {
                '"', '\'', '`' -> { i++; while (i < s.length && s[i] != c) { if (s[i] == '\\') i++; i++ } }
                '(' -> depth++
                ')' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return -1
    }

    private fun splitTopLevel(s: String, sep: Char): List<String> {
        val out = ArrayList<String>(); var depth = 0; var st = 0; var i = 0
        while (i < s.length) {
            when (val c = s[i]) {
                '"', '\'', '`' -> { i++; while (i < s.length && s[i] != c) { if (s[i] == '\\') i++; i++ } }
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                else -> if (c == sep && depth == 0) { out += s.substring(st, i); st = i + 1 }
            }
            i++
        }
        out += s.substring(st)
        return out
    }

    /** Full program for one handler call. Returns a JSON string {s, fx, r} or {e}. */
    fun wrapCall(source: String, fn: String, argsJson: String, stateJson: String, deadlineMs: Long = 400, maxTicks: Long = 5_000_000): String = """
        (function(){
        ${prelude(deadlineMs, maxTicks)}
        var state = $stateJson;
        try {
        ${instrument(source)}
        if (typeof $fn !== "function") return JSON.stringify({e: "no function $fn"});
        var r = $fn.apply(null, $argsJson);
        return JSON.stringify({s: state, fx: __fx, r: (r === undefined ? null : r)});
        } catch (err) { return JSON.stringify({e: String(err && err.message || err)}); }
        })()
    """.trimIndent()
}
