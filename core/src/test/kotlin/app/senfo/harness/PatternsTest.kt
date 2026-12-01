package app.senfo.harness

import app.senfo.memory.JdbcSqlDb
import app.senfo.plugins.*
import app.senfo.runtime.QuickJsEngine
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PatternsTest {
    /** The same failure healed the same way twice becomes a repair pattern, applied first next time. */
    @Test fun repairPatternIsLearnedAndAppliedFirst(): Unit = runBlocking {
        val db = JdbcSqlDb.memory(); val log = ChangeLog(db); val lib = PatternLibrary(db, log)
        log.seed(ChangeKind.PLUGIN, "plugin:weather", "w0")
        var waits = 0
        fun healer() = Healer(log, verify = { log.blob(log.head("plugin:weather")) == "w0" }, sleep = { waits++ }, library = lib)
        repeat(3) { round ->
            val c = log.propose(ChangeKind.PLUGIN, "plugin:weather", "w${round + 1}", "try ${round + 1}"); log.markLive(c)
            val out = healer().heal("plugin:weather", java.io.IOException("timed out")) { false }
            assertTrue(out.healed)
            if (round < 2) assertEquals(Healer.Step.ROLLBACK, out.step) else assertEquals(Healer.Step.PATTERN, out.step)
        }
        assertEquals(8, waits, "rounds 1 and 2 waited through retries; round 3 skipped them")
        val p = lib.all(PatternLibrary.Kind.REPAIR).single()
        assertTrue(log.timeline().any { it.kind == ChangeKind.PATTERN && it.summary.startsWith("Learned a shortcut") })
        assertEquals(1, p.wins)
    }

    @Test fun losingPatternsSwitchOffAndUndoWorks() {
        val db = JdbcSqlDb.memory(); val log = ChangeLog(db); val lib = PatternLibrary(db, log)
        lib.observe(PatternLibrary.Kind.ROUTE, "workout plan", "blueprint:fitness", "t1")
        val id = lib.observe(PatternLibrary.Kind.ROUTE, "workout plan", "blueprint:fitness", "t2")!!
        assertEquals("blueprint:fitness", lib.match(PatternLibrary.Kind.ROUTE, "make me a workout plan for May")?.body)
        val row = log.timeline().first { it.target == "pattern:$id" }
        log.revert(row.id, "you tapped Undo").getOrThrow()
        assertNull(lib.match(PatternLibrary.Kind.ROUTE, "make me a workout plan"))
        // learned again, then it keeps losing
        val db2 = JdbcSqlDb.memory(); val log2 = ChangeLog(db2); val lib2 = PatternLibrary(db2, log2)
        repeat(2) { lib2.observe(PatternLibrary.Kind.ROUTE, "budget", "blueprint:money", "t$it") }
        val pid = lib2.all().single().id
        repeat(3) { lib2.record(pid, win = false) }
        assertTrue(lib2.all().isEmpty())
    }

    @Test fun reviewerFindingsGoBackToTheWriter(): Unit = runBlocking {
        val db = JdbcSqlDb.memory()
        val pl = PluginPipeline(db, ChangeLog(db), QuickJsEngine(), { _, _ -> null }).also { it.grant("mic") }
        var reviews = 0
        pl.reviewer = PluginReviewer { p, _ -> reviews++; if (p.version == 1) listOf("it speaks every answer even when muted; add a mute action") else emptyList() }
        val voice = app.senfo.plugins.SelfUpgradeTest().voicePlugin
        val fb = mutableListOf<List<String>>()
        val r = pl.upgrade("talk to me", { _, _, f -> fb += f; if (f.isEmpty()) voice else voice.replace("\"version\":1", "\"version\":2") })
        assertIs<UpgradeResult.Live>(r)
        assertEquals(2, reviews)
        assertTrue(fb[1].single().startsWith("reviewer: it speaks"))
    }

    @Test fun helperBudgetCaps() {
        val b = HelperBudget(maxHelpers = 3, maxTokens = 100)
        assertTrue(b.take()); b.spend(120)
        assertTrue(!b.take(), "over the token cap")
    }
}
