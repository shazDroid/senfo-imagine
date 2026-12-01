package app.senfo.plugins

import app.senfo.agent.FakeModelClient
import app.senfo.harness.ChangeKind
import app.senfo.harness.LessonBook
import app.senfo.memory.JdbcSqlDb
import app.senfo.memory.Memory
import app.senfo.runtime.HostBridge
import app.senfo.runtime.QuickJsEngine
import app.senfo.shell.Gen
import app.senfo.shell.MemoryVault
import app.senfo.shell.Session
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "Talk to me" end to end: Senfo writes a voice plugin, tests it, asks for the mic, goes live and starts listening. */
class SelfUpgradeTest {
    class Phone : HostBridge {
        val spoken = mutableListOf<String>(); val asked = mutableListOf<String>(); val requested = mutableListOf<String>()
        override fun speak(text: String) { spoken += text }
        override fun ask(prompt: String) { asked += prompt }
        override suspend fun request(capability: String, reason: String): Boolean { requested += capability; return true }
        override suspend fun listen(prompt: String?, lang: String?): String? = "what's the weather"
    }

    val voicePlugin = """
        Here you go:
        {"id":"voice","version":1,"title":"Voice","summary":"Talk with Senfo out loud","actions":["start","reply","say"],
         "bridge":["speech.say","speech.listen","ui.ask"],"permissions":["mic"],"triggers":["talk to me","voice"],
         "tests":[{"call":"say","args":["hi"],"bridge":["speech.say"]},{"call":"start","args":["talk to me"],"bridge":["speech.say","speech.listen"]},
                  {"call":"heard","args":["hello"],"bridge":["ui.ask"]},{"call":"reply","args":["Here is Weather."],"bridge":["speech.say"]}],
         "source":"function say(t){ bridge.call('speech.say', {text: String(t)}); }\nfunction start(r){ state.on = true; bridge.call('speech.say', {text: 'I am listening'}); bridge.call('speech.listen', {}, 'heard'); }\nfunction heard(t){ if (t) bridge.call('ui.ask', {text: t}); }\nfunction reply(t){ if (state.on !== false) bridge.call('speech.say', {text: t}); }"}
    """.trimIndent()

    @Test fun talkToMe(): Unit = runBlocking {
        val db = JdbcSqlDb.memory()
        val phone = Phone()
        val model = FakeModelClient { voicePlugin }
        val s = Session(Memory(db), LessonBook(db), phone, MemoryVault(), { model }, scriptFactory = { QuickJsEngine() }, scope = this)
        s.updateSettings(s.settings.value.copy(proxyUrl = "https://p.example"))
        s.ask("talk to me")
        repeat(300) { if (s.plugins!!.plugin("voice") != null && phone.asked.isNotEmpty()) return@repeat; delay(20) }
        assertTrue(s.gen.value !is Gen.Failed, s.gen.value.toString())
        assertEquals(listOf("mic"), phone.requested)
        assertEquals(listOf("I am listening"), phone.spoken)
        assertEquals(listOf("what's the weather"), phone.asked, "what the user said becomes the next request")
        assertTrue(s.timeline().any { it.kind == ChangeKind.PLUGIN && it.summary.contains("voice") })
        val writes = model.requests.filter { r -> r.system.any { "You write capability plugins" in it.text } }
        assertTrue(writes.single().messages.single().content.contains("bridge.speech.listen"), "the writer sees the bridge blueprint")
        assertEquals(1, model.requests.count { r -> r.system.any { "You review a capability plugin" in it.text } }, "a clean-context reviewer checked it")
        // asking again uses the installed ability, no new model call
        s.ask("talk to me")
        repeat(100) { if (phone.spoken.size >= 2) return@repeat; delay(20) }
        assertEquals(2, model.requests.size, "write + review once, then no more model calls")
        // seen in a live run: "say hello shahbaz" built an app instead of speaking
        s.ask("say hello shahbaz")
        repeat(100) { if (phone.spoken.contains("hello shahbaz")) return@repeat; delay(20) }
        assertTrue("hello shahbaz" in phone.spoken, phone.spoken.toString())
        assertEquals(2, model.requests.size, "saying something costs nothing")
        coroutineContext.cancelChildren()
    }
}

class SafeModeTest {
    @Test fun safeModeSwitchesUpgradesOffAndRepairBringsThemBack(): Unit = runBlocking {
        val db = JdbcSqlDb.memory()
        val dir = java.nio.file.Files.createTempDirectory("safe").toFile()
        val model = FakeModelClient { SelfUpgradeTest().voicePlugin }
        // first run: install voice, then two crashing starts
        val s1 = Session(Memory(db), LessonBook(db), SelfUpgradeTest.Phone(), MemoryVault(), { model }, scriptFactory = { QuickJsEngine() }, scope = this,
            rescue = app.senfo.harness.Rescue(dir))
        s1.updateSettings(s1.settings.value.copy(proxyUrl = "https://p.example"))
        s1.ask("talk to me")
        repeat(300) { if (s1.plugins!!.plugin("voice") != null) return@repeat; delay(20) }
        app.senfo.harness.Rescue(dir).onStart()
        val s = Session(Memory(db), LessonBook(db), SelfUpgradeTest.Phone(), MemoryVault(), { model }, scriptFactory = { QuickJsEngine() }, scope = this,
            rescue = app.senfo.harness.Rescue(dir))
        assertTrue(s.safeMode.value)
        assertTrue(s.plugins!!.installed().isEmpty())
        val msg = s.repairFromSafeMode()
        assertTrue(msg.startsWith("Everything checks out"), msg)
        assertTrue(!s.safeMode.value)
        assertEquals("voice", s.plugins!!.installed().single().id)
        assertTrue(s.resetUpgrades().startsWith("Reset 1"))
        assertTrue(s.plugins!!.installed().isEmpty())
        coroutineContext.cancelChildren()
    }
}
