package app.senfo.plugins

import app.senfo.agent.ModelClient
import app.senfo.agent.ModelEvent
import app.senfo.agent.ModelRequest
import app.senfo.agent.Msg
import app.senfo.agent.SystemBlock
import kotlinx.coroutines.flow.collect

/** Writes plugins with the model. The rules are cached; only the request, blueprint and feedback vary. */
class ModelPluginWriter(private val model: ModelClient, private val tier: String = "standard", private val rules: String = RULES) : PluginWriter {
    var lastTokens = 0
        private set

    override suspend fun write(request: String, context: String, feedback: List<String>): String {
        val user = buildString {
            appendLine("REQUEST: $request")
            appendLine(context)
            if (feedback.isNotEmpty()) { appendLine("YOUR LAST TRY FAILED. Fix exactly these:"); feedback.take(8).forEach { appendLine("- $it") } }
        }
        val out = StringBuilder()
        model.stream(ModelRequest(tier, listOf(SystemBlock(rules, cache = true)), listOf(Msg("user", user)), maxTokens = 3000)).collect { ev ->
            when (ev) { is ModelEvent.Delta -> out.append(ev.text); is ModelEvent.Done -> lastTokens = ev.usage.total; else -> {} }
        }
        return out.toString()
    }

    companion object {
        val RULES = """
            You write capability plugins for Senfo, an app that upgrades itself. Output ONE JSON object, nothing else:
            {"id":"kebab-id","version":1,"title":"…","summary":"one line","actions":["fnName"],"bridge":["speech.say"],"permissions":["mic"],
             "triggers":["words that should use this plugin"],"tests":[{"call":"fnName","args":[…],"bridge":["speech.say"],"returns":…}],"source":"JS"}
            Source rules:
            - Plain ES5 functions. Each action is `function name(a, b) { … }`. Return plain JSON values.
            - The only way to touch the phone is bridge.call("name", {args}, "callbackFn"). The name must be a string literal from the
              BRIDGE list and also appear in "bridge". Results arrive by calling callbackFn(result) later; never wait for them.
            - `state` is this plugin's private JSON object and persists between calls. No network, files, eval, timers or globals.
            - Declare every permission the bridge list shows for the calls you use.
            - 2 to 6 tests. Each names the action, its args, the bridge calls it must queue in order, and the return value when it matters.
            - Reuse: if an INSTALLED PLUGIN already does this, keep its id and bump version instead of writing a new one.
            - If the ability is started by asking (like "talk to me"), export start(request). If it should react to Senfo's
              results (a voice reading answers aloud), export reply(text). If it can say or do one thing on demand
              ("say hello", "read this out"), export say(text). Senfo calls these by name.
            - Keep it small: under 120 lines of JS.
        """.trimIndent()
    }
}
