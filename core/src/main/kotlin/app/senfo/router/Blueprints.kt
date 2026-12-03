package app.senfo.router

/** A ready-made app that opens instantly for 0 tokens; edits then patch it. */
data class Blueprint(val name: String, val match: List<String>, val source: String)

object Blueprints {
    val names = listOf("calculator", "todo", "weather", "spends", "math-quiz", "story", "focus-timer", "habits", "tip", "units", "water", "dice", "notes", "level", "flashcards")

    val all: List<Blueprint> by lazy {
        names.mapNotNull { n ->
            val text = Blueprints::class.java.getResourceAsStream("/blueprints/$n.sul")?.bufferedReader()?.readText() ?: return@mapNotNull null
            val match = text.lineSequence().firstOrNull { it.startsWith("# match:") }?.removePrefix("# match:")?.split(',')?.map { it.trim().lowercase() } ?: emptyList()
            Blueprint(n, match, text)
        }
    }

    fun byName(name: String) = all.firstOrNull { it.name == name }
}
