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

/** Keeps versions by hash and one active pointer. Rollback = point at an older hash. */
class PackStore(initial: HarnessPack = HarnessPack.default) {
    private val versions = LinkedHashMap<String, HarnessPack>()
    var activeHash: String = initial.hash
        private set
    private val history = ArrayDeque<String>()

    init { versions[initial.hash] = initial }

    val active: HarnessPack get() = versions.getValue(activeHash)
    fun all(): List<HarnessPack> = versions.values.toList()

    /** Installs a pack only if it validates and (when given) passes the eval gate. */
    fun install(pack: HarnessPack, gate: (HarnessPack) -> Boolean = { true }): Result<String> {
        val problems = pack.validate()
        if (problems.isNotEmpty()) return Result.failure(IllegalArgumentException(problems.joinToString("; ")))
        if (!gate(pack)) return Result.failure(IllegalStateException("pack failed the eval gate"))
        versions[pack.hash] = pack
        history.addLast(activeHash)
        activeHash = pack.hash
        return Result.success(pack.hash)
    }

    fun rollback(): Boolean {
        val prev = history.removeLastOrNull() ?: return false
        activeHash = prev
        return true
    }
}
