package app.senfo

import app.senfo.agent.*
import app.senfo.harness.LessonBook
import app.senfo.lint.Linter
import app.senfo.memory.JdbcSqlDb
import app.senfo.memory.Memory
import app.senfo.runtime.*
import app.senfo.shell.*
import app.senfo.sul.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlin.random.Random
import kotlin.test.*

/**
 * Adversarial pass: hostile, broken or huge inputs at every layer. Nothing here may crash the app;
 * a bad input must end as a syntax error, a lint fix, a friendly failure, or a safe no-op.
 */
class BreakItTest {
    private val allowed = setOf(SulSyntaxError::class, EvalError::class)

    private fun safeParse(src: String) {
        try { val p = SulParser.parse(src).program; Linter.lint(p) }
        catch (e: Throwable) { if (e::class !in allowed) throw AssertionError("parser/linter crashed with ${e::class.simpleName} on ${src.take(80).replace("\n", "⏎")}", e) }
    }

    @Test fun parserSurvivesRandomGarbage() {
        val rnd = Random(42)
        val alphabet = "app state root = ( ) [ ] { } \" , . : ; + - * / % ! ? => && || # @ \\ \n\t 0 1 9 a z Column Text Button on= bind= é 😀 \u0000 ‮"
        val tokens = alphabet.split(' ').filter { it.isNotEmpty() } + listOf(" ", "\n")
        repeat(3000) { safeParse(buildString { repeat(rnd.nextInt(1, 60)) { append(tokens[rnd.nextInt(tokens.size)]) } }) }
    }

    @Test fun parserSurvivesMutatedRealApps() {
        val rnd = Random(7)
        val srcs = app.senfo.router.Blueprints.names.map { app.senfo.router.Blueprints.byName(it)!!.source }
        repeat(1500) {
            val s = StringBuilder(srcs[rnd.nextInt(srcs.size)])
            repeat(rnd.nextInt(1, 6)) {
                if (s.isEmpty()) return@repeat
                val i = rnd.nextInt(s.length)
                when (rnd.nextInt(3)) { 0 -> s.deleteCharAt(i); 1 -> s.insert(i, "()[]{}\",=".random(rnd)); else -> s.setCharAt(i, "()[]{}\",=".random(rnd)) }
            }
            safeParse(s.toString())
        }
    }

    @Test fun deepNestingDoesNotOverflowTheStack() {
        safeParse("app \"Deep\"\nroot = " + "Column(".repeat(5000) + ")".repeat(5000))
        safeParse("app \"Deep\"\nstate x = " + "[".repeat(5000) + "]".repeat(5000))
        safeParse("app \"Deep\"\nstate x = " + "(".repeat(5000) + "1" + ")".repeat(5000))
        safeParse("app \"Deep\"\nstate x = 1" + " + 1".repeat(20000))
    }

    @Test fun hugeAndOddProgramsStayBounded() {
        safeParse("app \"" + "A".repeat(100_000) + "\"\nroot = Text(\"hi\")")
        safeParse("app \"Many\"\n" + (1..3000).joinToString("\n") { "s$it = Text(\"$it\")" } + "\nroot = Column(" + (1..3000).joinToString(",") { "s$it" } + ")")
        safeParse("app \"Unterminated\nroot = Text(\"oops)")
        safeParse("﻿app \"BOM\"\r\nroot = Text(\"crlf\")\r\n")
    }

    @Test fun cyclicReferencesDoNotHang() {
        val src = "app \"Loop\"\nroot = Column(a)\na = Column(b)\nb = Column(a)"
        safeParse(src)
        val p = runCatching { SulParser.parse(src).program }.getOrNull() ?: return
        val rt = AppRuntime(p, scope = CoroutineScope(Dispatchers.Unconfined))
        runCatching { rt.start() }.exceptionOrNull()?.let { if (it is StackOverflowError) fail("cyclic ids overflow the stack") }
    }

    @Test fun cyclicDerivedStateDoesNotHang() {
        val src = "app \"Loop\"\nstate n = 0\na = b + 1\nb = a + 1\nroot = Column(Text(a))"
        safeParse(src)
        val p = runCatching { SulParser.parse(src).program }.getOrNull() ?: return
        val rt = AppRuntime(p, scope = CoroutineScope(Dispatchers.Unconfined))
        runCatching { rt.start() }.exceptionOrNull()?.let { if (it is StackOverflowError) fail("cyclic derived state overflows the stack") }
    }

    @Test fun evaluatorEdgeArithmetic() {
        val ev = Evaluator(resolve = { Missing })
        fun e(s: String) = runCatching { ev.eval(ExprParser.parse(s)) }
        listOf("1/0", "0/0", "-1/0", "10 % 0", "\"a\" * 3", "null + 1", "[1,2][99]", "{}.x.y.z", "\"x\".length.foo",
            "sum([])", "avg([])", "max([])", "min([])", "round(1e308 * 10)", "sort(null)", "groupBy(null, \"a\")", "count(5)")
            .forEach { s -> e(s).exceptionOrNull()?.let { if (it !is EvalError && it !is SulSyntaxError) fail("$s threw ${it::class.simpleName}: ${it.message}") } }
    }

    // ---- session level ----

    private val host = object : HostBridge { override suspend fun request(capability: String, reason: String) = true }

    private fun session(scope: CoroutineScope, model: ModelClient) =
        Session(Memory(JdbcSqlDb.memory()), LessonBook(JdbcSqlDb.memory()), host, MemoryVault(), { model }, scope = scope)
            .also { it.updateSettings(it.settings.value.copy(proxyUrl = "https://proxy.example")) }

    private suspend fun Session.settle() { repeat(500) { if (gen.value !is Gen.Working) return; delay(10) }; error("still working: ${gen.value}") }

    @Test fun blankAndHugeAsksAreHandled() = runBlocking {
        val s = session(this, FakeModelClient { "app \"X\"\nroot = Text(\"ok\")" })
        s.ask(""); s.ask("   \n\t "); s.settle()
        assertTrue(s.gen.value !is Gen.Working)
        s.ask("make " + "a very long request ".repeat(5000)); s.settle()
        assertTrue(s.gen.value !is Gen.Working)
        coroutineContext.cancelChildren()
    }

    @Test fun modelReturnsJunk() = runBlocking {
        val junk = ArrayDeque(listOf(
            "", "Sure! Here is your app:", "```\napp \"Fenced\"\nroot = Text(\"hi\")\n```", "<html><body>hi</body></html>",
            "{\"app\": \"json\"}", "app \"Only header\"", "root = Text(\"no header\")", "\u0000\u0001\u0002",
            (1..4000).joinToString("\n") { "x$it = Text(\"$it\")" },
        ))
        val model = FakeModelClient { junk.removeFirstOrNull() ?: "Sorry, I cannot." }
        val s = session(this, model)
        repeat(9) { s.ask("make a garden planner number $it"); s.settle(); s.dismissError(); s.close() }
        coroutineContext.cancelChildren()
    }

    @Test fun modelThrowsUnexpectedExceptions() = runBlocking {
        val errs = ArrayDeque<Throwable>(listOf(IllegalStateException("boom"), RuntimeException(), OutOfMemoryError("fake"), java.net.SocketTimeoutException("slow")))
        val model = ModelClient { _ -> flow { emit(ModelEvent.Delta("app \"A\"\n")); throw errs.removeFirst() } }
        val s = session(this, model)
        repeat(3) {
            s.ask("make a habit tracker $it"); s.settle()
            assertTrue(s.gen.value is Gen.Failed || s.open.value != null, "ends cleanly: ${s.gen.value}")
            s.dismissError(); s.close()
        }
        coroutineContext.cancelChildren()
    }

    @Test fun rapidFireAsksAndCancels() = runBlocking {
        val model = ModelClient { _ -> flow { delay(50); emit(ModelEvent.Delta("app \"Slow\"\nroot = Text(\"ok\")\n")); emit(ModelEvent.Done("m", "end_turn", Usage(1, 1))) } }
        val s = session(this, model)
        repeat(20) { s.ask("make a slow app $it"); if (it % 3 == 0) s.cancel() }
        s.cancel(); s.cancel(); s.close(); s.close(); s.undoLast(); s.dismissError()
        s.ask("make the final app"); s.settle()
        assertTrue(s.gen.value !is Gen.Working)
        coroutineContext.cancelChildren()
    }

    @Test fun hostileTitlesAndTextAreStoredSafely() = runBlocking {
        val nasty = "Robert'); DROP TABLE apps;-- ‮😀 \"quoted\" \\ back"
        val s = session(this, FakeModelClient { "app \"${nasty.replace("\\", "\\\\").replace("\"", "\\\"")}\"\nroot = Text(\"hi\")" })
        s.ask("make $nasty"); s.settle()
        s.ask("calculator"); s.settle()
        assertTrue(s.apps.value.size >= 1, "apps table still works")
        coroutineContext.cancelChildren()
    }
}
