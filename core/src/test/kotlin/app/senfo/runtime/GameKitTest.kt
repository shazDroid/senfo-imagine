package app.senfo.runtime

import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** Runs generated games in real headless Chromium (skipped when node + playwright are missing). */
class GameKitTest {
    private val catGame = """
        var cat, speed = 160;
        function setup(g) {
          cat = g.add({emoji: "🐱", x: g.w / 2 - 24, y: g.h - 90, size: 48, tag: "cat"});
          g.every(0.6, function (g) { g.add({emoji: g.pick(["🐟", "🐠"]), x: g.rand(10, g.w - 50), y: -40, vy: speed, size: 36, tag: "fish"}); });
          g.every(1.7, function (g) { g.add({emoji: "💣", x: g.rand(10, g.w - 50), y: -40, vy: speed * 1.2, size: 34, tag: "bomb"}); });
        }
        function update(g, dt) {
          cat.x = g.clamp(cat.x + g.tilt.x * 420 * dt, 0, g.w - cat.w);
          if (g.tap.down) cat.x += (g.tap.x - (cat.x + cat.w / 2)) * 0.2;
          var f = g.hits(cat, "fish"); if (f) { g.remove(f); g.addScore(1); g.sound("pop"); }
          var b = g.hits(cat, "bomb"); if (b) { g.remove(b); g.lives--; g.sound("hit"); if (g.lives <= 0) g.over("Out of lives!"); }
          g.all("fish").forEach(function (s) { if (s.y > g.h) { g.remove(s); } });
        }
        function draw(g) { g.text("Catch the fish!", g.w / 2, 60, 20); }
    """.trimIndent()

    private fun nodeReady(): Boolean = runCatching {
        val p = ProcessBuilder("node", "-e", "require('playwright')").redirectErrorStream(true).start()
        p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    @Test fun htmlIsSelfContainedAndGuarded() {
        val html = GameKit.html("function update(g){ while(true){} }\nfunction draw(g){}")
        assertTrue(html.contains("default-src 'none'"))
        assertTrue(html.contains("__t()"), "loops are instrumented")
        assertTrue(html.contains("function draw_("))
        assertFalse(Regex("<script[^>]+src=").containsMatchIn(html))
        val evil = GameKit.html("var x = '</script><script>alert(1)</script>';")
        assertFalse(evil.contains("</script><script>alert(1)"))
    }

    @Test fun gamesRunInChromium() {
        if (!nodeReady()) { println("skipping: node + playwright not available"); return }
        val dir = File("build/games").apply { mkdirs() }
        val pages = mapOf(
            "cat" to catGame,
            "broken" to "function setup(g){ g.add({emoji:'🙂'}) }\nfunction update(g){ nosuchFunction() }",
            "endless" to "function update(g){ var i = 0; while (true) { i++ } }",
            "sneaky" to "function setup(g){ try { fetch('https://example.com/x') } catch(e) {} ; var i = new Image(); i.src = 'https://example.com/p.png' }\nfunction update(g){}",
        ).mapValues { (k, v) -> File(dir, "$k.html").apply { writeText(GameKit.html(v, seed = "#FF5C8A")) } }
        val shots = File(System.getProperty("senfo.shots") ?: "build/shots").apply { mkdirs() }
        val p = ProcessBuilder(listOf("node", "../tools/gamekit-check.mjs") + pages.values.map { it.absolutePath })
            .apply { environment()["SHOT_DIR"] = dir.absolutePath }.redirectErrorStream(false).start()
        assertTrue(p.waitFor(120, TimeUnit.SECONDS), "chromium run timed out")
        val results = p.inputStream.bufferedReader().readLines().filter { it.startsWith("{") }.map { Json.parseToJsonElement(it).jsonObject }
            .associateBy { it["file"]!!.jsonPrimitive.content.substringAfterLast('/').removeSuffix(".html") }
        println(results)
        val cat = results.getValue("cat")
        assertTrue(cat["ok"]!!.jsonPrimitive.boolean, cat.toString())
        assertTrue(cat["frame"]!!.jsonPrimitive.int > 300, "game loop ran")
        assertTrue(cat["sprites"]!!.jsonPrimitive.int >= 1)
        assertTrue(cat["error"] is JsonNull || cat["error"] == null, cat.toString())
        assertTrue(results.getValue("broken")["error"]!!.jsonPrimitive.content.contains("nosuchFunction"))
        assertTrue(results.getValue("endless")["error"]!!.jsonPrimitive.content.contains("too long"), results["endless"].toString())
        assertEquals(0, results.getValue("sneaky")["requests"]!!.jsonArray.size, "network must be blocked")
        File(dir, "cat.png").takeIf { it.exists() }?.copyTo(File(shots, "game-cat.png"), overwrite = true)
    }
}
