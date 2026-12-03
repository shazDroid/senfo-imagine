package app.senfo.harness

import app.senfo.memory.JdbcSqlDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ChangeLogTest {
    private var now = 1_000L
    private val clock = { now }

    /** V1 gate: installing then reverting a pack leaves both rows and the same active hash as before. */
    @Test fun installThenRevertPack() {
        val db = JdbcSqlDb.memory()
        val log = ChangeLog(db, clock)
        val store = PackStore(log = log)
        val before = store.activeHash
        now += 10
        assertTrue(store.install(HarnessPack.default.copy(version = "tuned")).isSuccess)
        assertNotEquals(before, store.activeHash)
        now += 10
        assertTrue(store.rollback("worse replies"))
        assertEquals(before, store.activeHash)
        val rows = log.timeline()
        assertEquals(2, rows.size, rows.toString())
        assertEquals(ChangeKind.REVERT, rows[0].kind)
        assertEquals(ChangeStatus.ROLLED_BACK, rows[1].status)
        assertTrue(log.edges(rows[0].id).any { it.second == Rel.REVERTS && it.third == rows[1].id })
        // nothing left to roll back to: the factory version is not undoable
        assertTrue(!store.rollback())
    }

    @Test fun packSurvivesRestart() {
        val db = JdbcSqlDb.memory()
        val tuned = HarnessPack.default.copy(version = "tuned")
        PackStore(log = ChangeLog(db, clock)).install(tuned)
        val again = PackStore(log = ChangeLog(db, clock))
        assertEquals(tuned.hash, again.activeHash)
    }

    @Test fun rejectedPackIsRecordedButNeverLive() {
        val log = ChangeLog(JdbcSqlDb.memory(), clock)
        val store = PackStore(log = log)
        val before = store.activeHash
        assertTrue(store.install(HarnessPack.default.copy(version = "x"), gate = { false }).isFailure)
        assertEquals(before, store.activeHash)
        assertEquals(ChangeStatus.REJECTED, log.timeline().single().status)
    }

    /** V1 gate: blame returns the right change among 3 overlapping ones. */
    @Test fun blameFindsTheNewestChangeTouchingTheComponent() {
        val log = ChangeLog(JdbcSqlDb.memory(), clock)
        log.seed(ChangeKind.PLUGIN, "plugin:voice", "v0")
        log.seed(ChangeKind.PLUGIN, "plugin:weather", "w0")
        now = 2_000; val a = log.propose(ChangeKind.PLUGIN, "plugin:voice", "v1", "talk to me"); log.markLive(a)
        now = 3_000; val b = log.propose(ChangeKind.PLUGIN, "plugin:weather", "w1", "cache results"); log.markLive(b)
        now = 4_000; val c = log.propose(ChangeKind.PLUGIN, "plugin:voice", "v2", "faster replies"); log.markLive(c)
        now = 5_000; val d = log.propose(ChangeKind.PLUGIN, "plugin:voice", "v3", "after the crash"); log.markLive(d)
        // the incident was first seen before d went live
        now = 4_500
        val inc = log.incident("plugin:voice/listen", "IllegalStateException", "Speech.start")
        assertEquals(listOf(c, a), log.suspects(inc)) // newest first; weather change b is not a suspect
        assertTrue(log.edges(c).any { it.second == Rel.CAUSED && it.third == inc })
        // repeats group into the same incident
        assertEquals(inc, log.incident("plugin:voice/listen", "IllegalStateException", "Speech.start"))
        assertEquals(2, log.incidents().single().count)
    }

    @Test fun lessonsLandOnTheTimelineAndUndoFlipsThemBack() {
        val db = JdbcSqlDb.memory()
        val log = ChangeLog(db, clock)
        val book = LessonBook(db, clock).also { it.changes = log }
        val id = book.add("Use a Ring for daily goals instead of a bar", "fitness", listOf("t1")).getOrThrow()
        val row = log.timeline().single()
        assertTrue(row.summary.contains("started trying"), row.summary)
        log.revert(row.id, "you tapped Undo").getOrThrow()
        assertEquals("undone", book.get(id)!!.status)
    }

    @Test fun digestIsSmallAndUseful() {
        val log = ChangeLog(JdbcSqlDb.memory(), clock)
        log.seed(ChangeKind.PLUGIN, "plugin:voice", "v0")
        val a = log.propose(ChangeKind.PLUGIN, "plugin:voice", "v1", "you said talk to me"); log.markLive(a, GateReport(48, 48))
        log.recordMetrics(a, "after", n = 20, success = 19)
        val d = log.digest("plugin:voice")
        assertTrue(d.contains("talk to me") && d.contains("95.0%"), d)
        assertTrue(d.length / 4 <= 200)
        assertEquals("Changed the voice plugin because you said talk to me.", log.get(a)!!.summary)
    }

    @Test fun cannotUndoUnderANewerChange() {
        val log = ChangeLog(JdbcSqlDb.memory(), clock)
        log.seed(ChangeKind.PLUGIN, "plugin:x", "0")
        val a = log.propose(ChangeKind.PLUGIN, "plugin:x", "1", "one"); log.markLive(a)
        val b = log.propose(ChangeKind.PLUGIN, "plugin:x", "2", "two"); log.markLive(b)
        assertTrue(log.revert(a, "no").isFailure)
        assertTrue(log.revert(b, "yes").isSuccess)
        assertEquals("1", log.blob(log.head("plugin:x")))
        assertTrue(log.revert(a, "now yes").isSuccess)
        assertEquals("0", log.blob(log.head("plugin:x")))
    }
}
