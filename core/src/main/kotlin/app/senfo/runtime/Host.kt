package app.senfo.runtime

/** Everything a generated app can ask of the phone. The kernel implements it; apps never touch Android APIs. */
interface HostBridge {
    fun toast(message: String) {}
    fun haptic(kind: String = "tick") {}
    fun openUrl(url: String) {}
    fun copy(text: String) {}
    fun share(text: String) {}
    fun speak(text: String) {}
    /** A follow-up request from inside an app ("ask Senfo"), e.g. a button that says "make it harder". */
    fun ask(prompt: String) {}
    /** A local notification after [delaySeconds]; with [everySeconds] > 0 it repeats (and survives a reboot). */
    fun notify(title: String, text: String, delaySeconds: Long = 0, everySeconds: Long = 0) {}
    /** Stops a repeating notification started with the same title. */
    fun stopNotify(title: String) {}
    /** Ask the user for a capability (location, camera, sensor:x, http:host, key:name). Returns true if granted. */
    suspend fun request(capability: String, reason: String): Boolean = false
    suspend fun location(): Map<String, Any?>? = null
    /** Start streaming a sensor; returns a handle to stop it, or null if the sensor is missing. */
    fun sensor(name: String, hz: Double, onValue: (Map<String, Any?>) -> Unit): AutoCloseable? = null
    suspend fun pickText(mime: String = "text/*"): String? = null
    /** Listen once and return what the user said, or null (no mic, denied, silence). */
    suspend fun listen(prompt: String? = null, lang: String? = null): String? = null
}

object NoHost : HostBridge

/** Per-user tables of rows ("spends", "runs"), shared across apps: this is how apps combine. */
interface DatasetStore {
    fun rows(name: String): List<Map<String, Any?>>
    fun append(name: String, row: Map<String, Any?>): Map<String, Any?>
    fun update(name: String, id: String, row: Map<String, Any?>)
    fun delete(name: String, id: String)
    fun clear(name: String)
    fun names(): List<String>
}

class InMemoryDatasets : DatasetStore {
    private val tables = LinkedHashMap<String, MutableList<Map<String, Any?>>>()
    private var seq = 0
    override fun rows(name: String) = tables[name]?.toList() ?: emptyList()
    override fun append(name: String, row: Map<String, Any?>): Map<String, Any?> {
        val r = LinkedHashMap(row); if (r["id"] == null) r["id"] = "r${++seq}"; if (r["ts"] == null) r["ts"] = System.currentTimeMillis().toDouble()
        tables.getOrPut(name) { mutableListOf() } += r; return r
    }
    override fun update(name: String, id: String, row: Map<String, Any?>) {
        tables[name]?.replaceAll { if (it["id"] == id) LinkedHashMap(it).apply { putAll(row); put("id", id) } else it }
    }
    override fun delete(name: String, id: String) { tables[name]?.removeAll { it["id"] == id } }
    override fun clear(name: String) { tables.remove(name) }
    override fun names() = tables.keys.toList()
}

/** Reads another app's output port, e.g. port("Spends.txns"). */
fun interface PortResolver { fun read(ref: String): Any? }

/** Resolves secret placeholders (`key("openweather")`) into real keys, natively, at request time. */
fun interface SecretResolver { fun secret(name: String): String? }

const val KEY_TOKEN_START = "⟦key:"
const val KEY_TOKEN_END = "⟧"
