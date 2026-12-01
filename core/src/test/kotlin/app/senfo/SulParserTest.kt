package app.senfo

import app.senfo.sul.*
import kotlin.test.*

class SulParserTest {
    private val weather = """
        app "Weather" icon="☀️" color=#4FA3FF
        need location, http:api.open-meteo.com
        data wx = get("https://api.open-meteo.com/v1/forecast?latitude={loc.lat}&longitude={loc.lon}&current=temperature_2m,weather_code&daily=temperature_2m_max")
        root = Column(hero, week)
        hero = Hero(title=round(wx.current.temperature_2m) + "°", sub=loc.city, icon=weatherIcon(wx.current.weather_code))
        week = Chart(type="bar", data=wx.daily, x="time", y="temperature_2m_max")
    """.trimIndent()

    @Test fun parsesWeatherApp() {
        val p = SulParser.parse(weather)
        assertTrue(p.issues.isEmpty(), p.issues.toString())
        val prog = p.program
        assertEquals("Weather", prog.meta.title)
        assertEquals("☀️", prog.meta.icon)
        assertEquals("#4FA3FF", prog.meta.color)
        assertEquals(setOf("location", "http:api.open-meteo.com"), prog.needs)
        assertEquals(listOf("root", "hero", "week"), prog.nodes.keys.toList())
        assertEquals("root", prog.rootId())
        assertEquals("Column", prog.nodes["root"]!!.callee)
    }

    @Test fun streamsInArbitraryChunks() {
        val parser = SulParser()
        val applied = mutableListOf<String>()
        parser.onApplied { applied += it }
        weather.chunked(7).forEach { parser.feed(it) }
        parser.finish()
        assertEquals(listOf("app", "need", "data.wx", "root", "hero", "week"), applied)
    }

    @Test fun patchReplacesAndDeletes() {
        val prog = SulParser.parse(weather).program
        val patch = SulParser.parse("""
            app color=#8E5CFF
            week = Chart(type="line", data=wx.daily, x="time", y="temperature_2m_max")
            del hero
            root = Column(week)
        """.trimIndent(), prog)
        assertTrue(patch.issues.isEmpty(), patch.issues.toString())
        assertEquals("#8E5CFF", prog.meta.color)
        assertEquals("Weather", prog.meta.title) // untouched
        assertNull(prog.nodes["hero"])
        assertEquals(listOf("app", "week", "-hero", "root"), patch.touched.toList())
    }

    @Test fun badLinesAreReportedNotFatal() {
        val p = SulParser.parse("""
            app "X"
            root = Column(a b)
            a = Text("ok")
            this is nonsense
            b = button("lowercase")
        """.trimIndent())
        assertEquals(3, p.issues.size, p.issues.toString())
        assertNotNull(p.program.nodes["a"])
    }

    @Test fun jsBlocksMergeByFunctionName() {
        val prog = SulParser.parse("js\nfunction a(){ return 1 }\nfunction b(){ return 2 }\nend").program
        SulParser.parse("js\nfunction b(){ return 3 }\nend", prog)
        assertTrue(prog.js!!.contains("return 1"))
        assertTrue(prog.js!!.contains("return 3"))
        assertFalse(prog.js!!.contains("return 2"))
    }

    @Test fun markdownFencesAndCommentsIgnored() {
        val p = SulParser.parse("```sul\n# a comment\napp \"A\"\nroot = Text(\"hi\")\n```")
        assertTrue(p.issues.isEmpty())
        assertEquals("A", p.program.meta.title)
    }

    @Test fun printerRoundTrips() {
        val prog = SulParser.parse(weather).program
        val again = SulParser.parse(SulPrinter.print(prog)).program
        assertEquals(prog.nodes, again.nodes)
        assertEquals(prog.meta, again.meta)
        assertEquals(prog.data, again.data)
    }

    @Test fun stateFnPortLines() {
        val p = SulParser.parse("""
            state items = []
            state draft = ""
            fn add() = [push(items, {text: draft, done: false}), set(draft, "")]
            port out tasks: List = items
            port in budget: Number
        """.trimIndent())
        assertTrue(p.issues.isEmpty(), p.issues.toString())
        assertEquals(listOf("items", "draft"), p.program.state.keys.toList())
        assertEquals("out", p.program.ports["tasks"]!!.direction)
        assertEquals("Number", p.program.ports["budget"]!!.type)
        assertNull(p.program.ports["budget"]!!.source)
    }

    @Test fun wrappedStatementsAreJoined() {
        // seen from a real model: one Card call spread over six lines
        val src = "app \"Sky\"\nroot = Column(card)\ncard = Card(\n  Text(\"Sunlight (all colours) scatters\"),\n  Text(\"Blue scatters more\"),\n  title=\"The short answer\", gap=10)\nfoot = Text(\"done\")"
        val p = SulParser.parse(src)
        assertTrue(p.issues.isEmpty(), p.issues.toString())
        assertTrue(p.program.sources["card"]!!.contains("Blue scatters more"))
        assertNotNull(p.program.nodes["foot"])
    }

    @Test fun unclosedLineDoesNotSwallowTheNextStatement() {
        val p = SulParser.parse("app \"X\"\nroot = Column(a\nb = Text(\"hi\")\nstate n = 1")
        assertNotNull(p.program.nodes["b"])
        assertEquals(1, p.issues.size, p.issues.toString())
        assertTrue("n" in p.program.state)
    }
}
