package app.senfo.desktop

import app.senfo.ui.render.SenfoAppView
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/** Drawing, motion and presentation components: render and run without errors. */
class CreativeScreenshotsTest {
    val orbit = """
        app "Neon orbit" icon="🪐" color=#7C4DFF
        root = Column(hero, art, Text("Tap the canvas to move the sun", style="caption", align="center"), gap=12)
        hero = Hero("Neon orbit", sub="Drawn live, 60 fps", icon="🪐", tone="dark")
        art = Draw(flat([rings, dots, [{s:"circle", x:tx, y:ty, r:22, fill:"#FFD166", glow:true}, {s:"star", x:w-40, y:40, r:16, fill:"#FFFFFF", alpha:0.8, rot:t*40}]]), h=380, animate=true, bg="#0B0B1A")
        rings = map(range(1, 4), k => {s:"circle", x:tx, y:ty, r:k*48, stroke:hsl(260+k*20,90,70,0.35), width:1.5})
        dots = map(range(36), i => {s:"circle", x:tx+cos(t*(0.5+(i%3)*0.3)+i*pi/18)*(48+(i%3)*48), y:ty+sin(t*(0.5+(i%3)*0.3)+i*pi/18)*(48+(i%3)*48), r:3+(i%3)*2, fill:hsl(180+i*5,95,62), glow:true})
    """.trimIndent()

    val art = """
        app "Generative art" icon="🎨" color=#FF5C8A
        root = Column(Draw(flat([waves, petals]), h=420, bg="#FFF4EC"), Row(Button("New seed", on=set(seed, seed+1), icon="🎲"), Button("Save", style="tonal", icon="💾"), gap=8), gap=12)
        state seed = 3
        waves = map(range(7), k => {s:"path", pts:map(range(0, 42), j => [j*w/40, h*0.62+k*22+sin(j*0.45+k+seed)*18]), stroke:hsl(330+k*12,85,60+k*3), width:3, smooth:true})
        petals = map(range(12), i => {s:"poly", pts:[[w/2, h*0.34], [w/2+cos(i*pi/6-0.2)*120, h*0.34+sin(i*pi/6-0.2)*120], [w/2+cos(i*pi/6+0.2)*120, h*0.34+sin(i*pi/6+0.2)*120]], fill:hsl(i*30+seed*20,85,65,0.75)})
    """.trimIndent()

    val deck = """
        app "Launch deck" icon="🚀" color=#6C4DFF
        root = Column(Slides([{title:"Senfo Imagine", sub:"Apps that build themselves", art:"🚀", layout:"title"}, {title:"Why now", bullets:["Phones are our computers", "AI can design in seconds", "Everyone wants their own tools"], art:"⚡"}, {layout:"big", title:"Speed", stat:"3.2s", sub:"from idea to working app"}, {layout:"quote", quote:"It felt like the app read my mind.", sub:"First tester"}], motion="zoom"))
    """.trimIndent()

    val icons = """
        app "Daily" icon="sparkles" color=#0E9F6E font=grotesk
        root = Column(Hero("Good morning", sub="Line icons, 1,500 of them", icon="sun"), Grid(Stat("Steps", "8,240", icon="footprints"), Stat("Water", "1.6 L", icon="droplet"), Stat("Spent", "₹420", icon="wallet"), Stat("Focus", "2h 10m", icon="timer"), cols=2), Card(Row(Icon("dumbbell"), Icon("heart-pulse"), Icon("flame"), Icon("coffee"), Icon("book-open"), Icon("music"), Icon("camera"), gap=14)), Rating(bind=r, icon="heart"), Row(Button("Start", icon="play"), Button("Share", style="tonal", icon="share"), gap=8), gap=12)
        state r = 3
    """.trimIndent()

    @Test fun morph(): Unit = runBlocking {
        val rt = Shots.runtime(app.senfo.router.Blueprints.byName("habits")!!.source)
        for ((name, p) in listOf("morph-1" to 0.25f, "morph-2" to 0.55f)) {
            Shots.render(name, frames = 40) { Shots.Phone { app.senfo.ui.render.MorphReveal("k", fixedProgress = p) { SenfoAppView(rt) } } }
        }
    }

    @Test fun creative(): Unit = runBlocking {
        for ((name, src) in listOf("icons" to icons, "draw-orbit" to orbit, "draw-art" to art, "slides" to deck)) {
            val rt = Shots.runtime(src)
            val f = Shots.render("app-$name", frames = 120) { Shots.Phone { SenfoAppView(rt) } }
            assertTrue(f.length() > 10_000, "$name rendered almost nothing")
            assertTrue(rt.errors.value.isEmpty(), "$name: ${rt.errors.value}")
        }
    }
}
