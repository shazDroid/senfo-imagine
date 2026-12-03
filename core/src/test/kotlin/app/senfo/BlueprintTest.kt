package app.senfo

import app.senfo.lint.Linter
import app.senfo.router.Blueprints
import app.senfo.runtime.*
import app.senfo.sul.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.*

class BlueprintTest {
    @Test fun allBlueprintsParseLintAndStart() {
        assertEquals(Blueprints.names.size, Blueprints.all.size)
        for (b in Blueprints.all) {
            val p = SulParser.parse(b.source)
            assertTrue(p.issues.isEmpty(), "${b.name}: ${p.issues}")
            val report = Linter.lint(p.program)
            assertTrue(report.ok, "${b.name}: ${report.errors}")
            assertTrue(report.warnings.isEmpty(), "${b.name}: ${report.warnings}")
            val rt = AppRuntime(p.program, scope = CoroutineScope(Dispatchers.Unconfined))
            rt.start()
            assertTrue(rt.errors.value.isEmpty(), "${b.name}: ${rt.errors.value}")
            assertTrue(b.match.isNotEmpty(), b.name)
        }
    }

    @Test fun calculatorWorksWithoutJs() {
        val p = SulParser.parse(Blueprints.byName("calculator")!!.source).program
        val rt = AppRuntime(p, scope = CoroutineScope(Dispatchers.Unconfined)).also { it.start() }
        for (k in listOf("1", "2", "×", "3", "+", "4", "=")) rt.fire(ExprParser.parse("press(key)"), mapOf("key" to k))
        assertEquals(40.0, rt.state["result"])
        rt.fire(ExprParser.parse("press(\"C\")"))
        assertEquals("", rt.state["expr"])
        for (k in listOf("9", "÷", "0", "=")) rt.fire(ExprParser.parse("press(key)"), mapOf("key" to k))
        assertEquals("∞", Values.str(rt.state["result"]))
    }

    @Test fun spendsRollUpByCategory() {
        val ds = InMemoryDatasets()
        val p = SulParser.parse(Blueprints.byName("spends")!!.source).program
        val rt = AppRuntime(p, datasets = ds, scope = CoroutineScope(Dispatchers.Unconfined)).also { it.start() }
        rt.assign(ExprParser.parse("amount"), 250.0); rt.assign(ExprParser.parse("category"), "Food"); rt.fire(ExprParser.parse("add()"))
        rt.assign(ExprParser.parse("amount"), 1000.0); rt.assign(ExprParser.parse("category"), "Rent"); rt.fire(ExprParser.parse("add()"))
        assertNull(rt.state["amount"])
        rt.assign(ExprParser.parse("amount"), 0.0); rt.fire(ExprParser.parse("add()")) // ignored
        assertEquals(2, ds.rows("spends").size)
        assertEquals(1250.0, rt.evaluator().eval(ExprParser.parse("total")))
        assertEquals("Rent", rt.evaluator().eval(ExprParser.parse("byCat[0].key")))
    }
}
