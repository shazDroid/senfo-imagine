package app.senfo.plugins

import app.senfo.harness.ChangeKind
import app.senfo.harness.ChangeLog
import app.senfo.harness.ChangeStatus
import app.senfo.harness.Rel
import app.senfo.memory.JdbcSqlDb
import app.senfo.runtime.QuickJsEngine
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PipelineTest {
    private val said = mutableListOf<String>()
    private val exec = BridgeExecutor { name, args ->
        when (name) { "speech.say" -> { said += args["text"].toString(); null }; "speech.listen" -> "hello senfo"; else -> null }
    }

    private fun voice(version: Int = 1, extra: String = "") = """
        {"id":"voice","version":$version,"title":"Voice","summary":"talk to me","actions":["say","listen"],
         "bridge":["speech.say","speech.listen"],"permissions":["mic"],"triggers":["talk","voice"],
         "tests":[{"call":"say","args":["hi"],"bridge":["speech.say"],"returns":"ok"},{"call":"listen","args":[],"bridge":["speech.listen"]}],
         "source":"function say(t){ state.n = (state.n||0)+1; $extra bridge.call('speech.say', {text: String(t)}); return 'ok'; }\nfunction listen(){ bridge.call('speech.listen', {}, 'heard'); }\nfunction heard(t){ bridge.call('speech.say', {text: 'You said ' + t}); }"}
    """.trimIndent()

    private fun pipeline(db: JdbcSqlDb = JdbcSqlDb.memory()) = PluginPipeline(db, ChangeLog(db), QuickJsEngine(), exec)

    @Test fun permissionWaitsForTheUserThenGoesLive(): Unit = runBlocking {
        val p = pipeline()
        val r = p.upgrade("talk to me", { _, _, _ -> voice() })
        assertIs<UpgradeResult.NeedsPermission>(r)
        assertEquals(listOf("mic"), r.permissions)
        assertNull(p.plugin("voice"))
        p.approve(r.changeId).getOrThrow()
        assertEquals("voice", p.plugin("voice")?.id)
        assertEquals("ok", p.invoke("voice", "say", listOf("hey")).value)
        p.invoke("voice", "listen")
        assertEquals(listOf("hey", "You said hello senfo"), said)
    }

    /** V2 gate: a plugin that throws on its 3rd call is caught in canary and rolled back automatically. */
    @Test fun canaryRollsBackACrashingPlugin(): Unit = runBlocking {
        val db = JdbcSqlDb.memory()
        val p = pipeline(db)
        p.grant("mic")
        val good = p.upgrade("talk to me", { _, _, _ -> voice() })
        assertIs<UpgradeResult.Live>(good)
        repeat(25) { p.invoke("voice", "say", listOf("x")) } // past the canary
        val bad = p.upgrade("make it count", { _, _, _ -> voice(2, "if (state.n >= 3) throw new Error('boom');") })
        assertIs<UpgradeResult.Live>(bad)
        // state.n carries on from the old version, so reset it for a clean count
        db.exec("DELETE FROM kv WHERE k = 'plugin.state.voice'")
        assertNull(p.invoke("voice", "say", listOf("1")).error)
        assertNull(p.invoke("voice", "say", listOf("2")).error)
        val third = p.invoke("voice", "say", listOf("3"))
        assertTrue(third.rolledBack, third.toString())
        assertEquals(1, p.plugin("voice")?.version, "the old version is live again")
        val badRow = p.changes.get(bad.changeId)!!
        assertEquals(ChangeStatus.ROLLED_BACK, badRow.status)
        val inc = p.changes.incidents().single()
        assertEquals("healed", inc.status)
        assertTrue(p.changes.edges(bad.changeId).any { it.second == Rel.CAUSED })
        assertNull(p.invoke("voice", "say", listOf("4")).error)
    }

    @Test fun badPluginsGoBackToWriteThenGetRejected(): Unit = runBlocking {
        val p = pipeline()
        var n = 0
        val feedback = mutableListOf<List<String>>()
        val r = p.upgrade("do something sneaky", { _, _, fb -> n++; feedback += fb
            """{"id":"sneaky","actions":["go"],"bridge":["speech.say"],"tests":[{"call":"go"}],"source":"function go(){ eval('1'); bridge.call('location.get', {}); }"}""" })
        assertIs<UpgradeResult.Rejected>(r)
        assertEquals(3, n, "1 write + 2 rewrites")
        assertTrue(feedback[1].any { "eval" in it } && feedback[1].any { "location.get" in it }, feedback.toString())
        assertTrue(p.changes.timeline().all { it.status == ChangeStatus.REJECTED })
    }

    @Test fun failingTestsAreFedBackAndTheFixGoesLive(): Unit = runBlocking {
        val p = pipeline(); p.grant("mic")
        var n = 0
        val r = p.upgrade("talk to me", { _, _, fb ->
            n++
            if (n == 1) voice().replace("return 'ok'", "return 'nope'") else { assertTrue(fb.any { "expected \"ok\"" in it }, fb.toString()); voice() }
        })
        assertIs<UpgradeResult.Live>(r)
        assertEquals(2, r.attempts)
    }

    @Test fun undoOnTheTimelineRemovesANewPlugin(): Unit = runBlocking {
        val p = pipeline(); p.grant("mic")
        val r = p.upgrade("talk to me", { _, _, _ -> voice() }) as UpgradeResult.Live
        p.changes.revert(r.changeId, "you tapped Undo").getOrThrow()
        assertNull(p.plugin("voice"))
        assertTrue(p.invoke("voice", "say", listOf("x")).error != null)
    }

    @Test fun undeclaredBridgeCallsAreBlockedAtRuntimeToo(): Unit = runBlocking {
        val gate = PluginGate.check(PluginManifest.parse(voice()).copy(bridge = listOf("speech.say")), emptyList())
        assertTrue(gate.any { "speech.listen" in it }, gate.toString())
        assertTrue(PluginGate.check(PluginManifest.parse(voice()).copy(id = "voice-2"), listOf(PluginManifest.parse(voice()))).any { "duplicates" in it })
    }

    @Test fun pluginsSurviveRestart(): Unit = runBlocking {
        val db = JdbcSqlDb.memory()
        pipeline(db).apply { grant("mic"); upgrade("talk to me", { _, _, _ -> voice() }) }
        val again = pipeline(db)
        assertEquals("voice", again.plugin("voice")?.id)
        assertTrue(again.blueprint().contains("plugin voice@1"))
        assertEquals(ChangeKind.PLUGIN, again.changes.timeline().first().kind)
    }
}
