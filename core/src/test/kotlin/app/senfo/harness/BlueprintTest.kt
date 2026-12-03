package app.senfo.harness

import app.senfo.agent.Tokens
import app.senfo.memory.JdbcSqlDb
import app.senfo.plugins.*
import app.senfo.runtime.HostBridge
import app.senfo.runtime.InMemoryDatasets
import app.senfo.runtime.QuickJsEngine
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlueprintTest {
    private val voice = app.senfo.plugins.SelfUpgradeTest().voicePlugin

    private fun setup(): Triple<PluginPipeline, Blueprint, ChangeLog> {
        val db = JdbcSqlDb.memory(); val log = ChangeLog(db)
        val pl = PluginPipeline(db, log, QuickJsEngine(), { _, _ -> null }).also { it.grant("mic") }
        val bp = Blueprint(log, pl) { HarnessPack.default }
        pl.contextFor = { bp.forUpgrade(it) }
        return Triple(pl, bp, log)
    }

    /** V4 gate: the index stays under 300 tokens. */
    @Test fun indexIsSmall(): Unit = runBlocking {
        val (pl, bp, _) = setup()
        pl.upgrade("talk to me", { _, _, _ -> voice })
        val idx = bp.index()
        assertTrue(Tokens.estimate(idx) < 300, "index is ${Tokens.estimate(idx)} tokens:\n$idx")
        assertTrue("plugin voice@1" in idx && "kernel:rescue fixed" in idx)
        assertTrue(bp.card("plugin:voice").contains("tests 4"))
        assertNull(bp.source("kernel:router"), "kernel source is never offered")
    }

    /** V4 gate: the writer updates an existing plugin instead of writing a duplicate. */
    @Test fun reuseInsteadOfDuplicate(): Unit = runBlocking {
        val (pl, _, log) = setup()
        pl.upgrade("talk to me", { _, _, _ -> voice })
        val contexts = mutableListOf<String>()
        val r = pl.upgrade("make your voice slower", { _, ctx, fb ->
            contexts += ctx
            if (fb.isEmpty()) voice.replace("\"id\":\"voice\"", "\"id\":\"voice-slow\"") // a lazy duplicate first
            else { assertTrue(fb.any { "duplicates plugin voice" in it }); voice.replace("\"version\":1", "\"version\":2") }
        })
        assertIs<UpgradeResult.Live>(r)
        assertTrue(contexts.first().contains("SOURCE (update this one"), "the writer was shown the existing plugin")
        assertEquals(2, pl.plugin("voice")?.version)
        assertNull(pl.plugin("voice-slow"))
        assertTrue(log.edges(r.changeId).any { it.second == Rel.SUPERSEDES })
    }

    /** Drift check: every bridge call in the blueprint is really handled by the phone side. */
    @Test fun everyBridgeCallIsImplemented(): Unit = runBlocking {
        val exec = HostBridgeExecutor(object : HostBridge {}, InMemoryDatasets())
        val args = mapOf("text" to "x", "url" to "https://example.com", "dataset" to "d", "row" to mapOf("a" to 1.0), "title" to "t")
        for (f in Bridge.catalog) {
            val err = runCatching { exec.call(f.name, args) }.exceptionOrNull()
            assertTrue(err == null || "no bridge call" !in (err.message ?: ""), "${f.name} is in the blueprint but not implemented")
        }
    }
}
