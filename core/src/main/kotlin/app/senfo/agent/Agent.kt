package app.senfo.agent

import app.senfo.harness.HarnessPack
import app.senfo.lint.LintReport
import app.senfo.lint.Linter
import app.senfo.sul.Program
import app.senfo.sul.SulParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import java.util.UUID

/** Everything one request cost and how it went. Lessons cite these ids. */
data class Trace(
    val id: String,
    val at: Long,
    val request: String,
    val intent: Intent,
    val tiers: List<String>,
    val blueprint: String?,
    val promptParts: Map<String, Int>,
    val usage: Usage,
    val calls: Int,
    val repairs: Int,
    val fixes: Int,
    val errors: List<String>,
    val ms: Long,
    val outcome: String,
    val lessonIds: List<String>,
    val packHash: String,
    val costCents: Double = 0.0,
    /** Every raw model reply in this request (capped), so a bad result can be replayed and debugged later. */
    val outputs: List<String> = emptyList(),
) {
    val tokens get() = usage.total
}

fun interface TraceSink { fun record(t: Trace) }

sealed interface AgentEvent {
    data class Routed(val route: Route) : AgentEvent
    /** A live snapshot while lines stream in; render it as is. */
    data class Partial(val program: Program, val lines: Int) : AgentEvent
    data class Status(val text: String) : AgentEvent
    data class Done(val program: Program, val trace: Trace, val warnings: List<String> = emptyList()) : AgentEvent
    data class Failed(val code: String, val message: String, val trace: Trace?, val partial: Program? = null) : AgentEvent
}

/**
 * The agent loop: route (0 tokens) → assemble prompt → stream SUL into the parser
 * (screen builds line by line) → lint and auto-fix → send only the errors back,
 * at most twice, escalating the model tier → record a trace.
 */
class Agent(
    private val model: ModelClient,
    private val pack: () -> HarnessPack = { HarnessPack.default },
    private val traces: TraceSink = TraceSink { },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val router = Router(pack)
    private val prompts = PromptBuilder(pack)

    fun run(text: String, open: Program? = null, saved: List<AppRef> = emptyList(), memory: MemoryContext = NoMemory, hints: Map<String, String> = emptyMap()): Flow<AgentEvent> = channelFlow {
        val started = clock()
        val p = pack()
        val route = router.route(text, open, saved, hints)
        send(AgentEvent.Routed(route))
        val traceId = UUID.randomUUID().toString().take(12)
        val outputs = ArrayList<String>()

        fun trace(outcome: String, usage: Usage, calls: Int, repairs: Int, tiers: List<String>, lint: LintReport?, parts: Map<String, Int>, lessonIds: List<String>, cost: Double, errors: List<String>) =
            Trace(traceId, started, text.take(500), route.intent, tiers, route.blueprint?.name, parts, usage, calls, repairs, lint?.fixes?.size ?: 0, errors, clock() - started, outcome, lessonIds, p.hash, cost, outputs.toList())
                .also { traces.record(it) }

        // 1. Instant blueprint: no model call at all.
        if (route.intent == Intent.INSTANT && route.blueprint != null) {
            val prog = SulParser.parse(route.blueprint.source).program
            val lint = Linter.lint(prog)
            send(AgentEvent.Done(prog, trace("ok", Usage(), 0, 0, emptyList(), lint, emptyMap(), emptyList(), 0.0, lint.errors)))
            return@channelFlow
        }

        // 2. Working program: edits and seeded asks patch a copy; new asks start empty.
        val program = when {
            route.intent == Intent.EDIT && open != null -> open.copyDeep()
            route.blueprint != null -> SulParser.parse(route.blueprint.source).program
            else -> Program()
        }
        val parts = prompts.build(text, route, open, memory)
        var req = parts.request
        var usage = Usage()
        var cost = 0.0
        var calls = 0
        var repairs = 0
        // Why each repair happened, kept on the trace so the cost of a repair can be traced to its cause.
        val repairWhy = ArrayList<String>()
        val tiers = ArrayList<String>()
        var lint: LintReport? = null
        val maxRepairs = p.limit("max_repairs", 2)
        val escalateAfter = p.limit("escalate_after_repairs", 1)
        var applied = 0

        while (true) {
            calls++
            tiers += req.tier
            val parser = SulParser(program)
            // Every applied line becomes a snapshot; the UI state is conflated, so slow screens just skip frames.
            parser.onApplied { trySend(AgentEvent.Partial(program.copyDeep(), parser.linesApplied)) }
            val out = StringBuilder()
            var stop = "end_turn"
            outputs += ""
            try {
                model.stream(req).collect { ev ->
                    when (ev) {
                        is ModelEvent.Delta -> { out.append(ev.text); parser.feed(ev.text); if (out.length <= 12_000) outputs[outputs.lastIndex] = out.toString() }
                        is ModelEvent.Fallback -> send(AgentEvent.Status("Switching model…"))
                        is ModelEvent.Done -> { usage += ev.usage; cost += ev.costCents; stop = ev.stop }
                    }
                }
            } catch (e0: Throwable) {
                if (e0 is kotlinx.coroutines.CancellationException) throw e0
                val e = e0 as? ModelError ?: ModelError("error", e0.message ?: e0.javaClass.simpleName)
                parser.finish()
                val partial = program.takeIf { !it.isEmpty && it.rootId() != null }
                send(AgentEvent.Failed(e.code, friendly(e), trace("error:${e.code}", usage, calls, repairs, tiers, lint, parts.parts, parts.lessonIds, cost, listOf(e.message ?: "")), partial))
                return@channelFlow
            }
            parser.finish()
            applied += parser.linesApplied
            if (stop == "refusal") {
                send(AgentEvent.Failed("refusal", "I can't make that one. Try asking a different way.", trace("refusal", usage, calls, repairs, tiers, lint, parts.parts, parts.lessonIds, cost, emptyList()), null))
                return@channelFlow
            }
            lint = Linter.lint(program, final = true)
            val problems = buildList {
                parser.issues.forEach { add("line ${it.line} `${it.text.take(80)}`: ${it.message}") }
                addAll(lint.errors)
                if (stop == "max_tokens") add("output was cut off; send the remaining lines only, keep it shorter")
                if (parser.linesApplied == 0) add("no SUL lines were found; reply with SUL lines only")
                if (program.rootId() == null && program.game == null) add("there is no root; add `root = Column(...)`")
            }
            send(AgentEvent.Partial(program.copyDeep(), parser.linesApplied))
            if (problems.isEmpty()) {
                send(AgentEvent.Done(program, trace(if (repairs == 0) "ok" else "ok_after_repair", usage, calls, repairs, tiers, lint, parts.parts, parts.lessonIds, cost, repairWhy), lint.warnings))
                return@channelFlow
            }
            if (repairs >= maxRepairs) {
                val usable = applied > 0 && program.rootId() != null && lint.errors.none { it.startsWith("undefined") }
                if (usable) send(AgentEvent.Done(program, trace("ok_with_issues", usage, calls, repairs, tiers, lint, parts.parts, parts.lessonIds, cost, problems), problems))
                else send(AgentEvent.Failed("invalid", "I couldn't get this app right. Try rephrasing or asking for less at once.", trace("failed", usage, calls, repairs, tiers, lint, parts.parts, parts.lessonIds, cost, problems), program.takeIf { it.rootId() != null }))
                return@channelFlow
            }
            repairs++
            repairWhy += problems.map { it.take(200) }
            send(AgentEvent.Status("Fixing a few things…"))
            val nextTier = if (repairs > escalateAfter) up(req.tier) else req.tier
            req = prompts.repair(req, out.toString(), problems.joinToString("\n"), nextTier)
        }
    }

    private fun up(tier: String) = when (tier) { "fast" -> "standard"; "standard" -> "power"; else -> "power" }

    private fun friendly(e: ModelError) = when (e.code) {
        "offline" -> "You're offline. Saved apps still work; new ones need a connection."
        "budget_exceeded" -> "Today's AI budget is used up. It resets tomorrow, or raise it in Settings."
        "rate_limited" -> "The AI is busy right now. Try again in a moment."
        "unauthorized" -> "This app isn't allowed to use the Senfo server. Check the server token in Settings."
        "not_configured" -> "The Senfo server has no model key yet. Add one on the server."
        "cut_off" -> "The connection dropped. Try again."
        else -> e.message ?: "Something went wrong."
    }
}
