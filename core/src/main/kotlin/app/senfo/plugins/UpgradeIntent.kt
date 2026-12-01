package app.senfo.plugins

/** Tells a request for a new ability ("talk to me") from a request for an app, with no model call. */
object UpgradeIntent {
    private val upgrade = Regex(
        "(?i)\\b(talk to me|speak to me|talk with me|chat with me by voice|can you (talk|speak|hear( me)?|listen)|give yourself|teach yourself|" +
            "upgrade yourself|improve yourself|add (a |the )?(voice|ability|power|feature|skill) to (yourself|senfo)|learn (how )?to (talk|speak|listen|hear)|" +
            "(get|grow|add) (a |your own )?voice)\\b"
    )

    fun isUpgrade(text: String) = upgrade.containsMatchIn(text)

    /** An installed plugin whose trigger words appear in the request. */
    fun match(text: String, plugins: Collection<PluginManifest>): PluginManifest? = plugins.firstOrNull { p ->
        "start" in p.actions && p.triggers.any { t -> t.trim().length >= 3 && Regex("(?i)\\b${Regex.escape(t.trim())}\\b").containsMatchIn(text) }
    }
}
