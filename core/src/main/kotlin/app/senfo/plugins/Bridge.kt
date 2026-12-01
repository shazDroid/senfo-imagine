package app.senfo.plugins

import app.senfo.runtime.HostBridge
import app.senfo.sul.Values

/**
 * One native power a plugin may use. The bridge is wide on purpose: Senfo writes plugins against it
 * instead of compiling new Kotlin. [permission] null means no prompt; anything else needs the user's OK
 * once, through the pipeline. [perMinute] is a hard rate limit the kernel enforces.
 */
data class BridgeFn(val name: String, val args: String, val permission: String?, val cost: String, val perMinute: Int, val doc: String) {
    /** One index line for the self-blueprint, about 15 tokens. */
    fun line() = "bridge.$name($args) perm=${permission ?: "none"} cost=$cost"
}

object Bridge {
    val catalog: List<BridgeFn> = listOf(
        BridgeFn("speech.say", "text, rate?, pitch?", null, "low", 30, "speak text aloud (text to speech)"),
        BridgeFn("speech.stop", "", null, "low", 60, "stop speaking"),
        BridgeFn("speech.listen", "prompt?, lang?", "mic", "low", 12, "listen once and return what the user said (speech to text); result goes to the callback"),
        BridgeFn("ui.toast", "text", null, "low", 30, "short message at the bottom of the screen"),
        BridgeFn("ui.haptic", "kind?", null, "low", 120, "vibration: tick, success, warn"),
        BridgeFn("ui.ask", "text", null, "medium", 6, "send a follow-up request to Senfo, as if the user typed it"),
        BridgeFn("notify", "title, text, after?", "notifications", "low", 10, "local notification, optionally after N seconds"),
        BridgeFn("clipboard.copy", "text", null, "low", 20, "copy text"),
        BridgeFn("share", "text", null, "low", 10, "open the share sheet"),
        BridgeFn("open", "url", null, "low", 10, "open an https, tel, mailto or geo link"),
        BridgeFn("location.get", "", "location", "low", 6, "current place {lat, lon, city}; result goes to the callback"),
        BridgeFn("store.append", "dataset, row", null, "low", 60, "add a row to a shared dataset (apps read it with store())"),
        BridgeFn("store.read", "dataset", null, "low", 60, "rows of a dataset; result goes to the callback"),
    )
    private val byName = catalog.associateBy { it.name }
    fun get(name: String) = byName[name]

    /** The bridge part of the blueprint index. */
    fun index(): String = catalog.joinToString("\n") { it.line() }
}

/**
 * Runs one bridge call on the phone. The kernel calls this only after checking the plugin declared the
 * call, the user granted its permission, and the rate limit allows it.
 */
fun interface BridgeExecutor {
    suspend fun call(name: String, args: Map<String, Any?>): Any?
}

/** Default executor on top of the existing host bridge, so every platform gets the plugin bridge for free. */
class HostBridgeExecutor(private val host: HostBridge, private val store: app.senfo.runtime.DatasetStore? = null) : BridgeExecutor {
    override suspend fun call(name: String, args: Map<String, Any?>): Any? {
        fun s(k: String) = Values.str(args[k])
        return when (name) {
            "speech.say" -> host.speak(s("text"))
            "speech.stop" -> host.speak("")
            "speech.listen" -> host.listen(args["prompt"]?.let { Values.str(it) }, args["lang"]?.let { Values.str(it) })
            "ui.toast" -> host.toast(s("text"))
            "ui.haptic" -> host.haptic(args["kind"]?.let { Values.str(it) } ?: "tick")
            "ui.ask" -> host.ask(s("text"))
            "notify" -> host.notify(s("title"), s("text"), Values.num(args["after"] ?: 0).toLong(), Values.num(args["every"] ?: 0).toLong())
            "clipboard.copy" -> host.copy(s("text"))
            "share" -> host.share(s("text"))
            "open" -> s("url").let { u -> if (Regex("^(https://|tel:|mailto:|geo:)").containsMatchIn(u)) host.openUrl(u) else throw IllegalArgumentException("can only open https links") }
            "location.get" -> host.location()
            "store.append" -> (args["row"] as? Map<*, *>)?.let { r -> store?.append(s("dataset"), r.entries.associate { it.key.toString() to Values.normalize(it.value) }) }
            "store.read" -> store?.rows(s("dataset"))
            else -> throw IllegalArgumentException("no bridge call $name")
        }
    }
}
