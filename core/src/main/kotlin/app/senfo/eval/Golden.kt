package app.senfo.eval

import app.senfo.agent.*
import app.senfo.catalog.Catalog
import app.senfo.lint.Linter
import app.senfo.router.Blueprints
import app.senfo.runtime.*
import app.senfo.sul.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList

/** One executable check on a generated app. */
sealed interface Check {
    val label: String
    data class Component(val name: String) : Check { override val label = "uses $name" }
    data class AnyComponent(val names: List<String>) : Check { override val label = "uses one of ${names.joinToString("/")}" }
    data class Needs(val prefix: String) : Check { override val label = "declares need $prefix" }
    data class NoNeeds(val prefix: String) : Check { override val label = "no need $prefix" }
    data object Tappable : Check { override val label = "first button changes state" }
    data object Game : Check { override val label = "has a game block" }
    data class Port(val dir: String) : Check { override val label = "has a port $dir" }
    data class Keeps(val id: String) : Check { override val label = "keeps `$id` after edit" }
}

data class GoldenTask(val id: String, val ask: String, val intent: Intent, val checks: List<Check> = emptyList(), val open: String? = null, val saved: List<AppRef> = emptyList())

data class GoldenResult(val task: GoldenTask, val pass: Boolean, val failures: List<String>, val tokens: Int, val ms: Long, val repairs: Int, val intent: Intent?, val repairWhy: List<String> = emptyList(), val source: String = "")

data class GoldenReport(val results: List<GoldenResult>) {
    val passRate get() = if (results.isEmpty()) 0.0 else results.count { it.pass }.toDouble() / results.size
    val medianTokens get() = results.map { it.tokens }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
    val repairRate get() = if (results.isEmpty()) 0.0 else results.count { it.repairs > 0 }.toDouble() / results.size
    fun summary() = "golden: ${results.count { it.pass }}/${results.size} pass (${"%.0f".format(passRate * 100)}%), median tokens $medianTokens, repair rate ${"%.0f".format(repairRate * 100)}%"
}

/**
 * The golden suite: the gate every harness pack must pass before it becomes active.
 * Each task checks that the spec parses, lints clean, starts headless without errors,
 * and passes its executable checks (components, capabilities, a scripted tap).
 */
object Golden {
    private val B = Check.Tappable
    val tasks: List<GoldenTask> = buildList {
        // 15 instant blueprints: 0 tokens, must open and work.
        Blueprints.names.forEach { add(GoldenTask("bp-$it", it.replace('-', ' '), Intent.INSTANT)) }
        // New apps across the kinds users ask for.
        add(GoldenTask("new-reading", "a reading tracker with pages per day and a weekly chart", Intent.NEW, listOf(Check.Component("Chart"), B)))
        add(GoldenTask("new-budget", "a monthly budget planner with income, rent and savings goal", Intent.NEW, listOf(Check.AnyComponent(listOf("Stat", "Hero", "Progress", "Ring")), B)))
        add(GoldenTask("new-split", "split a restaurant bill between friends with tip", Intent.NEW, listOf(Check.AnyComponent(listOf("Input", "Stepper", "Slider")))))
        add(GoldenTask("new-workout", "a workout log with sets, reps and a chart of volume", Intent.NEW, listOf(Check.Component("Chart"), B)))
        add(GoldenTask("new-mood", "mood journal with emoji and notes, show last 7 days", Intent.NEW, listOf(Check.AnyComponent(listOf("Chips", "Rating", "List")), B)))
        add(GoldenTask("new-pomodoro", "pomodoro with 25 and 5 minute modes and a session count", Intent.NEW, listOf(Check.Component("Timer"))))
        add(GoldenTask("new-grocery", "grocery list grouped by aisle with checkboxes", Intent.NEW, listOf(Check.Component("List"), B)))
        add(GoldenTask("new-loan", "loan EMI calculator with principal, rate and years", Intent.NEW, listOf(Check.AnyComponent(listOf("Input", "Slider", "Stepper")))))
        add(GoldenTask("new-sleep", "sleep tracker with bedtime, wake time and average", Intent.NEW, listOf(Check.AnyComponent(listOf("Chart", "Stat", "Hero")), B)))
        add(GoldenTask("new-crypto", "live bitcoin price from coingecko refreshed every minute", Intent.NEW, listOf(Check.Needs("http:"))))
        add(GoldenTask("new-steps", "show my step count today with a goal ring", Intent.NEW, listOf(Check.Needs("sensor:"), Check.AnyComponent(listOf("Ring", "Progress", "Gauge")))))
        add(GoldenTask("new-compass", "a compass using the phone sensors", Intent.NEW, listOf(Check.Needs("sensor:"))))
        add(GoldenTask("new-receipt", "snap receipts with the camera and list them with amounts", Intent.NEW, listOf(Check.Component("Camera"), Check.Needs("camera"))))
        add(GoldenTask("new-nearby", "where am I right now on a map", Intent.NEW, listOf(Check.Component("Map"), Check.Needs("location"))))
        add(GoldenTask("new-movies", "search movies with the TMDB API", Intent.NEW, listOf(Check.Needs("key:"), Check.Needs("http:"))))
        add(GoldenTask("new-plants", "plant watering reminders with notifications", Intent.NEW, listOf(Check.Component("List"), B)))
        add(GoldenTask("new-scores", "a scoreboard for 2 teams with plus and minus buttons", Intent.NEW, listOf(B, Check.NoNeeds("http:"))))
        add(GoldenTask("new-invoice", "make an invoice with line items and total with tax", Intent.NEW, listOf(Check.AnyComponent(listOf("Table", "List")))))
        // Games
        add(GoldenTask("game-catch", "make a game where a cat catches falling fish", Intent.GAME, listOf(Check.Game, Check.Component("Game"))))
        add(GoldenTask("game-tilt", "tilt the phone to roll a ball through gaps game", Intent.GAME, listOf(Check.Game)))
        add(GoldenTask("game-tap", "a tap the balloon game with a 30 second timer", Intent.GAME, listOf(Check.Game)))
        add(GoldenTask("game-memory", "play a memory matching game with emoji cards", Intent.GAME, listOf(Check.AnyComponent(listOf("Game", "Grid", "Row")), B)))
        // Teaching
        add(GoldenTask("learn-solar", "teach my kid the planets of the solar system", Intent.LESSON, listOf(Check.AnyComponent(listOf("Quiz", "Flashcards", "Story")))))
        add(GoldenTask("learn-times", "practice the 7 times table quiz", Intent.LESSON, listOf(Check.Component("Quiz"))))
        add(GoldenTask("learn-story", "a bedtime story about a brave little turtle", Intent.LESSON, listOf(Check.Component("Story"))))
        add(GoldenTask("learn-words", "flashcards to learn 10 Spanish words", Intent.LESSON, listOf(Check.Component("Flashcards"))))
        add(GoldenTask("learn-riddle", "give me 5 riddles with reveal answer buttons", Intent.LESSON, listOf(Check.AnyComponent(listOf("Quiz", "Flashcards", "List", "Card")))))
        // Questions
        add(GoldenTask("q-sky", "why is the sky blue?", Intent.QUESTION, listOf(Check.Component("Hero"))))
        add(GoldenTask("q-compare", "what is the difference between a virus and bacteria?", Intent.QUESTION, listOf(Check.AnyComponent(listOf("Table", "Card", "Text")))))
        // Edits on a blueprint
        add(GoldenTask("edit-todo-due", "add a due date to each task", Intent.EDIT, listOf(Check.Keeps("hero"), Check.Component("List")), open = "todo"))
        add(GoldenTask("edit-water-goal", "change the goal to 3 litres and make it blue", Intent.EDIT, listOf(B), open = "water"))
        add(GoldenTask("edit-spends-month", "add a bar chart of spending per day", Intent.EDIT, listOf(Check.Component("Chart"), Check.Keeps("form")), open = "spends"))
        add(GoldenTask("edit-calc-history", "keep a history of results below", Intent.EDIT, listOf(Check.Component("List")), open = "calculator"))
        add(GoldenTask("edit-quiz-harder", "make the questions harder and add a timer", Intent.EDIT, listOf(Check.Component("Quiz")), open = "math-quiz"))
        // Combine
        add(GoldenTask("combine-spends-todo", "combine my month spends with my to-do app into one dashboard", Intent.COMBINE, listOf(Check.Port("in")),
            saved = listOf(AppRef("s", "Month Spends", "Month Spends ports: out spends:Table"), AppRef("t", "To-do", "To-do ports: out tasks:List"))))
    }

    suspend fun run(agent: Agent, tasks: List<GoldenTask> = Golden.tasks, timeoutMs: Long = 90_000, onResult: (GoldenResult) -> Unit = {}): GoldenReport {
        val out = ArrayList<GoldenResult>()
        for (t in tasks) {
            val r = runOne(agent, t, timeoutMs)
            onResult(r); out += r
        }
        return GoldenReport(out)
    }

    suspend fun runOne(agent: Agent, t: GoldenTask, timeoutMs: Long = 90_000): GoldenResult {
        val fails = ArrayList<String>()
        val open = t.open?.let { SulParser.parse(Blueprints.byName(it)!!.source).program }
        val started = System.currentTimeMillis()
        val events = withTimeoutOrNull(timeoutMs) { agent.run(t.ask, open, t.saved).toList() }
        if (events == null) return GoldenResult(t, false, listOf("timed out"), 0, timeoutMs, 0, null)
        val routed = events.filterIsInstance<AgentEvent.Routed>().firstOrNull()?.route
        if (routed?.intent != t.intent) fails += "routed as ${routed?.intent}, expected ${t.intent}"
        val last = events.last()
        val (prog, trace) = when (last) {
            is AgentEvent.Done -> last.program to last.trace
            is AgentEvent.Failed -> { fails += "failed: ${last.code} ${last.message}"; return GoldenResult(t, false, fails, last.trace?.tokens ?: 0, System.currentTimeMillis() - started, last.trace?.repairs ?: 0, routed?.intent) }
            else -> error("unexpected $last")
        }
        fails += check(prog, t.checks, open)
        return GoldenResult(t, fails.isEmpty(), fails, trace.tokens, System.currentTimeMillis() - started, trace.repairs, routed?.intent,
            if (trace.repairs > 0) trace.errors else emptyList(), runCatching { SulPrinter.print(prog) }.getOrElse { e -> "PRINT FAILED: $e\n" + trace.outputs.joinToString("\n---\n") })
    }

    /** Runs the executable checks on a finished program, headless. */
    fun check(p0: Program, checks: List<Check>, before: Program? = null): List<String> {
        val fails = ArrayList<String>()
        val p = p0.copyDeep()
        val lint = Linter.lint(p)
        if (lint.errors.isNotEmpty()) fails += "lint: " + lint.errors.joinToString("; ")
        if (p.rootId() == null && p.game == null) fails += "no root"
        val used = Router.usedComponents(p)
        if (used.any { Catalog.resolve(it) == null }) fails += "unknown components: ${used.filter { Catalog.resolve(it) == null }}"
        val rt = AppRuntime(p, http = null, scope = CoroutineScope(Dispatchers.Unconfined))
        runCatching { rt.start() }.onFailure { fails += "start: ${it.message}" }
        for (c in checks) {
            val ok = when (c) {
                is Check.Component -> c.name in used
                is Check.AnyComponent -> c.names.any { it in used }
                is Check.Needs -> p.needs.any { it.startsWith(c.prefix) }
                is Check.NoNeeds -> p.needs.none { it.startsWith(c.prefix) }
                is Check.Game -> !p.game.isNullOrBlank()
                is Check.Port -> p.ports.values.any { it.direction == c.dir } || p.data.values.any { e -> (e as? Expr.Call)?.callee == "port" }
                is Check.Keeps -> before == null || c.id !in before.nodes || c.id in p.nodes
                is Check.Tappable -> tap(rt, p)
            }
            if (!ok) fails += "check failed: ${c.label}"
        }
        val errs = rt.errors.value
        if (errs.isNotEmpty()) fails += "runtime: " + errs.joinToString("; ").take(200)
        return fails
    }

    /** Fires the first button whose action is not a navigation, and expects state, data or a dataset to change. */
    private fun tap(rt: AppRuntime, p: Program): Boolean {
        val buttons = ArrayList<Expr.Call>()
        p.nodes.values.forEach { n -> app.senfo.lint.Linter.walkExpr(n) { e -> if (e is Expr.Call && e.callee == "Button" && e.named["on"] != null) buttons += e } }
        if (buttons.isEmpty()) return false
        for (b in buttons) {
            // Give inputs a plausible value so "add" style actions have something to add.
            p.state.keys.forEach { k -> if (rt.state[k] == null || rt.state[k] == "") rt.state[k] = if (k.contains("name") || k.contains("text") || k.contains("draft") || k.contains("note")) "test" else 5.0 }
            val before = Values.toJson(rt.state).toString() + rt.datasets.names().joinToString { rt.datasets.rows(it).size.toString() }
            runCatching { rt.fire(b.named["on"]) }
            val after = Values.toJson(rt.state).toString() + rt.datasets.names().joinToString { rt.datasets.rows(it).size.toString() }
            if (before != after) return true
        }
        return false
    }
}
