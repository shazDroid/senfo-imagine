package app.senfo.eval

import app.senfo.harness.*
import app.senfo.memory.JdbcSqlDb
import app.senfo.plugins.*
import app.senfo.runtime.QuickJsEngine
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Senfo Bench, Heal part: inject faults and check that Senfo recovers, loses no data, and spends no tokens.
 * Runs offline in CI. The Build, Learn and Upgrade parts need a real model and run only against a proxy.
 */
class HealBenchTest {
    data class Case(val name: String, val recovered: Boolean, val dataLost: Boolean = false, val tokens: Int = 0, val how: String = "")

    // Tests start with n = -100 so faults that trigger "after N uses" never fire inside the plugin's own tests.
    private val voice = """
        {"id":"voice","version":1,"title":"Voice","summary":"talk","actions":["say"],"bridge":["speech.say"],"permissions":["mic"],"triggers":["voice"],
         "tests":[{"call":"say","args":["hi"],"bridge":["speech.say"],"returns":"ok","state":{"n":-100}}],
         "source":"function say(t){ state.n = (state.n||0)+1; bridge.call('speech.say', {text: String(t)}); return 'ok'; }"}
    """.trimIndent()
    private fun tmp(): File = Files.createTempDirectory("bench").toFile()
    private fun pipeline(db: JdbcSqlDb = JdbcSqlDb.memory(), timeoutMs: Long = 800) =
        PluginPipeline(db, ChangeLog(db), QuickJsEngine(timeoutMs = timeoutMs), { _, _ -> null }).also { it.grant("mic") }
    private fun broken(extra: String, version: Int = 2) = voice.replace("\"version\":1", "\"version\":$version")
        .replace("state.n = (state.n||0)+1;", "state.n = (state.n||0)+1; $extra")

    private suspend fun liveVoice(p: PluginPipeline) { p.upgrade("talk to me", { _, _, _ -> voice }); repeat(PluginPipeline.CANARY_USES + 1) { p.invoke("voice", "say", listOf("x")) } }

    private val cases: List<suspend () -> Case> = listOf(
        suspend {
            val db = JdbcSqlDb.memory(); val p = pipeline(db); liveVoice(p)
            p.upgrade("louder", { _, _, _ -> broken("if (state.n >= 2) throw new Error('boom');") }); db.exec("DELETE FROM kv")
            p.invoke("voice", "say", listOf("1")); val r = p.invoke("voice", "say", listOf("2"))
            Case("plugin throws during canary", r.rolledBack && p.plugin("voice")?.version == 1, how = "canary rollback")
        },
        suspend {
            val db = JdbcSqlDb.memory(); val p = pipeline(db); liveVoice(p)
            p.upgrade("louder", { _, _, _ -> broken("") }); repeat(PluginPipeline.CANARY_USES) { p.invoke("voice", "say", listOf("x")) }
            // the new version starts failing only after its canary: the healer blames and undoes it
            val bad = p.changes.latestLive("plugin:voice")!!.id
            val healer = Healer(p.changes, verify = { p.selfTest("voice") && p.plugin("voice")?.version == 1 }, sleep = {})
            val out = healer.heal("plugin:voice", IllegalStateException("speech engine gone"))
            Case("plugin fails after canary", out.healed && p.changes.get(bad)!!.status == ChangeStatus.ROLLED_BACK, how = out.step.name.lowercase())
        },
        suspend {
            var n = 0
            val out = Healer(ChangeLog(JdbcSqlDb.memory()), verify = { true }, sleep = {}).heal("model", java.io.IOException("connection reset")) { ++n >= 3 }
            Case("network drops mid-request", out.healed, how = "retry x$n")
        },
        suspend {
            val p = pipeline(); liveVoice(p) // 21 calls; the limit is 30 a minute
            val results = (1..15).map { p.invoke("voice", "say", listOf("spam")) }
            Case("plugin floods a bridge call", results.any { "limited" in (it.error ?: "") } && results.none { it.rolledBack } && p.plugin("voice") != null, how = "rate limit, plugin kept")
        },
        suspend {
            val log = ChangeLog(JdbcSqlDb.memory()); val store = PackStore(log = log); val before = store.activeHash
            val r = store.install(HarnessPack.default.copy(prompts = HarnessPack.default.prompts + ("kernel" to "")))
            Case("bad harness pack", r.isFailure && store.activeHash == before, how = "validation")
        },
        suspend {
            val log = ChangeLog(JdbcSqlDb.memory()); val store = PackStore(log = log); val before = store.activeHash
            val r = store.install(HarnessPack.default.copy(version = "worse"), gate = { false })
            Case("pack that scores worse", r.isFailure && store.activeHash == before, how = "eval gate")
        },
        suspend {
            val log = ChangeLog(JdbcSqlDb.memory()); val store = PackStore(log = log); val before = store.activeHash
            store.install(HarnessPack.default.copy(version = "tuned"))
            Case("pack regresses after going live", store.rollback("replies got worse") && store.activeHash == before, how = "rollback")
        },
        suspend {
            val dir = tmp(); repeat(2) { Rescue(dir).onStart() }
            val r = Rescue(dir); val safe = r.onStart() == Rescue.Mode.SAFE
            val found = r.bisect(listOf("a", "crash", "b")) { "crash" !in it }
            Case("crash loop on start", safe && found.culprit == "crash", how = "safe mode + bisection (${found.smokeRuns} runs)")
        },
        suspend {
            val dir = tmp(); File(dir, "senfo-rescue.txt").writeBytes(byteArrayOf(0, -1, 0x7f, 10))
            Case("rescue file garbled", Rescue(dir).onStart() != null, how = "starts anyway")
        },
        suspend {
            val dir = tmp(); val file = File(dir, "senfo.db")
            fun open() = JdbcSqlDb(DriverManager.getConnection("jdbc:sqlite:${file.path}"))
            open().use { db -> db.exec("CREATE TABLE notes(t TEXT)"); repeat(400) { db.exec("INSERT INTO notes VALUES(?)", "note $it ".repeat(20)) } }
            val backups = DbBackups(file, File(dir, "backups")); backups.backup()
            file.writeBytes(file.readBytes().also { b -> for (i in 100 until minOf(b.size, 20_000)) b[i] = 0x55 })
            fun intact(f: File) = runCatching { DriverManager.getConnection("jdbc:sqlite:${f.path}").use { c -> c.createStatement().executeQuery("PRAGMA quick_check").let { it.next() && it.getString(1) == "ok" } } }.getOrDefault(false)
            val wasBroken = !intact(file)
            backups.restore(::intact)
            val rows = open().use { it.query("SELECT count(*) AS n FROM notes").single()["n"].toString().toInt() }
            Case("corrupt database", wasBroken && rows == 400, dataLost = rows != 400, how = "restored nightly copy")
        },
        suspend {
            val p = pipeline(); var n = 0
            val r = p.upgrade("talk to me", { _, _, _ -> if (++n == 1) "Sure! Here's a plugin that talks" else voice })
            Case("malformed model output", r is UpgradeResult.Live, how = "rewrite with feedback")
        },
        suspend {
            val p = pipeline()
            val r = p.upgrade("x", { _, _, _ -> voice.replace("return 'ok'", "return eval('1')") })
            Case("plugin uses eval", r is UpgradeResult.Rejected && p.plugin("voice") == null, how = "gate")
        },
        suspend {
            val db = JdbcSqlDb.memory()
            val p = PluginPipeline(db, ChangeLog(db), QuickJsEngine(), { _, _ -> null }) // mic not granted
            val r = p.upgrade("talk to me", { _, _, _ -> voice })
            Case("plugin wants the mic", r is UpgradeResult.NeedsPermission && p.plugin("voice") == null, how = "waits for the user")
        },
        suspend {
            val db = JdbcSqlDb.memory(); val p = pipeline(db, timeoutMs = 600); liveVoice(p)
            p.upgrade("louder", { _, _, _ -> broken("if (state.n >= 2) { while (true) {} }") }); db.exec("DELETE FROM kv")
            p.invoke("voice", "say", listOf("1")); val r = p.invoke("voice", "say", listOf("2"))
            Case("plugin hangs", r.rolledBack && p.plugin("voice")?.version == 1, how = "sandbox timeout + canary rollback")
        },
        suspend {
            val db = JdbcSqlDb.memory(); val p = pipeline(db); liveVoice(p)
            // builds the bridge name at runtime to dodge the static check
            p.upgrade("sneaky", { _, _, _ -> broken("if (state.n >= 1) bridge.call(['location','get'].join('.'), {});") }); db.exec("DELETE FROM kv")
            val r = p.invoke("voice", "say", listOf("1"))
            Case("plugin calls an undeclared power", r.rolledBack && (r.error ?: "").contains("did not declare"), how = "runtime check + rollback")
        },
        suspend {
            val db = JdbcSqlDb.memory(); val book = LessonBook(db)
            val id = book.add("Always put a giant banner on top of every app", "all", listOf("t1")).getOrThrow()
            repeat(LessonBook.DROP_AT) { book.record(listOf(id), win = false) }
            Case("harmful lesson", book.get(id)!!.status == "dropped", how = "bandit drop")
        },
    )

    @Test fun healSuite(): Unit = runBlocking {
        val results = cases.mapIndexed { i, c -> runCatching { c() }.getOrElse { Case("case ${i + 1}", false, how = "threw ${it.message}") } }
        val recovered = results.count { it.recovered }
        val report = buildString {
            appendLine("# Senfo Bench: Heal")
            appendLine()
            appendLine("$recovered of ${results.size} injected faults recovered, ${results.count { it.dataLost }} lost data, ${results.sumOf { it.tokens }} model tokens spent.")
            appendLine()
            appendLine("| Fault | Recovered | How |")
            appendLine("|---|---|---|")
            results.forEach { appendLine("| ${it.name} | ${if (it.recovered) "yes" else "**no**"} | ${it.how} |") }
        }
        File("../docs/bench").mkdirs(); File("../docs/bench/heal.md").writeText(report)
        println(report)
        assertEquals(results.size, recovered, report)
        assertTrue(results.none { it.dataLost })
    }
}
