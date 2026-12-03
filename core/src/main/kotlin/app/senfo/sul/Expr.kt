package app.senfo.sul

/** Expression AST for SUL bindings and actions. */
sealed interface Expr {
    data class Lit(val value: Any?) : Expr
    /** String with `{expr}` interpolation parts (String or Expr). */
    data class Template(val parts: List<Any>) : Expr
    data class Ident(val name: String) : Expr
    data class Member(val target: Expr, val name: String) : Expr
    data class Index(val target: Expr, val index: Expr) : Expr
    data class Unary(val op: String, val operand: Expr) : Expr
    data class Binary(val op: String, val left: Expr, val right: Expr) : Expr
    data class Cond(val test: Expr, val then: Expr, val otherwise: Expr) : Expr
    data class ListLit(val items: List<Expr>) : Expr
    data class MapLit(val entries: List<Pair<String, Expr>>) : Expr
    data class Call(val callee: String, val args: List<Expr>, val named: Map<String, Expr>) : Expr
    data class LambdaExpr(val params: List<String>, val body: Expr) : Expr
}

class SulSyntaxError(message: String, val column: Int = -1) : Exception(message)

private enum class T { NUM, STR, RAW, IDENT, OP, LP, RP, LB, RB, LC, RC, COMMA, COLON, DOT, Q, ARROW, ASSIGN, COLOR, EOF }

private data class Tok(val t: T, val text: String, val pos: Int, val value: Any? = null)

private class Lexer(private val s: String) {
    var i = 0
    fun all(): List<Tok> {
        val out = ArrayList<Tok>()
        while (true) {
            val t = next(); out += t
            if (t.t == T.EOF) return out
        }
    }

    private fun next(): Tok {
        while (i < s.length && s[i].isWhitespace()) i++
        if (i >= s.length) return Tok(T.EOF, "", i)
        val c = s[i]; val start = i
        if (c.isDigit() || (c == '.' && i + 1 < s.length && s[i + 1].isDigit())) {
            while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == '_')) i++
            if (i < s.length && (s[i] == 'e' || s[i] == 'E') && i + 1 < s.length && (s[i + 1].isDigit() || s[i + 1] == '-')) {
                i += 2; while (i < s.length && s[i].isDigit()) i++
            }
            val txt = s.substring(start, i).replace("_", "")
            return Tok(T.NUM, txt, start, txt.toDoubleOrNull() ?: throw SulSyntaxError("bad number '$txt'", start))
        }
        if (c == '#' && i + 1 < s.length && s[i + 1].isLetterOrDigit()) {
            i++; while (i < s.length && s[i].isLetterOrDigit()) i++
            return Tok(T.COLOR, s.substring(start, i), start, s.substring(start, i))
        }
        if (c.isLetter() || c == '_' || c == '$') {
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '$')) i++
            return Tok(T.IDENT, s.substring(start, i), start)
        }
        if (c == '"') return string(start, interpolate = true)
        if (c == '\'') return string(start, interpolate = false)
        if (c == '`') return string(start, interpolate = true, quote = '`')
        i++
        fun two(n: Char) = i < s.length && s[i] == n
        return when (c) {
            '(' -> Tok(T.LP, "(", start); ')' -> Tok(T.RP, ")", start)
            '[' -> Tok(T.LB, "[", start); ']' -> Tok(T.RB, "]", start)
            '{' -> Tok(T.LC, "{", start); '}' -> Tok(T.RC, "}", start)
            ',' -> Tok(T.COMMA, ",", start); ':' -> Tok(T.COLON, ":", start)
            '.' -> Tok(T.DOT, ".", start); '?' -> if (two('?')) { i++; Tok(T.OP, "??", start) } else Tok(T.Q, "?", start)
            '=' -> when {
                two('=') -> { i++; if (two('=')) i++; Tok(T.OP, "==", start) }
                two('>') -> { i++; Tok(T.ARROW, "=>", start) }
                else -> Tok(T.ASSIGN, "=", start)
            }
            '!' -> if (two('=')) { i++; if (two('=')) i++; Tok(T.OP, "!=", start) } else Tok(T.OP, "!", start)
            '<' -> if (two('=')) { i++; Tok(T.OP, "<=", start) } else Tok(T.OP, "<", start)
            '>' -> if (two('=')) { i++; Tok(T.OP, ">=", start) } else Tok(T.OP, ">", start)
            '&' -> if (two('&')) { i++; Tok(T.OP, "&&", start) } else throw SulSyntaxError("use && for and", start)
            '|' -> if (two('|')) { i++; Tok(T.OP, "||", start) } else throw SulSyntaxError("use || for or", start)
            '+', '-', '*', '/', '%' -> Tok(T.OP, c.toString(), start)
            else -> throw SulSyntaxError("unexpected '$c'", start)
        }
    }

    private fun string(start: Int, interpolate: Boolean, quote: Char = s[start]): Tok {
        i++ // opening quote
        val parts = ArrayList<Any>()
        val sb = StringBuilder()
        while (true) {
            if (i >= s.length) throw SulSyntaxError("unclosed string", start)
            val c = s[i]
            when {
                c == quote -> { i++; break }
                c == '\\' && i + 1 < s.length -> {
                    val n = s[i + 1]; i += 2
                    sb.append(when (n) { 'n' -> '\n'; 't' -> '\t'; 'u' -> {
                        val hex = s.substring(i, minOf(i + 4, s.length)); i += 4
                        hex.toIntOrNull(16)?.toChar() ?: '?'
                    }; else -> n })
                }
                interpolate && c == '{' -> {
                    // find matching } respecting nested braces and strings
                    var depth = 1; var j = i + 1; var inStr: Char? = null
                    while (j < s.length && depth > 0) {
                        val d = s[j]
                        if (inStr != null) { if (d == '\\') j++ else if (d == inStr) inStr = null }
                        else when (d) { '"', '\'' -> inStr = d; '{' -> depth++; '}' -> depth-- }
                        j++
                    }
                    if (depth != 0) throw SulSyntaxError("unclosed { in string", i)
                    val inner = s.substring(i + 1, j - 1)
                    if (inner.isBlank()) { sb.append("{}") } else {
                        if (sb.isNotEmpty()) { parts += sb.toString(); sb.clear() }
                        parts += ExprParser.parse(inner)
                    }
                    i = j
                }
                else -> { sb.append(c); i++ }
            }
        }
        if (sb.isNotEmpty() || parts.isEmpty()) parts += sb.toString()
        return if (parts.size == 1 && parts[0] is String) Tok(T.STR, s.substring(start, i), start, parts[0])
        else Tok(T.STR, s.substring(start, i), start, Expr.Template(parts))
    }
}

/** Pratt-style recursive descent parser for SUL expressions. */
class ExprParser private constructor(src: String) {
    private val toks = Lexer(src).all()
    private var p = 0

    companion object {
        const val MAX_DEPTH = 150
        fun parse(src: String): Expr {
            val ps = ExprParser(src)
            val e = ps.expr()
            if (ps.peek().t != T.EOF) throw SulSyntaxError("unexpected '${ps.peek().text}'", ps.peek().pos)
            return e
        }

        /** Parses `a, b=c, ...` (the inside of a call) — used for `app` and `need` lines. */
        fun parseArgs(src: String): Pair<List<Expr>, Map<String, Expr>> {
            if (src.isBlank()) return emptyList<Expr>() to emptyMap()
            val ps = ExprParser(src)
            val r = ps.args(T.EOF)
            return r
        }
    }

    private fun peek(o: Int = 0) = toks[minOf(p + o, toks.size - 1)]
    private fun take() = toks[p++]
    private fun expect(t: T, what: String): Tok {
        val k = peek(); if (k.t != t) throw SulSyntaxError("expected $what but found '${k.text.ifEmpty { "end" }}'", k.pos)
        return take()
    }

    private var depth = 0
    /** Real apps nest a few levels; thousands means a broken or hostile spec. Fail as a syntax error, not a stack overflow. */
    private inline fun <R> nested(block: () -> R): R {
        if (++depth > MAX_DEPTH) { depth = 0; throw SulSyntaxError("nested too deeply (over $MAX_DEPTH levels)", peek().pos) }
        try { return block() } finally { depth-- }
    }

    private fun expr(): Expr = nested { expr0() }

    private fun expr0(): Expr {
        // lambda: ident => body   or (a, b) => body
        if (peek().t == T.IDENT && peek(1).t == T.ARROW) {
            val name = take().text; take(); return Expr.LambdaExpr(listOf(name), expr())
        }
        if (peek().t == T.LP) {
            var j = 1; val names = ArrayList<String>(); var ok = true
            while (true) {
                val t = peek(j)
                if (t.t == T.RP) break
                if (t.t == T.IDENT) { names += t.text; j++; if (peek(j).t == T.COMMA) j++ } else { ok = false; break }
            }
            if (ok && peek(j + 1).t == T.ARROW) { p += j + 2; return Expr.LambdaExpr(names, expr()) }
        }
        return ternary()
    }

    private fun ternary(): Expr {
        val c = binary(0)
        if (peek().t == T.Q) {
            take(); val a = expr(); expect(T.COLON, "':'"); val b = expr()
            return Expr.Cond(c, a, b)
        }
        return c
    }

    private val prec = mapOf("??" to 1, "||" to 2, "&&" to 3, "==" to 4, "!=" to 4, "<" to 5, ">" to 5, "<=" to 5, ">=" to 5,
        "+" to 6, "-" to 6, "*" to 7, "/" to 7, "%" to 7)

    private fun binary(min: Int): Expr {
        var left = unary()
        var chain = 0
        while (true) {
            val t = peek()
            val op = when {
                t.t == T.OP && t.text in prec -> t.text
                t.t == T.IDENT && t.text == "and" -> "&&"
                t.t == T.IDENT && t.text == "or" -> "||"
                else -> null
            } ?: break
            val pr = prec[op]!!
            if (pr <= min) break
            if (++chain > MAX_DEPTH) throw SulSyntaxError("expression too long (over $MAX_DEPTH operators in a row)", t.pos)
            take()
            left = Expr.Binary(op, left, binary(pr))
        }
        return left
    }

    private fun unary(): Expr = nested { unary0() }

    private fun unary0(): Expr {
        val t = peek()
        if (t.t == T.OP && (t.text == "!" || t.text == "-")) { take(); return Expr.Unary(t.text, unary()) }
        if (t.t == T.IDENT && t.text == "not") { take(); return Expr.Unary("!", unary()) }
        return postfix(primary())
    }

    private fun postfix(e0: Expr): Expr {
        var e = e0
        while (true) {
            when (peek().t) {
                T.DOT -> { take(); val n = peek(); if (n.t != T.IDENT && n.t != T.NUM) throw SulSyntaxError("expected name after '.'", n.pos); take()
                    e = Expr.Member(e, if (n.t == T.NUM) Values.fmtNum(n.value as Double) else n.text) }
                T.LB -> { take(); val i = expr(); expect(T.RB, "']'"); e = Expr.Index(e, i) }
                T.LP -> {
                    // method-style call: a.b(x) -> b(a, x)
                    if (e is Expr.Member) { take(); val (a, n) = args(T.RP); e = Expr.Call(e.name, listOf(e.target) + a, n) }
                    else break
                }
                else -> break
            }
        }
        return e
    }

    private fun primary(): Expr {
        val t = take()
        return when (t.t) {
            T.NUM -> Expr.Lit(t.value)
            T.STR -> if (t.value is Expr) t.value else Expr.Lit(t.value)
            T.COLOR -> Expr.Lit(t.value)
            T.IDENT -> when (t.text) {
                "true", "yes" -> Expr.Lit(true)
                "false", "no" -> Expr.Lit(false)
                "null", "none", "nil", "undefined" -> Expr.Lit(null)
                else -> if (peek().t == T.LP) { take(); val (a, n) = args(T.RP); Expr.Call(t.text, a, n) } else Expr.Ident(t.text)
            }
            T.LP -> { val e = expr(); expect(T.RP, "')'"); e }
            T.LB -> {
                val items = ArrayList<Expr>()
                while (peek().t != T.RB) {
                    items += expr()
                    if (peek().t == T.COMMA) take() else break
                }
                expect(T.RB, "']'"); Expr.ListLit(items)
            }
            T.LC -> {
                val entries = ArrayList<Pair<String, Expr>>()
                while (peek().t != T.RC) {
                    val k = take()
                    val key = when (k.t) {
                        T.IDENT -> k.text; T.STR -> (k.value as? String) ?: throw SulSyntaxError("bad key", k.pos)
                        T.NUM -> Values.fmtNum(k.value as Double)
                        else -> throw SulSyntaxError("expected key in {...}", k.pos)
                    }
                    if (peek().t == T.COLON || peek().t == T.ASSIGN) { take(); entries += key to expr() }
                    else entries += key to Expr.Ident(key) // shorthand {a, b}
                    if (peek().t == T.COMMA) take() else break
                }
                expect(T.RC, "'}'"); Expr.MapLit(entries)
            }
            T.EOF -> throw SulSyntaxError("expression ended early", t.pos)
            else -> throw SulSyntaxError("unexpected '${t.text}'", t.pos)
        }
    }

    /** Arguments until [end]: positional exprs and `name=expr` / `name: expr` pairs. */
    private fun args(end: T): Pair<List<Expr>, Map<String, Expr>> {
        val pos = ArrayList<Expr>(); val named = LinkedHashMap<String, Expr>()
        while (peek().t != end && peek().t != T.EOF) {
            if (peek().t == T.IDENT && (peek(1).t == T.ASSIGN || (peek(1).t == T.COLON && end != T.EOF))) {
                val n = take().text; take(); named[n] = expr()
            } else pos += expr()
            if (peek().t == T.COMMA) take() else if (end != T.EOF) break
        }
        if (end == T.RP) expect(T.RP, "')'") else if (peek().t != T.EOF) throw SulSyntaxError("unexpected '${peek().text}'", peek().pos)
        return pos to named
    }
}
