package app.senfo.plugins

/** Tells a request for a new ability ("talk to me") from a request for an app, with no model call. */
object UpgradeIntent {
    private val upgrade = Regex(
        "(?i)\\b(talk to me|speak to me|talk with me|chat with me by voice|can you (talk|speak|hear( me)?|listen)|give yourself|teach yourself|" +
            "upgrade yourself|improve yourself|add (a |the )?(voice|ability|power|feature|skill) to (yourself|senfo)|learn (how )?to (talk|speak|listen|hear)|" +
            "(get|grow|add) (a |your own )?voice)\\b"
    )

    fun isUpgrade(text: String) = upgrade.containsMatchIn(text)

    private val direct = Regex("(?i)^\\s*(?:pls |please |bro |hey )?(?:say|read out|read aloud)\\b[\\s:,]*(.+)$")

    /** "say hello shahbaz" with a voice ability installed: the words to say, and the plugin that says them. */
    fun direct(text: String, plugins: Collection<PluginManifest>): Pair<PluginManifest, String>? {
        val m = direct.find(text) ?: return null
        val p = plugins.firstOrNull { "say" in it.actions } ?: return null
        return p to m.groupValues[1].trim()
    }

    /** An installed plugin whose trigger words appear in the request. */
    fun match(text: String, plugins: Collection<PluginManifest>): PluginManifest? = plugins.firstOrNull { p ->
        "start" in p.actions && p.triggers.any { t -> t.trim().length >= 3 && Regex("(?i)\\b${Regex.escape(t.trim())}\\b").containsMatchIn(text) }
    }
}
