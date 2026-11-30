package app.senfo.agent

import app.senfo.harness.HarnessPack
import app.senfo.sul.Builtins
import app.senfo.sul.Program
import app.senfo.sul.SulPrinter

/** A lesson the harness learned for this user (see harness/Lessons.kt). */
data class ActiveLesson(val id: String, val text: String)

/** What memory gives the prompt. Implemented by the on-device memory graph. */
interface MemoryContext {
    /** One fact per line, capped (800 tokens by default). */
    fun capsule(query: String, maxTokens: Int): String = ""
    /** Lessons matching this request, capped (300 tokens by default). */
    fun lessons(query: String, intent: Intent, maxTokens: Int): List<ActiveLesson> = emptyList()
    /** Signatures of saved apps referenced by a combine. */
    fun appSource(id: String): String? = null
}

object NoMemory : MemoryContext

/** The pieces of a prompt with their token counts, so every request is measurable. */
data class PromptParts(val request: ModelRequest, val parts: Map<String, Int>, val lessonIds: List<String>)

/**
 * Builds prompts from cached parts first (kernel + grammar, identical every call so the
 * provider caches them) and small per-request parts after (contracts, capsule, lessons, task).
 */
class PromptBuilder(private val pack: () -> HarnessPack = { HarnessPack.default }) {

    fun build(text: String, route: Route, open: Program?, memory: MemoryContext = NoMemory, maxTokens: Int? = null): PromptParts {
        val p = pack()
        val parts = LinkedHashMap<String, Int>()
        val kernel = p.prompt("kernel") + "\n\nBUILTIN FUNCTIONS\n" + Builtins.docs.trimIndent()
        parts["kernel"] = Tokens.estimate(kernel)

        val dyn = StringBuilder()
        dyn.appendLine("COMPONENTS (only these):")
        route.contracts.forEach { dyn.appendLine(it.line()) }
        parts["contracts"] = Tokens.estimate(dyn.toString())
        when (route.intent) {
            Intent.GAME -> p.prompt("game")
            Intent.LESSON -> p.prompt("lesson")
            Intent.COMBINE -> p.prompt("combine")
            Intent.QUESTION -> p.prompt("question")
            else -> ""
        }.takeIf { it.isNotBlank() }?.let { dyn.appendLine().appendLine(it); parts["skill"] = Tokens.estimate(it) }

        val capsule = memory.capsule(text, p.limit("capsule_tokens", 800)).let { capTokens(it, p.limit("capsule_tokens", 800)) }
        if (capsule.isNotBlank()) { dyn.appendLine().appendLine("MEMORY").appendLine(capsule); parts["capsule"] = Tokens.estimate(capsule) }

        val lessons = memory.lessons(text, route.intent, p.limit("lessons_tokens", 300))
        val budget = p.limit("lessons_tokens", 300)
        val usedLessons = ArrayList<ActiveLesson>()
        for (l in lessons) {
            val next = (usedLessons + l).joinToString("\n") { "- " + it.text }
            if (Tokens.estimate(next) > budget) break
            usedLessons += l
        }
        if (usedLessons.isNotEmpty()) {
            val s = usedLessons.joinToString("\n") { "- " + it.text }
            dyn.appendLine().appendLine("LEARNED FOR THIS USER").appendLine(s)
            parts["lessons"] = Tokens.estimate(s)
        }

        val user = StringBuilder()
        when {
            route.intent == Intent.EDIT && open != null -> {
                val src = SulPrinter.print(open)
                user.appendLine("CURRENT APP").appendLine(src).appendLine().append("EDIT: ").append(text.trim())
                parts["app"] = Tokens.estimate(src)
            }
            route.blueprint != null && route.intent != Intent.INSTANT -> {
                user.appendLine("START FROM THIS APP (output only changed/new lines)").appendLine(route.blueprint.source.lines().filterNot { it.startsWith("#") }.joinToString("\n"))
                    .appendLine().append("MAKE: ").append(text.trim())
                parts["app"] = Tokens.estimate(route.blueprint.source)
            }
            route.intent == Intent.COMBINE -> {
                user.appendLine("APPS TO USE")
                route.targets.forEach { a -> user.appendLine("- ${a.signature}") }
                open?.let { user.appendLine("OPEN APP").appendLine(SulPrinter.print(it)) }
                user.appendLine().append("MAKE: ").append(text.trim())
            }
            else -> user.append("MAKE: ").append(text.trim())
        }
        parts["task"] = Tokens.estimate(user.toString()) - (parts["app"] ?: 0)

        val req = ModelRequest(
            tier = route.tier,
            system = listOf(SystemBlock(kernel, cache = true), SystemBlock(dyn.toString().trim())),
            messages = listOf(Msg("user", user.toString())),
            maxTokens = maxTokens ?: p.limit("max_output_tokens", 6000),
        )
        return PromptParts(req, parts, usedLessons.map { it.id })
    }

    fun repair(previous: ModelRequest, output: String, problems: String, tier: String): ModelRequest {
        val p = pack()
        // Keep the cached system blocks, send the bad output and only the errors.
        return previous.copy(
            tier = tier,
            messages = previous.messages + Msg("assistant", output.ifBlank { "(empty)" }) + Msg("user", p.prompt("repair") + "\n" + problems),
        )
    }

    companion object {
        fun capTokens(s: String, max: Int): String {
            if (Tokens.estimate(s) <= max) return s
            val out = StringBuilder()
            for (line in s.lines()) {
                if (Tokens.estimate(out.toString() + line) > max) break
                out.appendLine(line)
            }
            return out.toString().trimEnd()
        }
    }
}
