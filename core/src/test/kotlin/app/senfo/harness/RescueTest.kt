package app.senfo.harness

import app.senfo.memory.JdbcSqlDb
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RescueTest {
    private fun tmp(): File = Files.createTempDirectory("rescue").toFile()

    /** V3 gate: a plugin that crashes the app on start is found by bisection within 2 restarts. */
    @Test fun crashLoopOpensSafeModeAndBisectionFindsTheCulprit(): Unit = runBlocking {
        val dir = tmp()
        val crasher = "c-voice-2"
        // start 1 and 2 crash before the app ever gets healthy
        assertEquals(Rescue.Mode.NORMAL, Rescue(dir).onStart())
        assertEquals(Rescue.Mode.NORMAL, Rescue(dir).onStart())
        // start 3: safe mode
        val r = Rescue(dir)
        assertEquals(Rescue.Mode.SAFE, r.onStart())
        val result = r.bisect(listOf("c-weather-1", crasher, "c-notes-1")) { on -> crasher !in on }
        assertEquals(crasher, result.culprit)
        assertEquals(listOf("c-weather-1"), result.restored)
        assertEquals(2, result.smokeRuns)
        // the quarantine survives the next restart, and a healthy run leaves safe mode
        r.leaveSafeMode()
        val next = Rescue(dir)
        assertEquals(Rescue.Mode.NORMAL, next.onStart())
        assertTrue(crasher in next.quarantined())
        next.markHealthy(mapOf("harness.pack" to "abc"))
        assertEquals(mapOf("harness.pack" to "abc"), Rescue(dir).lastKnownGood())
    }

    @Test fun healthyStartsNeverTripSafeMode() {
        val dir = tmp()
        repeat(5) { val r = Rescue(dir); assertEquals(Rescue.Mode.NORMAL, r.onStart()); r.markHealthy(emptyMap()) }
    }

    @Test fun backupsKeepThreeAndRestoreTheNewestGoodOne() {
        val dir = tmp(); val db = File(dir, "senfo.db")
        var t = 1L
        val b = DbBackups(db, File(dir, "backups"), clock = { t })
        for (v in listOf("v1", "v2", "v3", "v4")) { db.writeText(v); b.backup(); t++ }
        assertEquals(3, b.copies().size)
        db.writeText("corrupt")
        b.restore { it.readText() != "v4" } // pretend the newest copy is bad too
        assertEquals("v3", db.readText())
    }

    @Test fun healerRollsBackTheBlamedChangeWithZeroTokens(): Unit = runBlocking {
        val log = ChangeLog(JdbcSqlDb.memory())
        log.seed(ChangeKind.PLUGIN, "plugin:weather", "w0")
        val bad = log.propose(ChangeKind.PLUGIN, "plugin:weather", "w1", "cache results"); log.markLive(bad)
        var modelCalls = 0
        val healer = Healer(log, verify = { log.blob(log.head("plugin:weather")) == "w0" }, modelRepair = { _, _, _ -> modelCalls++; false }, sleep = {})
        val out = healer.heal("plugin:weather", IllegalStateException("bad cache"))
        assertTrue(out.healed); assertEquals(Healer.Step.ROLLBACK, out.step); assertEquals(0, modelCalls)
        assertEquals("healed", log.incidents().single().status)
    }

    @Test fun healerRetriesTransientErrorsFirst(): Unit = runBlocking {
        val log = ChangeLog(JdbcSqlDb.memory())
        var tries = 0
        val out = Healer(log, verify = { true }, sleep = {}).heal("model", java.io.IOException("connection reset")) { ++tries >= 2 }
        assertEquals(Healer.Step.RETRY, out.step); assertEquals(2, tries)
    }

    @Test fun healerFallsBackToSafeMode(): Unit = runBlocking {
        val out = Healer(ChangeLog(JdbcSqlDb.memory()), verify = { false }, sleep = {}).heal("render", RuntimeException("boom"))
        assertFalse(out.healed); assertEquals(Healer.Step.SAFE_MODE, out.step)
    }
}
