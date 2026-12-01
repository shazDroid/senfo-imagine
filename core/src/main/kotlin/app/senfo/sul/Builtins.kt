package app.senfo.sul

import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.*

typealias Builtin = (ev: Evaluator, args: List<Any?>, named: Map<String, Any?>) -> Any?

/**
 * Pure helper functions available in SUL expressions. Kept small and obvious so the
 * model can use them from a one-line hint each (see [docs]).
 */
object Builtins {
    var clock: () -> Long = { System.currentTimeMillis() }
    var zone: ZoneId = ZoneId.systemDefault()
    private val rnd = java.util.Random()

    private fun n(a: List<Any?>, i: Int, d: Double = 0.0) = a.getOrNull(i)?.let { Values.num(it) } ?: d
    private fun s(a: List<Any?>, i: Int) = Values.str(a.getOrNull(i))
    private fun l(a: List<Any?>, i: Int) = Values.list(a.getOrNull(i))

    /** Numbers from a list, optionally through a field name or lambda. */
    private fun nums(ev: Evaluator, a: List<Any?>): List<Double> {
        if (a.size > 1 && a[0] !is List<*>) return a.map { Values.num(it) } // min(1,2,3)
        val list = l(a, 0)
        val f = a.getOrNull(1)
        return list.map { Values.num(if (f != null) ev.invoke(f, listOf(it)) else it) }
    }

    private fun key(ev: Evaluator, f: Any?, item: Any?): Any? = if (f == null) item else ev.invoke(f, listOf(item))

    private fun instant(v: Any?): ZonedDateTime? = when (v) {
        null -> ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock()), zone)
        is Number -> ZonedDateTime.ofInstant(Instant.ofEpochMilli(v.toLong()), zone)
        is String -> runCatching { ZonedDateTime.parse(v) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(v).atZone(zone) }.getOrNull()
            ?: runCatching { LocalDate.parse(v.take(10)).atStartOfDay(zone) }.getOrNull()
            ?: v.toDoubleOrNull()?.let { ZonedDateTime.ofInstant(Instant.ofEpochMilli(it.toLong()), zone) }
        else -> null
    }

    fun fmt(v: Any?, pattern: String): String {
        val d = Values.numOrNull(v) ?: return Values.str(v)
        return when {
            pattern == "%" || pattern == "pct" -> Values.fmtNum((d * 100).roundTo(1)) + "%"
            pattern == "money" || pattern == "$" -> money(d, "")
            pattern == "short" || pattern == "compact" -> compact(d)
            pattern.matches(Regex("0(\\.0+)?")) -> "%.${pattern.substringAfter('.', "").length}f".format(Locale.ROOT, d)
            pattern == "," || pattern == "0,0" -> "%,.0f".format(Locale.ROOT, d)
            pattern.matches(Regex("0,0\\.0+")) -> "%,.${pattern.substringAfter('.').length}f".format(Locale.ROOT, d)
            else -> Values.fmtNum(d)
        }
    }

    private fun Double.roundTo(digits: Int): Double { val p = 10.0.pow(digits); return Math.round(this * p) / p }

    fun hslHex(h: Double, sPct: Double, lPct: Double, alpha: Double): String {
        val hh = ((h % 360) + 360) % 360; val s = (sPct / 100).coerceIn(0.0, 1.0); val l = (lPct / 100).coerceIn(0.0, 1.0)
        val c = (1 - kotlin.math.abs(2 * l - 1)) * s; val x = c * (1 - kotlin.math.abs((hh / 60) % 2 - 1)); val m = l - c / 2
        val (r, g, b) = when { hh < 60 -> Triple(c, x, 0.0); hh < 120 -> Triple(x, c, 0.0); hh < 180 -> Triple(0.0, c, x); hh < 240 -> Triple(0.0, x, c); hh < 300 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x) }
        fun ch(v: Double) = ((v + m) * 255).toInt().coerceIn(0, 255)
        return "#%02X%02X%02X%02X".format((alpha.coerceIn(0.0, 1.0) * 255).toInt(), ch(r), ch(g), ch(b))
    }

    fun compact(d: Double): String {
        val a = abs(d)
        return when {
            a >= 1e9 -> Values.fmtNum((d / 1e9).roundTo(1)) + "B"
            a >= 1e6 -> Values.fmtNum((d / 1e6).roundTo(1)) + "M"
            a >= 1e3 -> Values.fmtNum((d / 1e3).roundTo(1)) + "K"
            else -> Values.fmtNum(d.roundTo(2))
        }
    }

    fun money(d: Double, sym: String): String {
        val s = "%,.2f".format(Locale.ROOT, abs(d)).removeSuffix(".00")
        return (if (d < 0) "-" else "") + sym + s
    }

    /** Safe arithmetic for calculators: digits, + - * / % ^ ( ) . and a few math functions. */
    fun calc(src: String): Double {
        val clean = src.replace('×', '*').replace('÷', '/').replace('−', '-').replace("^", "**").replace(",", "")
        if (!clean.matches(Regex("""[0-9+\-*/%().\sA-Za-z_π]*"""))) return Double.NaN
        return Calc(clean.replace("π", "pi")).parse()
    }

    private class Calc(val s: String) {
        var i = 0
        fun parse(): Double { val v = expr(); skip(); return if (i < s.length) Double.NaN else v }
        fun skip() { while (i < s.length && s[i] == ' ') i++ }
        fun expr(): Double { var v = term(); while (true) { skip(); if (i >= s.length) return v
            when (s[i]) { '+' -> { i++; v += term() }; '-' -> { i++; v -= term() }; else -> return v } } }
        fun term(): Double { var v = power(); while (true) { skip(); if (i >= s.length) return v
            when { s.startsWith("**", i) -> return v
                s[i] == '*' -> { i++; v *= power() }; s[i] == '/' -> { i++; v /= power() }; s[i] == '%' -> { i++; v = if (i >= s.length || s[i] in "+-*/)") v / 100 else v % power() }
                else -> return v } } }
        fun power(): Double { val b = unary(); skip(); return if (s.startsWith("**", i)) { i += 2; b.pow(power()) } else b }
        fun unary(): Double { skip(); if (i < s.length && s[i] == '-') { i++; return -unary() }; if (i < s.length && s[i] == '+') { i++; return unary() }; return atom() }
        fun atom(): Double {
            skip()
            if (i >= s.length) return Double.NaN
            if (s[i] == '(') { i++; val v = expr(); skip(); if (i < s.length && s[i] == ')') i++; return v }
            if (s[i].isLetter()) {
                val st = i; while (i < s.length && s[i].isLetter()) i++
                val name = s.substring(st, i).lowercase()
                if (name == "pi") return PI; if (name == "e") return E
                val a = atom()
                return when (name) { "sqrt" -> sqrt(a); "sin" -> sin(a); "cos" -> cos(a); "tan" -> tan(a); "log" -> log10(a); "ln" -> ln(a); "abs" -> abs(a); else -> Double.NaN }
            }
            val st = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(st, i).toDoubleOrNull() ?: Double.NaN
        }
    }

    // WMO weather codes (used by Open-Meteo), so weather apps need no lookup tables in tokens.
    fun weatherIcon(code: Int): String = when (code) {
        0 -> "☀️"; 1 -> "🌤️"; 2 -> "⛅"; 3 -> "☁️"; 45, 48 -> "🌫️"
        in 51..57 -> "🌦️"; in 61..67 -> "🌧️"; in 71..77 -> "🌨️"; in 80..82 -> "🌧️"; 85, 86 -> "🌨️"; in 95..99 -> "⛈️"; else -> "🌡️"
    }
    fun weatherText(code: Int): String = when (code) {
        0 -> "Clear"; 1 -> "Mostly clear"; 2 -> "Partly cloudy"; 3 -> "Cloudy"; 45, 48 -> "Fog"
        in 51..57 -> "Drizzle"; in 61..67 -> "Rain"; in 71..77 -> "Snow"; in 80..82 -> "Showers"; 85, 86 -> "Snow showers"; in 95..99 -> "Thunderstorm"; else -> "—"
    }

    val fns: Map<String, Builtin> = buildMap {
        // math
        put("abs") { _, a, _ -> abs(n(a, 0)) }
        // drawing and motion helpers
        put("sin") { _, a, _ -> kotlin.math.sin(n(a, 0)) }
        put("cos") { _, a, _ -> kotlin.math.cos(n(a, 0)) }
        put("tan") { _, a, _ -> kotlin.math.tan(n(a, 0)) }
        put("atan2") { _, a, _ -> kotlin.math.atan2(n(a, 0), n(a, 1)) }
        put("pi") { _, _, _ -> PI }
        put("mod") { _, a, _ -> val m = n(a, 1, 1.0); if (m == 0.0) 0.0 else ((n(a, 0) % m) + m) % m }
        put("lerp") { _, a, _ -> n(a, 0) + (n(a, 1) - n(a, 0)) * n(a, 2) }
        /** hsl(hue 0-360, sat 0-100, light 0-100[, alpha 0-1]) → "#AARRGGBB" */
        put("hsl") { _, a, _ -> hslHex(n(a, 0), n(a, 1, 70.0), n(a, 2, 55.0), n(a, 3, 1.0)) }
        /** Deterministic pseudo-random 0..1 from a seed, so drawings don't flicker between frames. */
        put("noise") { _, a, _ -> val x = kotlin.math.sin(n(a, 0) * 12.9898 + n(a, 1) * 78.233) * 43758.5453; x - floor(x) }
        put("round") { _, a, _ -> val d = n(a, 1).toInt(); if (d == 0) Math.round(n(a, 0)).toDouble() else n(a, 0).roundTo(d) }
        put("floor") { _, a, _ -> floor(n(a, 0)) }
        put("ceil") { _, a, _ -> ceil(n(a, 0)) }
        put("sqrt") { _, a, _ -> sqrt(n(a, 0)) }
        put("pow") { _, a, _ -> n(a, 0).pow(n(a, 1)) }
        put("min") { ev, a, _ -> nums(ev, a).minOrNull() }
        put("max") { ev, a, _ -> nums(ev, a).maxOrNull() }
        put("clamp") { _, a, _ -> n(a, 0).coerceIn(n(a, 1), max(n(a, 1), n(a, 2))) }
        put("random") { _, a, _ -> if (a.isEmpty()) rnd.nextDouble() else { val lo = n(a, 0); val hi = n(a, 1, lo); if (a.size == 1) floor(rnd.nextDouble() * lo) else floor(lo + rnd.nextDouble() * (hi - lo + 1)) } }
        put("pick") { _, a, _ -> l(a, 0).let { if (it.isEmpty()) null else it[rnd.nextInt(it.size)] } }
        put("shuffle") { _, a, _ -> l(a, 0).shuffled(rnd) }
        put("pct") { _, a, _ -> if (n(a, 1) == 0.0) 0.0 else n(a, 0) / n(a, 1) }
        put("calc") { _, a, _ -> calc(s(a, 0)) }
        // lists
        put("len") { _, a, _ -> when (val v = a.getOrNull(0)) { is String -> v.length.toDouble(); is Map<*, *> -> v.size.toDouble(); null -> 0.0; else -> Values.list(v).size.toDouble() } }
        put("count") { ev, a, _ -> val f = a.getOrNull(1); l(a, 0).count { f == null || Values.truthy(ev.invoke(f, listOf(it))) }.toDouble() }
        put("sum") { ev, a, _ -> nums(ev, a).sum() }
        put("avg") { ev, a, _ -> nums(ev, a).let { if (it.isEmpty()) 0.0 else it.average() } }
        put("first") { _, a, _ -> l(a, 0).firstOrNull() }
        put("last") { _, a, _ -> l(a, 0).lastOrNull() }
        put("take") { _, a, _ -> l(a, 0).take(n(a, 1).toInt().coerceAtLeast(0)) }
        put("skip") { _, a, _ -> l(a, 0).drop(n(a, 1).toInt().coerceAtLeast(0)) }
        put("reverse") { _, a, _ -> when (val v = a.getOrNull(0)) { is String -> v.reversed(); else -> Values.list(v).reversed() } }
        put("sort") { ev, a, nm -> val f = a.getOrNull(1); val desc = Values.truthy(nm["desc"] ?: a.getOrNull(2))
            l(a, 0).sortedWith { x, y -> Values.compare(key(ev, f, x), key(ev, f, y)) }.let { if (desc) it.reversed() else it } }
        put("sortBy", get("sort")!!)
        put("filter") { ev, a, _ -> val list = l(a, 0); val f = a.getOrNull(1)
            if (a.size >= 3 && f is String) list.filter { Values.equal(ev.member(it, f), a[2]) } else list.filter { Values.truthy(ev.invoke(f, listOf(it))) } }
        put("where", get("filter")!!)
        put("find") { ev, a, _ -> val f = a.getOrNull(1); if (a.size >= 3 && f is String) l(a, 0).firstOrNull { Values.equal(ev.member(it, f), a[2]) } else l(a, 0).firstOrNull { Values.truthy(ev.invoke(f, listOf(it))) } }
        put("map") { ev, a, _ -> val f = a.getOrNull(1); l(a, 0).mapIndexed { i, it -> if (f is Lambda && f.params.size >= 2) ev.invoke(f, listOf(it, i.toDouble())) else ev.invoke(f, listOf(it)) } }
        put("pluck") { ev, a, _ -> l(a, 0).map { ev.member(it, s(a, 1)) } }
        put("unique") { ev, a, _ -> val f = a.getOrNull(1); l(a, 0).distinctBy { key(ev, f, it)?.let(Values::normalize) } }
        put("contains") { _, a, _ -> when (val v = a.getOrNull(0)) { is String -> v.contains(s(a, 1), ignoreCase = true); is Map<*, *> -> v.containsKey(s(a, 1)); else -> Values.list(v).any { Values.equal(it, a.getOrNull(1)) } } }
        put("has", get("contains")!!)
        put("indexOf") { _, a, _ -> l(a, 0).indexOfFirst { Values.equal(it, a.getOrNull(1)) }.toDouble() }
        put("range") { _, a, _ -> val (lo, hi) = if (a.size == 1) 0.0 to n(a, 0) - 1 else n(a, 0) to n(a, 1); val st = n(a, 2, 1.0).let { if (it == 0.0) 1.0 else abs(it) }
            generateSequence(lo) { it + st }.takeWhile { it <= hi }.take(Evaluator.MAX_LIST).toList() }
        put("join") { _, a, _ -> l(a, 0).joinToString(if (a.size > 1) s(a, 1) else ", ") { Values.str(it) } }
        put("flat") { _, a, _ -> l(a, 0).flatMap { Values.list(it) } }
        put("append") { _, a, _ -> l(a, 0) + a.drop(1) }
        put("without") { _, a, _ -> val idx = n(a, 1).toInt(); l(a, 0).filterIndexed { i, _ -> i != idx } }
        put("top") { ev, a, nm -> val f = nm["by"] ?: a.getOrNull(2); l(a, 0).sortedWith { x, y -> -Values.compare(key(ev, f, x), key(ev, f, y)) }.take(n(a, 1, 5.0).toInt()) }
        put("groupBy") { ev, a, nm ->
            // groupBy(txns, "category", sum="amount") -> [{key, count, sum, items}]
            val f = a.getOrNull(1); val sumF = nm["sum"] ?: a.getOrNull(2)
            l(a, 0).groupBy { Values.str(key(ev, f, it)) }.map { (k, items) ->
                linkedMapOf<String, Any?>("key" to k, "count" to items.size.toDouble(),
                    "sum" to (if (sumF != null) items.sumOf { Values.num(ev.invoke(sumF, listOf(it))) } else items.size.toDouble()), "items" to items)
            }.sortedByDescending { Values.num(it["sum"]) }
        }
        put("keys") { _, a, _ -> (a.getOrNull(0) as? Map<*, *>)?.keys?.map { it.toString() } ?: emptyList<Any?>() }
        put("values") { _, a, _ -> (a.getOrNull(0) as? Map<*, *>)?.values?.toList() ?: emptyList<Any?>() }
        put("entries") { _, a, _ -> (a.getOrNull(0) as? Map<*, *>)?.map { (k, v) -> linkedMapOf("key" to k.toString(), "value" to v) } ?: emptyList<Any?>() }
        put("zip") { _, a, _ -> val x = l(a, 0); val y = l(a, 1); x.indices.map { linkedMapOf("a" to x[it], "b" to y.getOrNull(it)) } }
        put("set") { _, a, _ -> val m = LinkedHashMap<String, Any?>(); (a.getOrNull(0) as? Map<*, *>)?.forEach { (k, v) -> m[k.toString()] = v }; m[s(a, 1)] = a.getOrNull(2); m } // pure object update
        // text
        put("upper") { _, a, _ -> s(a, 0).uppercase() }
        put("lower") { _, a, _ -> s(a, 0).lowercase() }
        put("title") { _, a, _ -> s(a, 0).split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } } }
        put("trim") { _, a, _ -> s(a, 0).trim() }
        put("split") { _, a, _ -> s(a, 0).split(if (a.size > 1) s(a, 1) else ",").map { it.trim() }.filter { it.isNotEmpty() } }
        put("replace") { _, a, _ -> s(a, 0).replace(s(a, 1), s(a, 2)) }
        put("slice") { _, a, _ -> when (val v = a.getOrNull(0)) {
            is String -> { val st = n(a, 1).toInt().coerceIn(0, v.length); val e = (if (a.size > 2) n(a, 2).toInt() else v.length).coerceIn(st, v.length); v.substring(st, e) }
            else -> { val list = Values.list(v); val st = n(a, 1).toInt().coerceIn(0, list.size); val e = (if (a.size > 2) n(a, 2).toInt() else list.size).coerceIn(st, list.size); list.subList(st, e) } } }
        put("startsWith") { _, a, _ -> s(a, 0).startsWith(s(a, 1), true) }
        put("endsWith") { _, a, _ -> s(a, 0).endsWith(s(a, 1), true) }
        put("pad") { _, a, _ -> s(a, 0).padStart(n(a, 1, 2.0).toInt(), if (a.size > 2) s(a, 2).firstOrNull() ?: '0' else '0') }
        put("repeat") { _, a, _ -> s(a, 0).repeat(n(a, 1).toInt().coerceIn(0, 1000)) }
        put("str") { _, a, _ -> s(a, 0) }
        put("num") { _, a, _ -> Values.num(a.getOrNull(0)) }
        put("int") { _, a, _ -> floor(Values.num(a.getOrNull(0))) }
        put("fmt") { _, a, _ -> fmt(a.getOrNull(0), if (a.size > 1) s(a, 1) else "") }
        put("money") { _, a, nm -> money(n(a, 0), Values.str(nm["sym"] ?: a.getOrNull(1) ?: "")) }
        put("compact") { _, a, _ -> compact(n(a, 0)) }
        put("plural") { _, a, _ -> val c = n(a, 0); "${Values.fmtNum(c)} ${if (c == 1.0) s(a, 1) else if (a.size > 2) s(a, 2) else s(a, 1) + "s"}" }
        put("json") { _, a, _ -> Values.toJson(a.getOrNull(0)).toString() }
        put("parse") { _, a, _ -> runCatching { Values.parseJson(s(a, 0)) }.getOrNull() }
        // logic
        put("if") { _, a, _ -> if (Values.truthy(a.getOrNull(0))) a.getOrNull(1) else a.getOrNull(2) }
        put("or") { _, a, _ -> a.firstOrNull { Values.truthy(it) } ?: a.lastOrNull() }
        put("default", get("or")!!)
        put("isEmpty") { _, a, _ -> !Values.truthy(a.getOrNull(0)) }
        put("typeOf") { _, a, _ -> Values.typeName(a.getOrNull(0)) }
        put("not") { _, a, _ -> !Values.truthy(a.getOrNull(0)) }
        // time
        put("now") { _, _, _ -> clock().toDouble() }
        put("today") { _, a, _ -> (instant(null)!!.toLocalDate().plusDays(n(a, 0).toLong())).toString() }
        put("date") { _, a, _ -> val z = instant(a.getOrNull(0)) ?: return@put s(a, 0)
            val p = if (a.size > 1) s(a, 1) else "MMM d"; runCatching { z.format(DateTimeFormatter.ofPattern(p, Locale.ENGLISH)) }.getOrElse { z.toLocalDate().toString() } }
        put("time") { _, a, _ -> instant(a.getOrNull(0))?.format(DateTimeFormatter.ofPattern(if (a.size > 1) s(a, 1) else "HH:mm", Locale.ENGLISH)) ?: "" }
        put("day") { _, a, _ -> instant(a.getOrNull(0))?.dayOfWeek?.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) ?: "" }
        put("month") { _, a, _ -> instant(a.getOrNull(0))?.month?.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) ?: "" }
        put("hour") { _, a, _ -> instant(a.getOrNull(0))?.hour?.toDouble() ?: 0.0 }
        put("addDays") { _, a, _ -> instant(a.getOrNull(0))?.plusDays(n(a, 1).toLong())?.toLocalDate()?.toString() }
        put("daysBetween") { _, a, _ -> val x = instant(a.getOrNull(0)); val y = instant(a.getOrNull(1)); if (x == null || y == null) 0.0 else ChronoUnit.DAYS.between(x.toLocalDate(), y.toLocalDate()).toDouble() }
        put("ago") { _, a, _ -> val z = instant(a.getOrNull(0)) ?: return@put ""; val m = Duration.between(z.toInstant(), Instant.ofEpochMilli(clock())).toMinutes()
            when { m < 1 -> "just now"; m < 60 -> "${m}m ago"; m < 1440 -> "${m / 60}h ago"; else -> "${m / 1440}d ago" } }
        put("duration") { _, a, _ -> val t = n(a, 0).toLong().coerceAtLeast(0); val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
            if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec) }
        put("greeting") { _, _, _ -> when (instant(null)!!.hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Good night" } }
        // secrets: a placeholder the kernel fills in at request time; the real key never enters app state
        put("key") { _, a, _ -> "\u27e6key:" + s(a, 0).filter { it.isLetterOrDigit() || it in "_.-" } + "\u27e7" }
        // domain helpers
        put("weatherIcon") { _, a, _ -> weatherIcon(n(a, 0).toInt()) }
        put("weatherText") { _, a, _ -> weatherText(n(a, 0).toInt()) }
        put("bmi") { _, a, _ -> val h = n(a, 1) / 100; if (h <= 0) 0.0 else (n(a, 0) / (h * h)).roundTo(1) }
    }

    /** One-line docs injected into prompts only when relevant. */
    val docs = """
        math: round(x,d) floor ceil abs min max sum avg clamp random(a,b) pick(list) shuffle pct(a,b) calc("2+3*4")
        lists: len count(list,fn) first last take skip sort(list,fn,desc=true) filter(list,fn|"field",val) find map(list,fn) pluck unique groupBy(list,"field",sum="amount")->[{key,count,sum}] top(list,n,by) range(a,b) join append without(list,i) contains indexOf
        text: upper lower title trim split replace slice pad fmt(x,"0.0"|"%"|"money"|"short") money(x,"₹") plural(n,"item") str num
        time: now() today(offsetDays) date(t,"MMM d") time(t) day(t) month(t) ago(t) addDays daysBetween duration(seconds) greeting()
        other: if(c,a,b) or(a,b) isEmpty json parse weatherIcon(code) weatherText(code) bmi(kg,cm)  lambdas: x => x.amount > 0
    """.trimIndent()
}
