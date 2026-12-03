package app.senfo.agent

import app.senfo.catalog.Catalog
import app.senfo.catalog.Contract
import app.senfo.harness.HarnessPack
import app.senfo.router.Blueprint
import app.senfo.router.Blueprints
import app.senfo.sul.Expr
import app.senfo.sul.Program

enum class Intent { INSTANT, NEW, EDIT, COMBINE, GAME, LESSON, QUESTION }

/** A saved app the router can point at (from the app graph in memory). */
data class AppRef(val id: String, val title: String, val signature: String, val ports: List<String> = emptyList())

data class Route(
    val intent: Intent,
    val tier: String,
    /** Blueprint to open instantly (INSTANT) or to start from (seeded NEW). */
    val blueprint: Blueprint? = null,
    val contracts: List<Contract> = emptyList(),
    /** Saved apps this request refers to (COMBINE). */
    val targets: List<AppRef> = emptyList(),
    val why: String = "",
)

/**
 * Zero-token router. Rules come from the harness pack so the learning loop can tune them
 * without touching code. It decides what kind of ask this is, which model tier to use,
 * which 6 to 12 component contracts to send, and whether a blueprint answers it for free.
 */
class Router(private val pack: () -> HarnessPack = { HarnessPack.default }) {

    fun route(text: String, open: Program? = null, saved: List<AppRef> = emptyList(), hints: Map<String, String> = emptyMap()): Route {
        val p = pack()
        val t = " " + norm(text) + " "
        fun has(kind: String) = p.router[kind].orEmpty().any { k -> containsWord(t, k) }
        val words = t.trim().split(' ').filter { it.isNotEmpty() }
        val wantsNew = has("new")
        val targets = saved.filter { a -> norm(a.title).let { it.length >= 3 && t.contains(" $it ") || t.contains(" $it app ") || t.contains(" my $it") } }

        val intent = when {
            open != null && !open.isEmpty && !startsFresh(t) && (has("edit") || !wantsNew) && !(has("game") && wantsNew) -> Intent.EDIT
            has("combine") && (targets.size >= 2 || (targets.isNotEmpty() && (open != null || saved.size > 1))) -> Intent.COMBINE
            has("game") -> Intent.GAME
            has("lesson") -> Intent.LESSON
            isQuestion(t) && !wantsNew -> Intent.QUESTION
            else -> Intent.NEW
        }

        // Blueprints: a short, plain ask opens a ready app for 0 tokens. A longer ask starts from it.
        var blueprint: Blueprint? = null
        var finalIntent = intent
        if (intent == Intent.NEW || intent == Intent.LESSON) {
            val bp = matchBlueprint(t)
            if (bp != null) {
                val fixed = fixTypos(t).trim().split(' ').filter { it.isNotEmpty() }
                val extra = contentWords(fixed).filterNot { w -> bp.match.any { m -> m.split(' ').contains(w) } }
                blueprint = bp
                if (extra.size <= p.limit("blueprint_extra_words", 1) && words.size <= p.limit("blueprint_max_words", 6)) finalIntent = Intent.INSTANT
            }
        }

        val key = finalIntent.name.lowercase()
        var tier = hints["tier.$key"] ?: p.tier(key)
        if (finalIntent == Intent.NEW && words.size > p.limit("big_app_words", 40)) tier = "power"
        if (finalIntent == Intent.NEW && blueprint != null) tier = p.tier("edit", "fast") // seeded: only a patch is needed
        val contracts = if (finalIntent == Intent.INSTANT) emptyList() else pickContracts(t, finalIntent, open ?: blueprint?.let { Program() })
        return Route(finalIntent, tier, blueprint, contracts, targets, why = listOfNotNull(key, blueprint?.name?.let { "bp:$it" }, targets.takeIf { it.isNotEmpty() }?.joinToString(",") { it.title }).joinToString(" "))
    }

    fun matchBlueprint(t: String): Blueprint? = exactBlueprint(t) ?: exactBlueprint(fixTypos(t))

    private fun exactBlueprint(t: String): Blueprint? = Blueprints.all
        .map { bp -> bp to bp.match.filter { m -> containsWord(t, m) }.maxOfOrNull { it.length } }
        .filter { it.second != null }.maxByOrNull { it.second!! }?.first

    /** "calcultor" → "calculator": a misspelled ready-made app should still open for free. Only long words, small distance. */
    private val vocab by lazy { Blueprints.all.flatMap { bp -> bp.match.flatMap { it.split(' ') } }.filter { it.length >= 5 }.toSet() }
    private fun fixTypos(t: String): String = " " + t.trim().split(' ').joinToString(" ") { w ->
        if (w.length < 5 || w in vocab) w else vocab.firstOrNull { v -> kotlin.math.abs(v.length - w.length) <= 2 && distance(v, w) <= (if (w.length >= 8) 2 else 1) } ?: w
    } + " "

    /** Core layout contracts plus the best-matching ones by tag, capped by the pack limits. */
    fun pickContracts(t: String, intent: Intent, current: Program?): List<Contract> {
        val p = pack()
        val min = p.limit("contracts_min", 6)
        val max = p.limit("contracts_max", 12)
        val words = t.split(' ').filter { it.length > 1 }.toSet()
        val boost = when (intent) {
            Intent.GAME -> setOf("Game", "Hero", "Button", "Stat")
            Intent.LESSON -> setOf("Quiz", "Flashcards", "Story", "Progress")
            Intent.QUESTION -> setOf("Hero", "Card", "Text", "Chart", "Table")
            Intent.COMBINE -> setOf("Chart", "Table", "Stat", "Grid")
            else -> emptySet()
        }
        val used = current?.let { usedComponents(it) } ?: emptySet()
        val scored = Catalog.all.map { c ->
            var s = 0.0
            if (c.core) s += 100
            if (c.name in boost) s += 50
            if (c.name in used) s += 40
            for (tag in c.tags) if (tag in words || words.any { w -> w.length > 3 && (tag.startsWith(w) || w.startsWith(tag)) }) s += 10
            if (c.name.lowercase() in words) s += 20
            c to s
        }.sortedByDescending { it.second }
        val picked = scored.filter { it.second > 0 }.take(max).map { it.first }.toMutableList()
        // Fill to the minimum with generally useful parts.
        for (n in listOf("Card", "Stat", "List", "Grid", "Input", "Chips", "Icon", "Badge")) {
            if (picked.size >= min) break
            Catalog.resolve(n)?.takeIf { it !in picked }?.let { picked += it }
        }
        return picked.take(max)
    }

    companion object {
        private val filler = setOf("make", "me", "a", "an", "the", "app", "create", "build", "show", "open", "please", "for", "my", "i", "want", "need", "give", "simple", "quick", "new", "bro", "can", "you", "some", "to", "of", "and", "with", "on", "in", "it", "this", "that", "", "let's", "lets", "track", "tracker", "log", "manage", "keep", "small", "little", "cool", "nice")
        fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}?' ]+"), " ").replace("?", " ? ").replace(Regex("\\s+"), " ").trim()
            .split(' ').joinToString(" ") { chat[it] ?: it }

        /** How people actually type. Mapped before routing so "wat is the diffrence btwn rice n quinoa" is a question. */
        private val chat = mapOf("wat" to "what", "wht" to "what", "whats" to "what", "wats" to "what", "hw" to "how", "u" to "you", "ur" to "your",
            "pls" to "please", "plz" to "please", "smth" to "something", "sth" to "something", "diff" to "difference", "diffrence" to "difference",
            "differnce" to "difference", "btwn" to "between", "b/w" to "between", "n" to "and", "tmrw" to "tomorrow", "tmr" to "tomorrow", "2moro" to "tomorrow",
            "wether" to "weather", "weathr" to "weather", "todo's" to "todo", "todos" to "todo", "rn" to "now", "abt" to "about", "shud" to "should")

        fun distance(a: String, b: String): Int {
            val d = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                var prev = d[0]; d[0] = i
                for (j in 1..b.length) { val tmp = d[j]; d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1); prev = tmp }
            }
            return d[b.length]
        }
        fun containsWord(t: String, k: String): Boolean = if (k == "?") t.contains(" ? ") else norm(k).let { n -> t.contains(" $n ") || t.contains(" ${n}s ") || t.contains(" ${n}es ") }
        fun contentWords(w: List<String>) = w.filter { it !in filler && it != "?" }
        private val qStarts = listOf("what", "why", "how", "who", "when", "where", "which", "is", "are", "does", "do", "can", "should", "explain", "difference")
        fun isQuestion(t: String): Boolean {
            val first = t.trim().substringBefore(' ')
            val looksLikeMaker = Regex(" (make|build|create|app|tracker|game|map|chart|graph|timer|list|calculator|now|live|today) ").containsMatchIn(t)
            return (t.contains(" ? ") || first in qStarts) && !looksLikeMaker
        }
        private fun startsFresh(t: String) = Regex("^ (new|another|start over|make (me )?(a|an) new|create (a|an) new) ").containsMatchIn(t)

        fun usedComponents(p: Program): Set<String> {
            val out = HashSet<String>()
            fun walk(e: Expr) { app.senfo.lint.Linter.walkExpr(e) { x -> if (x is Expr.Call && x.callee.firstOrNull()?.isUpperCase() == true) out += x.callee } }
            p.nodes.values.forEach { walk(it) }
            return out
        }
    }
}
