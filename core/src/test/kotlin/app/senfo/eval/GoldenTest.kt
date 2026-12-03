package app.senfo.eval

import kotlinx.coroutines.flow.onEach
import app.senfo.agent.*
import app.senfo.harness.HarnessPack
import app.senfo.harness.PackStore
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

class GoldenTest {
    @Test fun suiteHasFiftyTasksAcrossKinds() {
        assertEquals(50, Golden.tasks.size)
        assertEquals(Golden.tasks.size, Golden.tasks.map { it.id }.toSet().size)
        assertTrue(Intent.entries.all { k -> Golden.tasks.any { it.intent == k } })
    }

    @Test fun everyTaskRoutesToItsIntent() {
        val router = Router()
        val wrong = Golden.tasks.mapNotNull { t ->
            val open = t.open?.let { app.senfo.sul.SulParser.parse(app.senfo.router.Blueprints.byName(it)!!.source).program }
            val r = router.route(t.ask, open, t.saved)
            if (r.intent != t.intent) "${t.id}: ${r.intent}" else null
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun allBlueprintsPassForZeroTokens() = runBlocking {
        val agent = Agent(ModelClient { error("no model call expected") })
        val report = Golden.run(agent, Golden.tasks.filter { it.intent == Intent.INSTANT })
        assertEquals(1.0, report.passRate, report.results.filter { !it.pass }.joinToString("\n") { "${it.task.id}: ${it.failures}" })
        assertEquals(0, report.medianTokens)
    }

    @Test fun checksCatchBadApps() = runBlocking {
        val task = Golden.tasks.first { it.id == "new-reading" }
        val good = FakeModelClient { """
            app "Reading" icon="📚"
            state pages = 0
            state log = []
            fn add() = [push(log, {day: today(), pages: pages}), set(pages, 0)]
            root = Column(Hero(sum(log, "pages") + " pages"), Stepper("Pages", bind=pages), Button("Log", on=add), Chart(log, type="bar", x="day", y="pages"))
        """.trimIndent() }
        val r = Golden.runOne(Agent(good), task)
        assertTrue(r.pass, r.failures.toString())
        val noChart = FakeModelClient { "app \"Reading\"\nstate n = 0\nroot = Column(Text(\"pages\"), Button(\"Add\", on=inc(n)))" }
        val r2 = Golden.runOne(Agent(noChart), task)
        assertFalse(r2.pass)
        assertTrue(r2.failures.any { "Chart" in it })
        val deadButton = FakeModelClient { "app \"Reading\"\nroot = Column(Chart([], type=\"bar\"), Button(\"Log\", on=toast(\"hi\")))" }
        assertTrue(Golden.runOne(Agent(deadButton), task).failures.any { "button" in it })
    }

    @Test fun packGateUsesGoldenSuite() = runBlocking {
        // A pack is only installed if the zero-token part of the suite still passes with it.
        val store = PackStore()
        val gate: (HarnessPack) -> Boolean = { pack ->
            runBlocking { Golden.run(Agent(ModelClient { error("x") }, pack = { pack }), Golden.tasks.filter { it.intent == Intent.INSTANT }).passRate == 1.0 }
        }
        val broken = HarnessPack.default.copy(version = "broken", limits = HarnessPack.default.limits + ("blueprint_max_words" to 0))
        assertTrue(store.install(broken, gate).isFailure)
        assertTrue(store.install(HarnessPack.default.copy(version = "same-but-new"), gate).isSuccess)
    }

    /** Live run against a real proxy: SENFO_PROXY_URL=https://... gradle :core:test --tests '*GoldenTest.live*' */
    @Test fun live() = runBlocking {
        val url = System.getenv("SENFO_PROXY_URL") ?: return@runBlocking
        val agent = Agent(ProxyModelClient(url, System.getenv("SENFO_DEVICE") ?: "golden-ci-runner", System.getenv("SENFO_APP_TOKEN")))
        val report = Golden.run(agent) { r -> println("${if (r.pass) "PASS" else "FAIL"} ${r.task.id} ${r.tokens}t ${r.ms}ms ${r.failures}") }
        println(report.summary())
        File("build/golden-report.txt").writeText(report.summary() + "\n" + report.results.joinToString("\n") { "${it.task.id}\t${it.pass}\t${it.tokens}\t${it.repairs}\t${it.failures}" })
        val min = System.getenv("SENFO_GOLDEN_MIN")?.toDouble() ?: 0.0
        assertTrue(report.passRate >= min, report.summary())
    }

    /**
     * Live run straight against Anthropic with the user's key, no proxy:
     * ANTHROPIC_API_KEY=... gradle :core:test --tests '*GoldenTest.liveDirect*'
     * SENFO_GOLDEN_ONLY=new-reading,game-catch limits the tasks. Writes docs/bench/golden-live.md (no key in it).
     */
    @Test fun liveDirect() = runBlocking {
        val key = System.getenv("ANTHROPIC_API_KEY")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val only = System.getenv("SENFO_GOLDEN_ONLY")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val tasks = Golden.tasks.filter { only == null || it.id in only }
        var cents = 0.0; var input = 0L; var cacheRead = 0L; var cacheWrite = 0L; var output = 0L
        val client = DirectModelClient(ModelKeys(key, null))
        val counting = ModelClient { req -> client.stream(req).onEach { if (it is ModelEvent.Done) { cents += it.costCents; input += it.usage.input; cacheRead += it.usage.cacheRead; cacheWrite += it.usage.cacheWrite; output += it.usage.output } } }
        val agent = Agent(counting)
        val report = Golden.run(agent, tasks) { r -> println("${if (r.pass) "PASS" else "FAIL"} ${r.task.id} ${r.tokens}t ${r.ms}ms rep=${r.repairs} ${r.failures} why=${r.repairWhy} total=${"%.2f".format(cents)}c") }
        report.results.filter { !it.pass }.forEach { println("---- ${it.task.id}\n${it.source.take(3000)}") }
        val prompt = input + cacheRead + cacheWrite
        val cacheLine = "prompt tokens $prompt (cache read ${"%.0f".format(100.0 * cacheRead / maxOf(1, prompt))}%, cache write ${"%.0f".format(100.0 * cacheWrite / maxOf(1, prompt))}%), output tokens $output"
        println(report.summary() + ", spent ${"%.2f".format(cents)} cents; " + cacheLine)
        val rows = report.results.joinToString("\n") { "| ${it.task.id} | ${if (it.pass) "pass" else "FAIL"} | ${it.tokens} | ${it.repairs} | ${it.ms} | ${it.failures.joinToString("; ").replace("|", "/").take(160)} |" }
        File(if (only == null) "../docs/bench/golden-live.md" else "build/golden-live-partial.md").writeText("# Golden suite, live (direct Anthropic)\n\n${report.summary()}, spent ${"%.2f".format(cents)} cents in total.\n\n$cacheLine. Models: Haiku 5.5 for edits and questions, Sonnet 5.5 for new apps, games, lessons and combines.\n\n" +
            "| Task | Result | Tokens | Repairs | ms | Notes |\n|---|---|---|---|---|---|\n$rows\n")
    }
}
