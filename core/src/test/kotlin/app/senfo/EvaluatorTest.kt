package app.senfo

import app.senfo.sul.*
import kotlin.test.*

class EvaluatorTest {
    private val state = mutableMapOf<String, Any?>(
        "count" to 3.0, "name" to "Asha",
        "txns" to listOf(
            mapOf("cat" to "Food", "amount" to 120.0), mapOf("cat" to "Rent", "amount" to 900.0),
            mapOf("cat" to "Food", "amount" to 80.0)),
    )
    private val ev = Evaluator(resolve = { if (it in state) state[it] else Missing })
    private fun e(s: String) = ev.eval(ExprParser.parse(s))

    @Test fun arithmeticAndStrings() {
        assertEquals(7.0, e("1 + 2 * 3"))
        assertEquals("Hi Asha, you have 3 items", e("\"Hi {name}, you have {count} items\""))
        assertEquals("3°", e("count + \"°\""))
        assertEquals(true, e("count >= 3 && name == \"Asha\""))
        assertEquals("big", e("count > 2 ? \"big\" : \"small\""))
        assertEquals(2.0, e("10 % 4"))
    }

    @Test fun listsAndLambdas() {
        assertEquals(1100.0, e("sum(txns, t => t.amount)"))
        assertEquals(1100.0, e("sum(txns, \"amount\")"))
        assertEquals(listOf(120.0, 900.0, 80.0), e("txns.amount"))
        assertEquals(2.0, e("count(txns, t => t.cat == \"Food\")"))
        val g = e("groupBy(txns, \"cat\", sum=\"amount\")") as List<*>
        assertEquals("Rent", (g[0] as Map<*, *>)["key"]); assertEquals(200.0, (g[1] as Map<*, *>)["sum"])
        assertEquals(listOf(80.0, 120.0, 900.0), e("sort(txns.amount)"))
        assertEquals(900.0, e("txns.amount.max()"))
        assertEquals(listOf(2.0, 4.0), e("map([1,2], x => x * 2)"))
    }

    @Test fun calcIsSafeArithmetic() {
        assertEquals(14.0, Builtins.calc("2+3×4"))
        assertEquals(2.5, Builtins.calc("5÷2"))
        assertEquals(8.0, Builtins.calc("2^3"))
        assertTrue(Builtins.calc("2+").isNaN())
        assertTrue(Builtins.calc("java.lang.System.exit(0)").isNaN())
        assertEquals(0.5, Builtins.calc("50%"))
    }

    @Test fun missingNamesAreNullAndTracked() {
        val unknown = mutableSetOf<String>()
        val v = Evaluator(resolve = { Missing }, unknownNames = unknown).eval(ExprParser.parse("wx.current.temp"))
        assertNull(v); assertEquals(setOf("wx"), unknown)
    }

    @Test fun parallelArraysBecomeRows() {
        val rows = Values.list(mapOf("time" to listOf("a", "b"), "t" to listOf(1.0, 2.0)))
        assertEquals(listOf(mapOf("time" to "a", "t" to 1.0), mapOf("time" to "b", "t" to 2.0)), rows)
    }

    @Test fun componentCallsBecomeNodes() {
        val v = e("Row(Text(name), Button(\"Go\", on=go))")
        assertTrue(v is NodeValue); assertEquals("Row", v.type); assertEquals(2, v.positional.size)
    }

    @Test fun formatting() {
        assertEquals("1.5K", e("fmt(1500, \"short\")"))
        assertEquals("₹1,234.50", e("money(1234.5, \"₹\")"))
        assertEquals("3.14", e("fmt(3.14159, \"0.00\")"))
        assertEquals("01:05", e("duration(65)"))
        assertEquals("3 items", e("plural(3, \"item\")"))
    }
}
