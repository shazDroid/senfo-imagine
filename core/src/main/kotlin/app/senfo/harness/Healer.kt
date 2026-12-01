package app.senfo.harness

/**
 * The repair ladder, cheapest first. Most failures heal with zero tokens; the model is the fourth rung.
 *
 *  1. Wait and retry (0 tokens): transient network or proxy errors.
 *  2. Deterministic fix (0 tokens): a saved repair pattern for this failure signature, or a circuit breaker.
 *  3. Roll back (0 tokens): undo the newest live change the change graph blames, then verify.
 *  4. Model repair (budgeted): the caller's repair writes a fix as a new change through the full pipeline.
 *  5. Safe mode: hand over to the rescue harness and tell the user in one line.
 *
 * A heal only counts after [verify] passes, so a quiet failure is not mistaken for a fix.
 */
class Healer(
    private val changes: ChangeLog,
    private val verify: suspend (component: String) -> Boolean,
    private val patterns: Map<String, suspend () -> Boolean> = emptyMap(),
    private val modelRepair: (suspend (incidentId: String, component: String, error: String) -> Boolean)? = null,
    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    /** Learned repairs: the same failure healed the same way twice is applied first next time, for free. */
    private val library: PatternLibrary? = null,
) {
    enum class Step { RETRY, PATTERN, ROLLBACK, MODEL, SAFE_MODE }
    data class Outcome(val healed: Boolean, val step: Step, val incidentId: String, val tokens: Int = 0, val note: String = "")

    suspend fun heal(component: String, error: Throwable, retry: (suspend () -> Boolean)? = null): Outcome {
        val type = error::class.simpleName ?: "Error"
        val inc = changes.incident(component, type, error.stackTrace.firstOrNull()?.let { "${it.className}.${it.methodName}" } ?: "")
        val sig = changes.incidents().firstOrNull { it.id == inc }?.signature
        val learned = sig?.let { library?.existing(PatternLibrary.Kind.REPAIR, it) }
        if (learned?.body == Step.ROLLBACK.name) {
            val out = rollback(component, inc)
            library!!.record(learned.id, out != null)
            if (out != null) return out.copy(step = Step.PATTERN, note = "applied a known fix: undo the change that caused it")
        }

        // 1. transient: back off for up to ~10 s in total
        if (retry != null && transient(error)) {
            for (wait in listOf(500L, 1500L, 3000L, 5000L)) {
                sleep(wait)
                if (runCatching { retry() }.getOrDefault(false)) return Outcome(true, Step.RETRY, inc, note = "it was a hiccup; retried")
            }
        }
        // 2. a repair pattern learned from earlier heals of this exact failure
        sig?.let { patterns[it] }?.let { fix -> if (runCatching { fix() }.getOrDefault(false) && verify(component)) return Outcome(true, Step.PATTERN, inc, note = "applied a known fix") }

        // 3. roll back what the change graph blames, newest first, until the check passes
        rollback(component, inc)?.let { out -> sig?.let { library?.observe(PatternLibrary.Kind.REPAIR, it, Step.ROLLBACK.name, inc) }; return out }
        // 4. model repair, which goes through the same pipeline as any other change
        modelRepair?.let { repair ->
            if (runCatching { repair(inc, component, error.message ?: type) }.getOrDefault(false) && verify(component))
                return Outcome(true, Step.MODEL, inc, note = "wrote and tested a fix")
        }
        // 5. give up safely
        return Outcome(false, Step.SAFE_MODE, inc, note = "switched to safe mode")
    }

    private suspend fun rollback(component: String, inc: String): Outcome? {
        for (suspect in changes.suspects(inc)) {
            val row = changes.get(suspect) ?: continue
            if (row.status != ChangeStatus.LIVE) continue
            val rid = changes.revert(suspect, "it broke ${component.substringAfter(':')}", Author.HEALER).getOrNull() ?: continue
            if (verify(component)) { changes.heal(inc, rid); return Outcome(true, Step.ROLLBACK, inc, note = "undid the change that caused it") }
        }
        return null
    }

    private fun transient(e: Throwable): Boolean {
        val n = e::class.simpleName ?: ""
        return e is java.io.IOException || "Timeout" in n || (e.message ?: "").contains(Regex("(?i)timed? ?out|connection reset|503|502|overloaded"))
    }
}
