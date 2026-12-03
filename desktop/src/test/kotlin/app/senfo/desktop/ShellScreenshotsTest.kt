package app.senfo.desktop

import app.senfo.agent.*
import app.senfo.harness.LessonBook
import app.senfo.memory.JdbcSqlDb
import app.senfo.memory.Memory
import app.senfo.runtime.HostBridge
import app.senfo.shell.*
import app.senfo.ui.shell.SenfoShell
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import kotlin.test.Test
import kotlin.test.assertTrue

class ShellScreenshotsTest {
    private val host = object : HostBridge {
        override suspend fun request(capability: String, reason: String) = true
        override suspend fun location() = mapOf<String, Any?>("lat" to 27.7, "lon" to 85.3, "city" to "Kathmandu")
    }

    private fun session(model: ModelClient, scope: CoroutineScope): Session {
        val db = JdbcSqlDb.memory()
        val mem = Memory(db)
        return Session(mem, LessonBook(db), host, MemoryVault(), { model }, httpFactory = { null }, scope = scope)
            .also { it.updateSettings(it.settings.value.copy(proxyUrl = "https://proxy.example")) }
    }

    private suspend fun Session.settle() { repeat(300) { if (gen.value !is Gen.Working) return; delay(10) } }

    @Test fun shell(): Unit = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        val reading = "app \"Reading\" icon=\"📚\" color=#FF8A00\nstate pages = 12\nstate log = [{day: \"Mon\", pages: 20}, {day: \"Tue\", pages: 35}, {day: \"Wed\", pages: 12}, {day: \"Thu\", pages: 41}, {day: \"Fri\", pages: 28}]\n" +
            "root = Column(hero, Grid(Stat(\"Best day\", \"41 pages\", icon=\"🏆\"), Stat(\"Streak\", \"5 days\", icon=\"🔥\"), cols=2), Card(Chart(log, type=\"bar\", x=\"day\", y=\"pages\"), title=\"This week\"), Card(Stepper(\"Pages today\", bind=pages), Button(\"Log reading\", icon=\"📖\", full=true, on=[set(pages, 0)])), gap=14)\n" +
            "hero = Hero(sum(log, \"pages\") + \" pages\", sub=\"You're on a 5 day streak!\", icon=\"📚\")"
        val s = session(FakeModelClient { reading }, scope)
        for (ask in listOf("weather", "month spends", "todo list", "focus timer", "math quiz", "habits", "dice")) { s.ask(ask); s.settle(); s.close() }
        s.ask("a reading tracker with pages per day"); s.settle(); s.close()
        s.memory.remember("user", "currency", "NPR")
        s.memory.remember("user", "likes", "cricket")
        val l = s.lessons.add("For habit trackers, show a weekly grid and a streak counter", "new", listOf("t1")).getOrThrow()
        repeat(10) { s.lessons.record(listOf(l), true) }
        s.lessons.add("For quizzes for kids, use 5 questions and big emoji", "lesson", listOf("t2"))

        val home = Shots.render("shell-home", frames = 60) { SenfoShell(s, clock = { System.currentTimeMillis() + 3_600_000 }, hourOfDay = { 19 }) }
        val homeDark = Shots.render("shell-home-dark", dark = true, frames = 60) { SenfoShell(s.also { it.updateSettings(it.settings.value.copy(dark = true)) }, hourOfDay = { 9 }) }
        s.updateSettings(s.settings.value.copy(dark = false))

        // App open
        s.openApp(s.apps.value.first { it.title == "Reading" }.id)
        Shots.render("shell-app", frames = 60) { SenfoShell(s) }
        s.close()

        // Streaming: half the app is on screen, the model is still talking.
        val streaming = session(ModelClient { _ -> flow { reading.lines().take(4).forEach { emit(ModelEvent.Delta(it + "\n")) }; awaitCancellation() } }, scope)
        streaming.ask("a reading tracker with pages per day")
        delay(300)
        Shots.render("shell-streaming", frames = 40) { SenfoShell(streaming) }
        streaming.cancel()

        // Key request
        val keyed = session(FakeModelClient { "app \"Movies\" icon=\"🎬\" color=#E84393\nneed http:api.themoviedb.org, key:tmdb\nroot = Column(Hero(\"Popular movies\", sub=\"from TMDB\", icon=\"🎬\"))" }, scope)
        keyed.ask("popular movies from tmdb"); keyed.settle()
        Shots.render("shell-key", frames = 40) { SenfoShell(keyed) }

        // First run: no key, no server. Home shows one setup card.
        val fresh = Session(Memory(JdbcSqlDb.memory()), LessonBook(JdbcSqlDb.memory()), host, MemoryVault(), { FakeModelClient { "" } }, httpFactory = { null }, scope = scope)
        Shots.render("shell-first-run", frames = 40) { SenfoShell(fresh, hourOfDay = { 10 }) }

        Shots.render("shell-learned", frames = 30) {
            app.senfo.ui.shell.LearnedScreen(s.lessonsForScreen(), s.factsForScreen(), app.senfo.ui.shell.UsageStats(8, 7, 0, 0), {}, {}, {}, {})
        }
        run {
            // a small history: a pack tune, a lesson promoted, a lesson undone
            val l1 = s.lessons.add("Use a Ring for daily goals instead of a progress bar", "fitness", listOf("t1")).getOrThrow()
            s.lessons.add("Put the add button above the list, not below", "all", listOf("t2")).getOrThrow()
            repeat(10) { s.lessons.record(listOf(l1), win = true) }
            val bad = s.lessons.add("Always ask for the currency first", "money", listOf("t3")).getOrThrow()
            s.timeline().first { it.target == "lesson:$bad" }.let { s.undoChange(it.id) }
            val p = s.changes.propose(app.senfo.harness.ChangeKind.PLUGIN, "plugin:voice", "v1", "you said talk to me", author = app.senfo.harness.Author.MAIN)
            s.changes.markLive(p, app.senfo.harness.GateReport(48, 48))
        }
        Shots.render("shell-timeline", frames = 30) {
            app.senfo.ui.shell.LearnedScreen(s.lessonsForScreen(), s.factsForScreen(), app.senfo.ui.shell.UsageStats(8, 7, 0, 0), {}, {}, {}, {}, timeline = s.timeline(), startTab = 1)
        }
        Shots.render("shell-settings", frames = 30) { app.senfo.ui.shell.SettingsScreen(s.settings.value.copy(proxyUrl = ""), listOf("tmdb"), {}, {}, {}, modelKeys = mapOf("anthropic" to "sk-ant-…x7Qa", "openrouter" to null)) }
        scope.cancel()
        assertTrue(home.length() > 10_000 && homeDark.length() > 10_000)
    }
}
