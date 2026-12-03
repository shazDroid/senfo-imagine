package app.senfo

import app.senfo.runtime.*
import app.senfo.sul.*
import kotlinx.coroutines.*
import kotlin.test.*

class RuntimeTest {
    private fun rt(src: String, host: HostBridge = NoHost, script: ScriptEngine? = null, ds: DatasetStore = InMemoryDatasets()): AppRuntime {
        val p = SulParser.parse(src)
        assertTrue(p.issues.isEmpty(), p.issues.toString())
        return AppRuntime(p.program, host = host, script = script, datasets = ds, scope = CoroutineScope(Dispatchers.Unconfined)).also { it.start() }
    }
    private fun AppRuntime.e(s: String) = evaluator().eval(ExprParser.parse(s))
    private fun AppRuntime.act(s: String, locals: Map<String, Any?> = emptyMap()) = fire(ExprParser.parse(s), locals)

    @Test fun counterActions() {
        val r = rt("state count = 0\nfn bump(n) = inc(count, n)\nroot = Column(Text(count), Button(\"+\", on=inc(count)))")
        r.act("inc(count)"); r.act("inc(count)"); r.act("bump(5)"); r.act("dec(count, 1, min=0)")
        assertEquals(6.0, r.state["count"])
        r.act("reset()"); assertEquals(0.0, r.state["count"])
        assertTrue(r.version.value > 0)
    }

    @Test fun todoListWritesThroughItemRefs() {
        val r = rt("""
            state todos = []
            state draft = ""
            fn add() = [push(todos, {text: draft, done: false}), set(draft, "")]
        """.trimIndent())
        r.assign(ExprParser.parse("draft"), "milk"); r.act("add()")
        r.assign(ExprParser.parse("draft"), "eggs"); r.act("add()")
        assertEquals(2, (r.state["todos"] as List<*>).size)
        assertEquals("", r.state["draft"])
        // tick the second row as the List renderer would
        val locals = r.itemLocals(ExprParser.parse("todos"), 1, (r.state["todos"] as List<*>)[1])
        r.act("toggle(it.done)", locals)
        assertEquals(true, ((r.state["todos"] as List<*>)[1] as Map<*, *>)["done"])
        assertEquals(1.0, r.e("count(todos, t => t.done)"))
        r.act("remove(todos, t => t.done)")
        assertEquals(listOf("milk"), (r.state["todos"] as List<*>).map { (it as Map<*, *>)["text"] })
    }

    @Test fun datasetsAreSharedAcrossApps() {
        val ds = InMemoryDatasets()
        val spends = rt("data txns = store(\"spends\")\nfn log(a, c) = save(\"spends\", {amount: a, cat: c})", ds = ds)
        spends.act("log(120, \"Food\")"); spends.act("log(900, \"Rent\")")
        val budget = rt("data txns = store(\"spends\")\ndata total = sum(txns, \"amount\")", ds = ds)
        assertEquals(1020.0, budget.e("total"))
        assertEquals(2.0, budget.e("len(txns)"))
    }

    @Test fun computedDataDoesNotRecurseForever() {
        val r = rt("data a = b + 1\ndata b = a + 1")
        assertEquals(2.0, r.e("a")) // a -> b -> (a is busy => null) + 1 = 1 -> a = 2
    }

    @Test fun assigningToDataIsAnError() {
        val r = rt("data x = 5")
        r.act("set(x, 3)")
        assertTrue(r.errors.value.any { "can't be changed" in it })
    }

    @Test fun updateKeepsState() {
        val r = rt("state count = 0\nstate name = \"a\"")
        r.act("inc(count)")
        val p2 = SulParser.parse("state count = 0\nstate extra = 9\nroot = Text(count)").program
        r.update(p2)
        assertEquals(1.0, r.state["count"]); assertEquals(9.0, r.state["extra"]); assertFalse("name" in r.state)
    }

    @Test fun jsLogicRunsWithEffects() = runBlocking {
        val toasts = mutableListOf<String>()
        val host = object : HostBridge { override fun toast(message: String) { toasts += message } }
        val engine = QuickJsEngine()
        val r = rt("""
            state expr = ""
            state result = ""
            js
            function press(k) {
              if (k === "C") { state.expr = ""; state.result = ""; return }
              if (k === "=") { state.result = String(eval(state.expr.replace(/×/g,"*"))); host.toast("done"); return }
              state.expr += k
            }
            end
        """.trimIndent(), host = host, script = engine)
        listOf("7", "×", "6", "=").forEach { r.act("press(\"$it\")"); waitFor { true } }
        waitFor { r.state["result"] == "42" }
        assertEquals("42", r.state["result"]); assertEquals(listOf("done"), toasts)
        engine.close()
    }

    @Test fun setTimeoutWorksLikeAMemoryGame() = runBlocking {
        // a real model wrote this: show both cards, then flip them back after 700 ms
        val engine = QuickJsEngine()
        val r = rt("""
            state cards = [{e: "a", open: false}, {e: "b", open: false}]
            state lock = false
            js
            function flip(i){ var c = state.cards; c[i].open = true; if (i === 1) { state.lock = true; setTimeout(function(){ c[0].open = false; c[1].open = false; state.lock = false; state.cards = c.slice(); }, 300); } state.cards = c.slice(); }
            end
        """.trimIndent(), script = engine)
        r.act("flip(0)"); waitFor { (r.state["cards"] as List<*>).let { (it[0] as Map<*, *>)["open"] == true } }
        r.act("flip(1)"); waitFor { r.state["lock"] == true }
        assertEquals(true, ((r.state["cards"] as List<*>)[1] as Map<*, *>)["open"], "both cards visible first")
        waitFor { r.state["lock"] == false }
        assertEquals(false, ((r.state["cards"] as List<*>)[1] as Map<*, *>)["open"], "then flipped back")
        engine.close()
    }

    @Test fun repeatingRemindersAndTheirPermission() {
        // "remind me to drink water every 2 hrs": a live model wrote a one-shot notify; now it can repeat
        val calls = mutableListOf<String>()
        val host = object : HostBridge {
            override fun notify(title: String, text: String, delaySeconds: Long, everySeconds: Long) { calls += "$title/$delaySeconds/$everySeconds" }
            override fun stopNotify(title: String) { calls += "stop $title" }
        }
        val src = "app \"Water\"\nroot = Column(Button(\"Remind\", on=notify(\"Drink water\", every=7200)), Button(\"Stop\", on=stopNotify(\"Drink water\")))"
        val p = SulParser.parse(src).program
        app.senfo.lint.Linter.lint(p)
        assertTrue("notifications" in p.needs, "notify asks for the notification permission (Android 13+)")
        val r = AppRuntime(p, host = host, scope = CoroutineScope(Dispatchers.Unconfined)).also { it.start() }
        r.act("notify(\"Drink water\", every=7200)"); r.act("stopNotify(\"Drink water\")")
        assertEquals(listOf("Drink water/7200/7200", "stop Drink water"), calls)
    }

    @Test fun endlessLoopIsStopped() = runBlocking {
        val engine = QuickJsEngine(timeoutMs = 800)
        val t0 = System.currentTimeMillis()
        val e1 = assertFailsWith<ScriptError> { engine.call("function f(){ while(true){} }", "f", emptyList(), emptyMap()) }
        val e2 = assertFailsWith<ScriptError> { engine.call("function g(){ for(;;){ } }", "g", emptyList(), emptyMap()) }
        val e3 = assertFailsWith<ScriptError> { engine.call("function h(){ return h() }", "h", emptyList(), emptyMap()) }
        assertTrue(System.currentTimeMillis() - t0 < 5000, "guard too slow")
        assertTrue("too long" in e1.message!!, e1.message); assertTrue("too long" in e2.message!!)
        assertNotNull(e3.message)
        // the engine still works afterwards
        val ok = engine.call("function k(a){ state.n = a * 2; return 1 }", "k", listOf(21.0), mapOf("n" to 0.0))
        assertEquals(42.0, ok.state!!["n"])
        engine.close()
    }

    @Test fun jsCannotReachOutside() = runBlocking {
        val engine = QuickJsEngine()
        val r = engine.call("function f(){ return [typeof fetch, typeof require, typeof XMLHttpRequest, typeof process].join(',') }", "f", emptyList(), emptyMap())
        assertEquals("undefined,undefined,undefined,undefined", r.value)
        engine.close()
    }

    @Test fun loopInstrumentationKeepsStringsIntact() {
        val src = "var s = \"while(true)\"; for (var i = 0; i < 3; i++) { while (x) {} } // for(;;)"
        val out = JsGuard.instrument(src)
        assertTrue(out.contains("\"while(true)\""), out)
        assertTrue(out.contains("for (var i = 0; __t() && ( i < 3);  i++)"), out)
        assertTrue(out.contains("while (__t() && (x))"), out)
        assertTrue(out.endsWith("// for(;;)"))
    }

    @Test fun csvImport() {
        val rows = Csv.parse("Date,Category,Amount\n2026-11-01,Food,120.50\n2026-11-02,\"Rent, flat\",900\n")
        assertEquals(2, rows.size)
        assertEquals("Rent, flat", rows[1]["category"]); assertEquals(120.5, rows[0]["amount"]); assertEquals("2026-11-01", rows[0]["date"])
    }

    @Test fun hostAllowList() {
        assertTrue(OkHttpFetcher.hostAllowed("api.open-meteo.com", setOf("api.open-meteo.com")))
        assertTrue(OkHttpFetcher.hostAllowed("x.api.open-meteo.com", setOf("*.open-meteo.com")))
        assertFalse(OkHttpFetcher.hostAllowed("evil.com", setOf("api.open-meteo.com")))
        assertFalse(OkHttpFetcher.hostAllowed("open-meteo.com.evil.com", setOf("open-meteo.com")))
    }

    @Test fun secretsNeverEnterState() {
        val r = rt("state u = \"https://api.x.com/?k=\" + key(\"openweather\")")
        val u = r.state["u"] as String
        assertFalse(u.contains("SECRET"))
        val f = OkHttpFetcher(secrets = { if (it == "openweather") "SECRET" else null })
        assertEquals("https://api.x.com/?k=SECRET", f.fillSecrets(u))
    }

    private suspend fun waitFor(cond: () -> Boolean) { repeat(100) { if (cond()) return; delay(30) } }
}
