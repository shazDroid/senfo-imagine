package app.senfo.runtime

/**
 * Builds the self-contained HTML page a generated game runs in. The game script is
 * loop-guarded like app logic, the page has a strict CSP (no network, no remote code),
 * and the only way out is the SenfoHost bridge (score, haptic, game over).
 */
object GameKit {
    val engine: String by lazy { GameKit::class.java.getResourceAsStream("/gamekit/senfo-game.js")!!.bufferedReader().readText() }

    fun html(script: String, bg: String = "#F6F4F0", ink: String = "#15171C", seed: String = "#6C5CE7"): String {
        // The user's draw(g) is renamed so the engine's own draw() does not clash.
        val game = JsGuard.instrument(script).replace(Regex("\\bfunction\\s+draw\\s*\\("), "function draw_(")
        val guard = "var __ticks=0;function __t(){if(++__ticks>5000000){__ticks=0;throw new Error('Game loop took too long')}return true}"
        fun safe(s: String) = s.replace("</script", "<\\/script")
        return """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; media-src data:">
<style>html,body{margin:0;height:100%;overflow:hidden;background:$bg;touch-action:none;-webkit-user-select:none;user-select:none}canvas{display:block}</style>
</head><body><canvas id="c"></canvas>
<script>window.SENFO_THEME={bg:${q(bg)},ink:${q(ink)},seed:${q(seed)}};$guard</script>
<script>${safe(game)}</script>
<script>${safe(engine)}</script>
</body></html>"""
    }

    private fun q(s: String) = "\"" + s.filter { it.isLetterOrDigit() || it == '#' } + "\""
}
