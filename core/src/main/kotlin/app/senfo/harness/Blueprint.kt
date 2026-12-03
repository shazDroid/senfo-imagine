package app.senfo.harness

import app.senfo.agent.Tokens
import app.senfo.plugins.Bridge
import app.senfo.plugins.PluginPipeline

/**
 * Senfo's map of its own machinery, in three layers so it costs almost nothing until needed:
 *  1. [index]: one line per part (about 300 tokens), sent with every self-upgrade request.
 *  2. [card]: about 150 tokens for one part: contract, what it uses, its last changes and open incidents.
 *  3. [source]: the actual JS or JSON, only for parts Senfo may change (plugins, pack prompts).
 *
 * Kernel parts are listed so Senfo knows they exist, but marked fixed: it can read about them, never edit them.
 */
class Blueprint(private val changes: ChangeLog, private val plugins: PluginPipeline?, private val pack: () -> HarnessPack) {
    data class Part(val id: String, val what: String, val mutable: Boolean)

    /** Kernel modules and their one-line contracts. Changing these needs an app release, not a plugin. */
    val kernel = listOf(
        Part("kernel:router", "picks intent, tier and blueprint for a request with no model call", false),
        Part("kernel:agent", "streams a SUL app from the model, lints, repairs at most twice", false),
        Part("kernel:runtime", "runs SUL apps: state, actions, data, sandboxed JS", false),
        Part("kernel:sandbox", "QuickJS with memory, time and loop limits; no network or files", false),
        Part("kernel:memory", "events, app graph, facts, lessons in one SQLite file", false),
        Part("kernel:changes", "change graph, blame, Undo", false),
        Part("kernel:rescue", "boot watchdog, safe mode, bisection, database copies", false),
    )

    fun index(): String = buildString {
        appendLine("SELF (fixed parts are read-only):")
        kernel.forEach { appendLine("${it.id} fixed: ${it.what}") }
        appendLine("pack:${pack().version} editable: prompts ${pack().prompts.keys.joinToString(",")}")
        plugins?.allInstalled()?.forEach { appendLine(it.line(health(it.id))) }
        appendLine("bridge: ${Bridge.catalog.joinToString(",") { it.name }}")
    }.trimEnd()

    /** Layer 2: one part in detail. */
    fun card(part: String): String {
        val id = part.removePrefix("plugin:")
        plugins?.allInstalled()?.firstOrNull { it.id == id }?.let { p ->
            return buildString {
                appendLine("plugin:${p.id}@${p.version} ${p.title}: ${p.summary}")
                appendLine("actions ${p.actions.joinToString()} | bridge ${p.bridge.joinToString()} | permissions ${p.permissions.joinToString().ifBlank { "none" }}")
                appendLine("tests ${p.tests.size}: " + p.tests.joinToString("; ") { t -> t.call + (t.bridge?.let { " → $it" } ?: "") })
                append(changes.digest("plugin:${p.id}", 90))
            }.trimEnd()
        }
        Bridge.get(part.removePrefix("bridge."))?.let { return it.line() + " — " + it.doc + " (limit ${it.perMinute}/min)" }
        kernel.firstOrNull { it.id == part }?.let { return "${it.id}: ${it.what}. Fixed: changing it needs an app release." }
        if (part.startsWith("pack")) return "harness pack ${pack().version}: " + pack().prompts.map { (k, v) -> "$k ${Tokens.estimate(v)} tokens" }.joinToString(", ") + "\n" + changes.digest(PackStore.TARGET, 80)
        return "no part named $part"
    }

    /** Layer 3: editable source. Kernel source is never offered, which also stops plans Senfo cannot carry out. */
    fun source(part: String): String? {
        val id = part.removePrefix("plugin:")
        plugins?.allInstalled()?.firstOrNull { it.id == id }?.let { return it.toJson() }
        if (part.startsWith("pack:")) return pack().prompts[part.removePrefix("pack:")]
        return null
    }

    /** What the plugin writer sees: the index, plus cards and source for plugins this request might mean. */
    fun forUpgrade(request: String): String = buildString {
        appendLine(index())
        val words = request.lowercase().split(Regex("\\W+")).filter { it.length > 2 }.toSet()
        plugins?.allInstalled()?.filter { p -> p.triggers.any { t -> t.lowercase().split(' ').any { it in words } } || p.id in words }?.take(2)?.forEach { p ->
            appendLine(); appendLine(card("plugin:${p.id}")); appendLine("SOURCE (update this one, keep the id, bump the version):"); appendLine(p.toJson())
        }
        appendLine(); appendLine("BRIDGE:"); append(Bridge.index())
    }.trimEnd()

    private fun health(id: String): String {
        val open = changes.incidents(true).count { it.component.startsWith("plugin:$id") }
        return if (open == 0) "ok" else "$open open incidents"
    }
}
