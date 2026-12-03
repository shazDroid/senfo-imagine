package app.senfo.desktop

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/** The same app in every skin: "turn it into Windows 11" is one changed line. */
class SkinScreenshotsTest {
    private fun app(skin: String) = """
        app "Fitness" icon="🏃" color=#FF5C8A skin="$skin"
        state range = "Week"
        state steps = 7420
        state log = [{day:"Mon", km:3.2}, {day:"Tue", km:5.1}, {day:"Wed", km:2.4}, {day:"Thu", km:6.0}, {day:"Fri", km:4.4}]
        root = Column(Hero(fmt(steps, ",") + " steps", sub="Today, 74% of goal", icon="🏃"), Chips(["Day","Week","Month"], bind=range), Grid(Stat("Distance", "21.1 km", icon="📍"), Stat("Calories", "1,240", icon="🔥"), cols=2), Card(Chart(log, type="bar", x="day", y="km"), title="This week"), Row(Button("Start run", icon="▶️", on=set(steps, steps+1)), Button("History", style="tonal"), gap=8), gap=14)
    """.trimIndent()

    @Test fun skins(): Unit = runBlocking {
        for (skin in listOf("fluent", "ios", "neon", "glass", "brutal", "paper", "terminal", "kids")) {
            val rt = Shots.runtime(app(skin))
            val f = Shots.render("skin-$skin", frames = 40) { Shots.App(rt) }
            assertTrue(f.length() > 10_000, skin)
            assertTrue(rt.errors.value.isEmpty(), "$skin: ${rt.errors.value}")
        }
    }
}
