package app.senfo.harness

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * The editable part of the harness. Everything the system may learn or tune lives here as data
 * (prompt fragments, router keywords, tier choices, limits); the kernel code never changes itself.
 * Packs are content-addressed: [hash] identifies a version and rollback is a pointer flip.
 */
@Serializable
data class HarnessPack(
    val version: String,
    val prompts: Map<String, String>,
    val router: Map<String, List<String>>,
    val tiers: Map<String, String>,
    val limits: Map<String, Int>,
) {
    fun prompt(name: String) = prompts[name] ?: ""
    fun limit(name: String, default: Int) = limits[name] ?: default
    fun tier(intent: String, default: String = "standard") = tiers[intent] ?: default

    val hash: String by lazy { sha256(json.encodeToString(serializer(), this)).take(16) }

    /** Rejects packs that try to grow past the size budget or drop required parts. */
    fun validate(): List<String> = buildList {
        val size = json.encodeToString(serializer(), this@HarnessPack).length
        if (size > 64 * 1024) add("pack is $size bytes, limit 64 KB")
        if (prompt("kernel").isBlank()) add("kernel prompt missing")
        for (k in listOf("edit", "new", "game", "lesson", "combine", "question")) if (router[k].isNullOrEmpty()) add("router.$k missing")
        if (limit("max_repairs", 2) !in 0..3) add("max_repairs must be 0..3")
        if (limit("contracts_max", 12) > 16) add("contracts_max over 16")
        // Packs are data only. They may never ask for permissions or hosts.
        val text = prompts.values.joinToString("\n")
        if (Regex("(?i)ignore (all|previous) (rules|instructions)").containsMatchIn(text)) add("prompt contains an override phrase")
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; prettyPrint = false; encodeDefaults = true }
        fun parse(text: String): HarnessPack = json.decodeFromString(serializer(), text)
        val default: HarnessPack by lazy {
            parse(HarnessPack::class.java.getResourceAsStream("/harness/pack.json")!!.bufferedReader().readText())
        }
        fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Keeps versions by hash and one active pointer. Rollback = point at an older hash.
 * With a [ChangeLog], every install and rollback is a node in the change graph (and survives restarts);
 * without one it keeps a small in-memory history, for tests and tools.
 */
class PackStore(initial: HarnessPack = HarnessPack.default, private val log: ChangeLog? = null) {
    private val versions = LinkedHashMap<String, HarnessPack>()
    var activeHash: String = initial.hash
        private set
    private val history = ArrayDeque<String>()

    init {
        versions[initial.hash] = initial
        log?.let { l ->
            l.seed(ChangeKind.PACK, TARGET, HarnessPack.json.encodeToString(HarnessPack.serializer(), initial))
            l.onApply(ChangeKind.PACK) { _, hash -> point(hash) }
            point(l.head(TARGET))
        }
    }

    /** Moves the active pointer to the pack stored under a change-log blob hash. */
    private fun point(blobHash: String?) {
        val body = log?.blob(blobHash) ?: return
        val p = runCatching { HarnessPack.parse(body) }.getOrNull() ?: return
        if (p.validate().isNotEmpty()) return
        versions[p.hash] = p; activeHash = p.hash
    }

    val active: HarnessPack get() = versions.getValue(activeHash)
    fun all(): List<HarnessPack> = versions.values.toList()

    /** Installs a pack only if it validates and (when given) passes the eval gate. */
    fun install(pack: HarnessPack, gate: (HarnessPack) -> Boolean = { true }, reason: String = "new harness pack ${pack.version}", author: Author = Author.SERVER): Result<String> {
        val problems = pack.validate()
        val id = log?.propose(ChangeKind.PACK, TARGET, HarnessPack.json.encodeToString(HarnessPack.serializer(), pack), reason, author = author)
        if (problems.isNotEmpty()) { id?.let { log!!.reject(it, GateReport(0, 1, problems)) }; return Result.failure(IllegalArgumentException(problems.joinToString("; "))) }
        id?.let { log!!.markTesting(it) }
        if (!gate(pack)) { id?.let { log!!.reject(it, GateReport(0, 1, listOf("eval gate"))) }; return Result.failure(IllegalStateException("pack failed the eval gate")) }
        versions[pack.hash] = pack
        if (id != null) log!!.markLive(id, GateReport(1, 1, listOf("eval gate")))
        else { history.addLast(activeHash); activeHash = pack.hash }
        return Result.success(pack.hash)
    }

    fun rollback(why: String = "rolled back"): Boolean {
        if (log != null) {
            val last = log.latestLive(TARGET) ?: return false
            return log.revert(last.id, why).isSuccess
        }
        val prev = history.removeLastOrNull() ?: return false
        activeHash = prev
        return true
    }

    companion object { const val TARGET = "harness.pack" }
}
