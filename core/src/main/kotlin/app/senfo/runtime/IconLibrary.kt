package app.senfo.runtime

import java.util.zip.GZIPInputStream

/**
 * 1,500+ premium line icons (Lucide, ISC) as 24×24 stroke paths, so any app can say `icon="dumbbell"`
 * instead of an emoji. Names are forgiving: "Home", "shopping_cart", "lucide:heart" and tag words like
 * "gym" all resolve. Anything that is not an icon name (an emoji, a letter) falls through as text.
 */
object IconLibrary {
    class Entry(val name: String, val path: String, val tags: List<String>)

    private val entries: Map<String, Entry> by lazy {
        val stream = IconLibrary::class.java.getResourceAsStream("/senfo/icons.tsv.gz") ?: return@lazy emptyMap()
        GZIPInputStream(stream).bufferedReader().useLines { lines ->
            lines.mapNotNull { l ->
                val p = l.split('\t'); if (p.size < 2) null
                else Entry(p[0], p[1], p.getOrNull(2)?.split(',')?.filter { it.isNotBlank() } ?: emptyList())
            }.associateBy { it.name }
        }
    }

    private val byTag: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        // shorter icon names win a shared tag ("heart" over "heart-crack")
        entries.values.sortedBy { it.name.length }.forEach { e -> e.tags.forEach { t -> m.putIfAbsent(norm(t), e.name) } }
        m
    }

    /** Common words models reach for that Lucide spells differently. */
    private val aliases = mapOf(
        "home" to "house", "settings" to "settings", "gear" to "settings", "cog" to "settings", "close" to "x",
        "cancel" to "x", "add" to "plus", "delete" to "trash-2", "remove" to "minus", "edit" to "pencil",
        "cart" to "shopping-cart", "user" to "user", "profile" to "circle-user", "person" to "user", "people" to "users",
        "warning" to "triangle-alert", "alert" to "circle-alert", "error" to "circle-x", "info" to "info", "success" to "circle-check",
        "done" to "check", "ok" to "check", "back" to "arrow-left", "forward" to "arrow-right", "next" to "chevron-right",
        "prev" to "chevron-left", "previous" to "chevron-left", "menu" to "menu", "more" to "ellipsis", "fire" to "flame",
        "gym" to "dumbbell", "fitness" to "dumbbell", "workout" to "dumbbell", "money" to "wallet", "cash" to "banknote",
        "mail" to "mail", "email" to "mail", "chat" to "message-circle", "message" to "message-circle", "phone" to "phone",
        "location" to "map-pin", "place" to "map-pin", "time" to "clock", "alarm" to "alarm-clock", "date" to "calendar",
        "photo" to "image", "picture" to "image", "video" to "video", "music" to "music", "song" to "music", "sound" to "volume-2",
        "mute" to "volume-x", "play" to "play", "pause" to "pause", "stop" to "square", "refresh" to "refresh-cw", "reload" to "refresh-cw",
        "favorite" to "heart", "like" to "heart", "love" to "heart", "star" to "star", "rating" to "star", "bookmark" to "bookmark",
        "share" to "share-2", "download" to "download", "upload" to "upload", "lock" to "lock", "unlock" to "lock-open",
        "visible" to "eye", "hidden" to "eye-off", "weather" to "cloud-sun", "sun" to "sun", "moon" to "moon", "rain" to "cloud-rain",
        "snow" to "snowflake", "food" to "utensils", "restaurant" to "utensils", "drink" to "cup-soda", "coffee" to "coffee",
        "water" to "droplet", "sleep" to "bed", "run" to "footprints", "running" to "footprints", "walk" to "footprints",
        "steps" to "footprints", "health" to "heart-pulse", "medicine" to "pill", "book" to "book-open", "study" to "graduation-cap",
        "school" to "school", "learn" to "graduation-cap", "work" to "briefcase", "job" to "briefcase", "task" to "square-check",
        "todo" to "list-todo", "list" to "list", "note" to "notebook-pen", "notes" to "notebook-pen", "idea" to "lightbulb",
        "bulb" to "lightbulb", "search" to "search", "filter" to "funnel", "sort" to "arrow-up-down", "chart" to "chart-column",
        "graph" to "chart-line", "stats" to "chart-column", "analytics" to "chart-pie", "trend" to "trending-up", "car" to "car",
        "travel" to "plane", "flight" to "plane", "trip" to "luggage", "gift" to "gift", "party" to "party-popper",
        "game" to "gamepad-2", "games" to "gamepad-2", "dice" to "dices", "trophy" to "trophy", "win" to "trophy", "award" to "award",
        "camera" to "camera", "mic" to "mic", "microphone" to "mic", "voice" to "audio-lines", "speaker" to "speaker",
        "wifi" to "wifi", "battery" to "battery-full", "bluetooth" to "bluetooth", "power" to "power", "bolt" to "zap",
        "energy" to "zap", "flash" to "zap", "sparkle" to "sparkles", "magic" to "wand-sparkles", "ai" to "sparkles",
        "robot" to "bot", "bot" to "bot", "code" to "code", "terminal" to "square-terminal", "bug" to "bug", "link" to "link",
        "globe" to "globe", "web" to "globe", "world" to "earth", "map" to "map", "compass" to "compass", "flag" to "flag",
        "bell" to "bell", "notification" to "bell", "pet" to "paw-print", "dog" to "dog", "cat" to "cat", "plant" to "sprout",
        "leaf" to "leaf", "tree" to "tree-pine", "flower" to "flower-2", "baby" to "baby", "shop" to "store", "store" to "store",
        "bank" to "landmark", "card" to "credit-card", "payment" to "credit-card", "receipt" to "receipt", "tag" to "tag",
        "price" to "tag", "percent" to "percent", "calculator" to "calculator", "timer" to "timer", "stopwatch" to "timer",
        "hourglass" to "hourglass", "target" to "target", "goal" to "target", "rocket" to "rocket", "launch" to "rocket",
        "palette" to "palette", "paint" to "paintbrush", "brush" to "brush", "pen" to "pen", "file" to "file", "folder" to "folder",
        "document" to "file-text", "doc" to "file-text", "save" to "save", "copy" to "copy", "paste" to "clipboard",
        "undo" to "undo-2", "redo" to "redo-2", "expand" to "maximize-2", "collapse" to "minimize-2", "up" to "chevron-up",
        "down" to "chevron-down", "left" to "chevron-left", "right" to "chevron-right", "logout" to "log-out", "login" to "log-in",
    )

    val size: Int get() = entries.size
    fun names(): Collection<String> = entries.keys

    private fun norm(s: String) = s.trim().lowercase().removePrefix("lucide:").removePrefix("icon:")
        .replace('_', '-').replace(' ', '-').replace(Regex("([a-z])([A-Z])"), "$1-$2")

    /** Looks a name up. Returns null for anything that isn't an icon name, so callers can draw it as text. */
    fun find(spec: String?): Entry? {
        if (spec.isNullOrBlank() || spec.length > 40) return null
        val raw = spec.trim()
        // emoji, symbols and letters are content, not icon names
        if (!raw.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == ' ' || it == ':' } || raw.any { it.code > 127 }) return null
        val camel = raw.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2")
        val n = norm(camel)
        if (raw == n) entries[n]?.let { return it } // exact lowercase name, even "x"
        if (n.length < 2) return null
        entries[n]?.let { return it }
        aliases[n]?.let { a -> entries[a]?.let { return it } }
        entries[n.removeSuffix("s")]?.let { return it }
        byTag[n]?.let { return entries[it] }
        byTag[n.removeSuffix("s")]?.let { return entries[it] }
        return null
    }

    /** A few names per topic for the kernel prompt, so the model knows the vocabulary without a 1,500-line list. */
    fun sample(): String = "house,search,heart,star,plus,check,x,trash-2,pencil,settings,user,users,bell,calendar,clock,timer,map-pin," +
        "camera,image,mic,play,pause,music,wallet,credit-card,shopping-cart,chart-column,trending-up,dumbbell,flame,footprints," +
        "heart-pulse,droplet,coffee,utensils,book-open,graduation-cap,lightbulb,sparkles,rocket,trophy,gamepad-2,sun,moon,cloud-rain," +
        "plane,car,gift,leaf,paw-print,code,bot,zap,lock,globe,message-circle,phone,mail,list-todo,target,palette"
}
