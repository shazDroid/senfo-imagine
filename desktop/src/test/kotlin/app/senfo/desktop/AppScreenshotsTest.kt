package app.senfo.desktop

import app.senfo.router.Blueprints
import app.senfo.runtime.*
import app.senfo.sul.Values
import app.senfo.ui.render.SenfoAppView
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

class AppScreenshotsTest {
    private val weatherJson = """{"current":{"temperature_2m":23.4,"apparent_temperature":24.1,"weather_code":2,"wind_speed_10m":9.2,"relative_humidity_2m":61},
      "daily":{"time":["2026-12-01","2026-12-02","2026-12-03","2026-12-04","2026-12-05","2026-12-06","2026-12-07"],"weather_code":[2,1,61,3,0,0,80],
      "temperature_2m_max":[23,25,19,21,26,27,22],"temperature_2m_min":[9,10,8,9,11,12,10]}}"""

    private val fakeHttp = HttpFetcher { url, _, hosts -> require(OkHttpFetcher.hostAllowed(java.net.URI(url).host, hosts)); Values.parseJson(weatherJson) }
    private val host = object : HostBridge {
        override suspend fun request(capability: String, reason: String) = true
        override suspend fun location() = mapOf<String, Any?>("lat" to 27.7172, "lon" to 85.324, "city" to "Kathmandu")
        override fun sensor(name: String, hz: Double, onValue: (Map<String, Any?>) -> Unit): AutoCloseable { onValue(mapOf("x" to 1.2, "y" to -0.4, "z" to 9.7)); return AutoCloseable { } }
    }

    private fun spendsData(): InMemoryDatasets {
        val ds = InMemoryDatasets()
        val month = app.senfo.sul.Builtins.fns["today"]!!(app.senfo.sul.Evaluator(), emptyList(), emptyMap()).toString().take(7)
        listOf("Food" to 4200.0, "Rent" to 15000.0, "Travel" to 1850.0, "Bills" to 3200.0, "Fun" to 2400.0, "Food" to 1300.0, "Travel" to 600.0)
            .forEachIndexed { i, (c, a) -> ds.append("spends", mapOf("date" to "$month-%02d".format(i * 3 + 1), "category" to c, "amount" to a, "note" to "")) }
        return ds
    }

    @Test fun blueprintsRender(): Unit = runBlocking {
        for (b in Blueprints.all) {
            val ds = if (b.name == "spends") spendsData() else InMemoryDatasets()
            val rt = Shots.runtime(b.source, fakeHttp, host, ds)
            val f = Shots.render("app-${b.name}") { Shots.Phone { SenfoAppView(rt) } }
            assertTrue(f.length() > 10_000, "${b.name} rendered almost nothing")
            assertTrue(rt.errors.value.isEmpty(), "${b.name}: ${rt.errors.value}")
        }
        val rt = Shots.runtime(Blueprints.byName("spends")!!.source, fakeHttp, host, spendsData())
        Shots.render("app-spends-dark", dark = true) { Shots.Phone { SenfoAppView(rt) } }
    }

    /** Renders the apps a real model made in the last human-style live run, so a person can look at them. Dev only. */
    @Test fun liveAppsRender(): Unit = runBlocking {
        val dir = java.io.File("../core/build/human-live")
        val files = dir.listFiles { f -> f.name.endsWith(".sul") }?.sortedBy { it.name } ?: return@runBlocking
        for (f in files) {
            val rt = runCatching { Shots.runtime(f.readText(), fakeHttp, host, spendsData()) }.getOrNull() ?: continue
            runCatching { Shots.render("live-" + f.nameWithoutExtension, frames = 40) { Shots.Phone { SenfoAppView(rt) } } }
        }
    }
}
