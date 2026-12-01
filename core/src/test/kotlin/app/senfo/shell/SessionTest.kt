package app.senfo.shell

import app.senfo.agent.*
import app.senfo.harness.LessonBook
import app.senfo.memory.JdbcSqlDb
import app.senfo.memory.Memory
import app.senfo.runtime.HostBridge
import kotlinx.coroutines.*
import kotlin.test.*

class SessionTest {
    private val db: JdbcSqlDb = JdbcSqlDb.memory()
    private val memory: Memory = Memory(db)
    private val lessons: LessonBook = LessonBook(db)
    private val granted: MutableList<String> = mutableListOf()
    private val host: HostBridge = object : HostBridge {
        override suspend fun request(capability: String, reason: String): Boolean { granted += capability; return capability != "camera" }
    }
    private val replies: ArrayDeque<String> = ArrayDeque()
    private val model: FakeModelClient = FakeModelClient { req: ModelRequest -> if (req.system.first().text.startsWith("You write concise lessons")) "For reading apps, show a weekly chart." else replies.removeFirst() }

    private fun session(scope: CoroutineScope, url: String = "https://proxy.example") = Session(memory, lessons, host, MemoryVault(), { model }, scope = scope)
        .also { it.updateSettings(it.settings.value.copy(proxyUrl = url)) }

    private suspend fun Session.settle() { repeat(200) { if (gen.value !is Gen.Working) return; delay(10) }; error("still working: ${gen.value}") }

    @Test fun blueprintsWorkWithoutServer() = runBlocking {
        val s = session(this, url = "")
        s.ask("calculator")
        s.settle()
        assertEquals("Calculator", s.open.value!!.program.meta.title)
        assertEquals(1, s.apps.value.size)
        s.ask("make a garden planner with watering days")
        s.settle()
        assertEquals("not_configured", (s.gen.value as Gen.Failed).code)
        coroutineContext.cancelChildren()
    }

    @Test fun newEditUndoAndLearning() = runBlocking {
        val s = session(this)
        replies += "app \"Reading\" icon=\"📚\"\nstate pages = 0\nroot = Column(hero, Stepper(\"Pages\", bind=pages))\nhero = Hero(pages + \" pages\")"
        s.ask("a reading tracker")
        s.settle()
        val id = s.open.value!!.id!!
        assertFalse(s.open.value!!.draft)
        replies += "hero = Hero(pages + \" pages today\", tone=\"pink\")"
        s.ask("make the header pink")
        s.settle()
        assertEquals(id, s.open.value!!.id, "edit keeps the same app")
        assertTrue(s.open.value!!.program.sources["hero"]!!.contains("today"))
        assertTrue(s.open.value!!.canUndo)
        // the quick correction made the reflector write a lesson citing the first trace
        repeat(100) { if (lessons.all().isNotEmpty()) return@repeat; delay(10) }
        assertEquals(1, lessons.all().size)
        s.undoLast()
        assertFalse(s.open.value!!.program.sources["hero"]!!.contains("today"))
        assertTrue(memory.app(id)!!.source.contains("Hero(pages + \" pages\")"))
        s.close()
        assertNull(s.open.value)
        coroutineContext.cancelChildren()
    }

    @Test fun keysAndPermissionsAreGated() = runBlocking {
        val s = session(this)
        replies += "app \"Movies\"\nneed http:api.themoviedb.org, key:tmdb, camera, location\ndata m = get(\"https://api.themoviedb.org/3/movie/popular?api_key=\" + key(\"tmdb\"))\nroot = Column(Hero(\"Movies\"), Camera(bind=photo))"
        s.ask("popular movies from tmdb and a poster camera")
        s.settle()
        val o = s.open.value!!
        assertEquals(listOf("tmdb"), o.missingKeys)
        assertEquals(listOf("camera"), o.denied)
        assertTrue("location" in granted)
        assertFalse(s.saveKey("tmdb", "not a key"))
        assertTrue(s.saveKey("tmdb", "0123456789abcdef0123456789abcdef"))
        assertTrue(s.open.value!!.missingKeys.isEmpty())
        // the key never lands in memory, prompts or state
        assertFalse(db.query("SELECT * FROM apps").toString().contains("0123456789abcdef"))
        assertFalse(db.query("SELECT * FROM events").toString().contains("0123456789abcdef"))
        coroutineContext.cancelChildren()
    }

    @Test fun failedEditRestoresScreen() = runBlocking {
        val s = session(this)
        s.ask("todo list")
        s.settle()
        val before = s.open.value!!.program.sources["hero"]
        replies += "garbage"; replies += "still garbage"; replies += "nope"
        s.ask("add priorities")
        s.settle()
        assertTrue(s.gen.value is Gen.Failed)
        assertEquals(before, s.open.value!!.program.sources["hero"])
        coroutineContext.cancelChildren()
    }

    @Test fun keyGuidesCoverUnknownServices() {
        assertTrue(KeyGuides.forService("openweather").url.startsWith("https://"))
        assertEquals("Google Maps", KeyGuides.forService("google_maps").name)
        assertTrue(KeyGuides.forService("someNewThing").steps.isNotEmpty())
        assertFalse(KeyGuides.looksValid("googlemaps", "abc"))
        assertTrue(KeyGuides.looksValid("googlemaps", "AIza" + "x".repeat(35)))
    }

    @Test fun answersAreCardsNotApps() = runBlocking {
        val s = session(this)
        replies += "app \"Sky\" icon=\"sun\"\nroot = Column(Hero(\"Scattering\"), Card(Text(\"Blue light scatters most\")))"
        s.ask("why is the sky blue?")
        s.settle()
        assertNull(s.open.value!!.id, "an answer is not saved to Home")
        assertTrue(s.apps.value.isEmpty())
        replies += "root = Column(Hero(\"Scattering\"), Card(Text(\"Sunsets are red: longer path\")))"
        s.ask("and why are sunsets red")
        s.settle()
        assertTrue(s.apps.value.isEmpty(), "a follow-up on an answer stays an answer")
        val id = s.keepOpen()
        assertNotNull(id)
        assertEquals(1, s.apps.value.size)
        coroutineContext.cancelChildren()
    }
}
