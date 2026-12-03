package app.senfo.plugins

import app.senfo.sul.Values

/** One check a plugin ships with. The pipeline runs every one in the sandbox before the plugin can go live. */
data class PluginTest(
    val call: String,
    val args: List<Any?> = emptyList(),
    /** Bridge calls the action must queue, in order (names only), e.g. ["speech.say"]. */
    val bridge: List<String>? = null,
    /** Expected return value, compared as JSON. */
    val returns: Any? = NO_VALUE,
    val state: Map<String, Any?> = emptyMap(),
) {
    companion object { val NO_VALUE = Any() }
}

/**
 * A capability plugin Senfo writes for itself: sandboxed JS plus a manifest of what it touches.
 * Plugins never get raw Android APIs; they call `bridge.call(name, args, callback?)` and the kernel runs
 * each call after checking the manifest, the user's permission and the rate limit.
 */
data class PluginManifest(
    val id: String,
    val version: Int,
    val title: String,
    val summary: String,
    /** Functions apps and Senfo may call, e.g. ["say", "listen"]. */
    val actions: List<String>,
    val bridge: List<String>,
    val permissions: List<String>,
    /** Words that should route a request to this plugin ("talk", "voice", "read aloud"). */
    val triggers: List<String>,
    val tests: List<PluginTest>,
    val source: String,
) {
    fun toJson(): String = Values.toJson(mapOf(
        "id" to id, "version" to version.toDouble(), "title" to title, "summary" to summary, "actions" to actions, "bridge" to bridge,
        "permissions" to permissions, "triggers" to triggers, "source" to source,
        "tests" to tests.map { t -> buildMap<String, Any?> {
            put("call", t.call); put("args", t.args); t.bridge?.let { put("bridge", it) }
            if (t.returns !== PluginTest.NO_VALUE) put("returns", t.returns)
            if (t.state.isNotEmpty()) put("state", t.state)
        } },
    )).toString()

    /** One line for the self-blueprint index. */
    fun line(health: String = "") = "plugin $id@$version ${actions.joinToString(",")} uses ${bridge.joinToString(",")}" + (if (health.isBlank()) "" else " $health")

    companion object {
        /** Parses a manifest; tolerant of code fences and prose around the JSON, since models write it. */
        fun parse(text: String): PluginManifest {
            val start = text.indexOf('{'); val end = text.lastIndexOf('}')
            require(start >= 0 && end > start) { "no JSON object found" }
            val m = Values.parseJson(text.substring(start, end + 1)) as? Map<*, *> ?: error("manifest is not an object")
            fun strs(k: String) = (m[k] as? List<*>)?.map { Values.str(it) } ?: emptyList()
            @Suppress("UNCHECKED_CAST")
            val tests = (m["tests"] as? List<*>)?.mapNotNull { it as? Map<*, *> }?.map { t ->
                PluginTest(Values.str(t["call"]), (t["args"] as? List<Any?>) ?: listOfNotNull(t["args"]),
                    (t["bridge"] as? List<*>)?.map { Values.str(it) }, if (t.containsKey("returns")) t["returns"] else PluginTest.NO_VALUE,
                    (t["state"] as? Map<String, Any?>) ?: emptyMap())
            } ?: emptyList()
            return PluginManifest(Values.str(m["id"]).trim(), Values.num(m["version"] ?: 1).toInt(), Values.str(m["title"] ?: m["id"]),
                Values.str(m["summary"] ?: ""), strs("actions"), strs("bridge"), strs("permissions"), strs("triggers"), tests, Values.str(m["source"]))
        }
    }
}
