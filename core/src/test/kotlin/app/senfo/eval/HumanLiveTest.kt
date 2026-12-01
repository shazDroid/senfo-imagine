package app.senfo.eval

import app.senfo.agent.*
import app.senfo.harness.LessonBook
import app.senfo.memory.JdbcSqlDb
import app.senfo.memory.Memory
import app.senfo.runtime.HostBridge
import app.senfo.runtime.QuickJsEngine
import app.senfo.shell.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.onEach
import java.io.File
import kotlin.test.Test

/**
 * Real people don't type specs. This drives the whole Session (router, agent, lint, repair, memory,
 * undo, plugins) with casual, misspelled, vague, mixed-language requests, follow-ups and changes of mind,
 * against the real model. Off unless ANTHROPIC_API_KEY is set. Writes docs/bench/human-live.md.
 *
 * ANTHROPIC_API_KEY=... gradle :core:test --rerun --tests '*HumanLiveTest*'   (SENFO_HUMAN_ONLY=1,4 picks conversations)
 */
class HumanLiveTest {
    sealed interface Step
    data class Say(val text: String) : Step
    data object Undo : Step
    data object Close : Step
    data object CancelSoon : Step
    data class OpenApp(val title: String) : Step

    private val conversations: List<Pair<String, List<Step>>> = listOf(
        "weather, casual" to listOf(Say("bro show me weather"), Close, Say("wether in kathmandu tmrw?")),
        "chai spends, then restyle, then undo" to listOf(
            Say("make me smth to track how much i spend on chai every day"),
            Say("nah make it pink"),
            Say("actually also show a weekly chart of it"),
            Undo,
            Say("ok put the chart back but as a line")),
        "todo, change of mind" to listOf(
            Say("todo"), Say("add priority to each"), Say("no wait remove the priority thing and add due dates instead")),
        "vague" to listOf(Say("something fun"), Close, Say("idk im bored")),
        "kid lesson" to listOf(Say("my son is 6 teach him about dinosaurs pls"), Say("make it more easy and add pictures emoji")),
        "spanish, terse" to listOf(Say("spanish words 10"), Say("harder")),
        "game, sloppy" to listOf(Say("game where frog jumps on lily pads tap to jump"), Say("make the frog faster lol")),
        "question, typos" to listOf(Say("wat is the diffrence btwn rice n quinoa"), Say("which one is better for weight loss")),
        "mixed language" to listOf(Say("mero monthly kharcha track garne app banaideu"), Say("add rent and food categories")),
        "cancel and redo" to listOf(Say("a big dashboard with my sleep, steps, water and mood"), CancelSoon, Say("just water then")),
        "combine after making two" to listOf(Say("habit tracker for gym and reading"), Close, Say("expense tracker"), Close,
            Say("put my habits and expenses on one screen")),
        "voice upgrade, casual" to listOf(Say("can u talk to me like out loud"), Say("say hello shahbaz")),
        "reminder" to listOf(Say("remind me to drink water every 2 hrs")),
        "calculator typo then edit" to listOf(Say("calcultor"), Say("make the buttons bigger and add a % key")),
    )

    @Test fun live() = runBlocking {
        val key = System.getenv("ANTHROPIC_API_KEY")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val only = System.getenv("SENFO_HUMAN_ONLY")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.toSet()
        var cents = 0.0
        val direct = DirectModelClient(ModelKeys(key, null))
        val counting = ModelClient { req -> direct.stream(req).onEach { if (it is ModelEvent.Done) cents += it.costCents } }
        val host = object : HostBridge { override suspend fun request(capability: String, reason: String) = true }
        val details = StringBuilder()
        val appsDir = File("build/human-live").apply { deleteRecursively(); mkdirs() }
        var shot = 0
        val out = StringBuilder("# Human-style live run (direct Anthropic, Haiku 5.5 + Sonnet 5.5)\n\n")
        var steps = 0; var good = 0
        for ((i, conv) in conversations.withIndex()) {
            if (only != null && (i + 1) !in only) continue
            val (name, script) = conv
            val db = JdbcSqlDb.memory()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val s = Session(Memory(db), LessonBook(db), host, MemoryVault(), { counting }, scriptFactory = { QuickJsEngine() }, httpFactory = { null }, scope = scope)
            s.updateSettings(s.settings.value.copy(proxyUrl = "https://local.test"))
            val notices = ArrayList<String>()
            scope.launch { s.notices.collect { notices += it } }
            out.append("## ${i + 1}. $name\n\n| Step | Result | ms | cents |\n|---|---|---|---|\n")
            for (st in script) {
                val c0 = cents; val t0 = System.currentTimeMillis()
                val label = when (st) { is Say -> "“${st.text}”"; Undo -> "(undo)"; Close -> "(back home)"; CancelSoon -> "(cancel)"; is OpenApp -> "(open ${st.title})" }
                when (st) {
                    is Say -> { s.ask(st.text); repeat(1800) { if (s.gen.value !is Gen.Working) return@repeat; delay(50) } }
                    Undo -> s.undoLast()
                    Close -> { s.close(); continue }
                    CancelSoon -> { s.cancel(); delay(200) }
                    is OpenApp -> s.apps.value.firstOrNull { it.title.contains(st.title, true) }?.let { s.openApp(it.id) }
                }
                val g = s.gen.value; val o = s.open.value
                val result = when {
                    g is Gen.Working -> "STILL WORKING after 90 s"
                    g is Gen.Failed -> "failed (${g.code}): ${g.message}"
                    o != null -> {
                        val probs = Golden.check(o.program, emptyList())
                        "${o.program.meta.title ?: "untitled"} [${Router.usedComponents(o.program).sorted().take(8).joinToString(",")}]" +
                            (if (o.program.game != null) " game" else "") + (if (probs.isEmpty()) "" else " PROBLEMS: ${probs.joinToString("; ").take(160)}")
                    }
                    else -> "nothing on screen" + (notices.lastOrNull()?.let { " · notice: $it" } ?: "")
                }
                if (st is Say) { steps++; if (g !is Gen.Failed && g !is Gen.Working && (o != null || notices.isNotEmpty()) && !result.contains("PROBLEMS")) good++ }
                if (st is Say && o != null) runCatching { File(appsDir, "%02d-%s.sul".format(++shot, name.replace(Regex("\\W+"), "-"))).writeText(app.senfo.sul.SulPrinter.print(o.program)) }
                val tr = if (st is Say) s.recentTraces(1).firstOrNull() else null
                val routed = tr?.let { "${it["intent"]}/${it["outcome"]}" } ?: ""
                details.append("### [$name] $label → $routed\n```\n${o?.program?.let { runCatching { app.senfo.sul.SulPrinter.print(it) }.getOrNull() }?.take(2500) ?: result}\n```\n")
                println("[$name] $label ($routed) -> $result (${"%.2f".format(cents - c0)}c)")
                out.append("| $label | ${result.replace("|", "/").replace("\n", " ")} | ${System.currentTimeMillis() - t0} | ${"%.2f".format(cents - c0)} |\n")
                if (st is Say && s.gen.value is Gen.Failed) s.dismissError()
            }
            if (notices.isNotEmpty()) out.append("\nNotices: ${notices.joinToString(" · ")}\n")
            out.append("\n")
            scope.cancel()
            if (cents > 150) { out.append("Stopped early: spend cap of 150 cents reached.\n"); break }
        }
        val summary = "$good of $steps requests ended with a working result, spent ${"%.2f".format(cents)} cents."
        println(summary)
        File("build/human-live-sources.md").writeText(details.toString())
        File(if (only == null) "../docs/bench/human-live.md" else "build/human-live-partial.md").writeText(out.toString().replaceFirst("\n\n", "\n\n$summary\n\n"))
    }
}
