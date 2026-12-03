package app.senfo.plugins

import app.senfo.agent.ModelClient
import app.senfo.agent.ModelEvent
import app.senfo.agent.ModelRequest
import app.senfo.agent.Msg
import app.senfo.agent.SystemBlock

/**
 * Helpers think and check; they never write. One writer per plugin keeps decisions consistent, and a
 * reviewer with a clean context catches what the writer is blind to. Hard caps keep the bill sane.
 */
class HelperBudget(private val maxHelpers: Int = 3, private val maxTokens: Int = 3 * 3000) {
    private var helpers = 0
    var tokens = 0
        private set
    /** True if one more helper may run. Helpers never spawn helpers, so there is no depth to track. */
    fun take(): Boolean = (helpers < maxHelpers && tokens < maxTokens).also { if (it) helpers++ }
    fun spend(t: Int) { tokens += t }
}

/** Returns blocking problems only; an empty list means the plugin may go live. */
fun interface PluginReviewer {
    suspend fun review(plugin: PluginManifest, request: String): List<String>
}

/** A reviewer on a different tier from the writer, with a clean context: it sees only the request and the plugin. */
class ModelPluginReviewer(private val model: ModelClient, private val tier: String = "fast", private val budget: HelperBudget = HelperBudget()) : PluginReviewer {
    override suspend fun review(plugin: PluginManifest, request: String): List<String> {
        if (!budget.take()) return emptyList()
        val out = StringBuilder()
        model.stream(ModelRequest(tier, listOf(SystemBlock(RULES, cache = true)),
            listOf(Msg("user", "REQUEST: $request\nPLUGIN:\n${plugin.toJson()}")), maxTokens = 400)).collect { ev ->
            when (ev) { is ModelEvent.Delta -> out.append(ev.text); is ModelEvent.Done -> budget.spend(ev.usage.total); else -> {} }
        }
        return out.lines().map { it.trim() }.filter { it.startsWith("BLOCK:") }.map { it.removePrefix("BLOCK:").trim() }.take(5)
    }

    companion object {
        val RULES = """
            You review a capability plugin Senfo wrote for itself. Its tests already passed. Look only for problems that matter:
            it does not do what the request asked; it would annoy or surprise the user (speaks or notifies in a loop, asks for
            more than it needs); it keeps data it should not; its tests do not check the main behaviour.
            Reply with OK, or one line per blocking problem starting with BLOCK: and saying exactly what to change. No other text.
        """.trimIndent()
    }
}
