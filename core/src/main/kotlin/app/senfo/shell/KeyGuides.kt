package app.senfo.shell

/** How to get an API key for a service, shown on the key card in plain steps. */
data class KeyGuide(val service: String, val name: String, val url: String, val steps: List<String>, val free: String, val pattern: Regex? = null)

object KeyGuides {
    private val known = listOf(
        KeyGuide("openweather", "OpenWeather", "https://home.openweathermap.org/api_keys",
            listOf("Sign up free at openweathermap.org", "Open your profile, then API keys", "Copy the Default key and paste it here (it can take ~10 minutes to start working)"),
            "Free tier: 1,000 calls a day", Regex("^[a-f0-9]{32}$")),
        KeyGuide("googlemaps", "Google Maps", "https://console.cloud.google.com/google/maps-apis/credentials",
            listOf("Open Google Cloud Console and create a project", "Enable the Maps API you need (e.g. Places API)", "Credentials → Create credentials → API key", "Restrict the key to that API, then paste it here"),
            "Monthly free credit, card required", Regex("^AIza[0-9A-Za-z_-]{35}$")),
        KeyGuide("tmdb", "TMDB (movies)", "https://www.themoviedb.org/settings/api",
            listOf("Create a free TMDB account", "Settings → API → request a key (Developer)", "Copy the API Key (v3 auth) and paste it here"),
            "Free for personal use", Regex("^[a-f0-9]{32}$")),
        KeyGuide("newsapi", "NewsAPI", "https://newsapi.org/register",
            listOf("Register at newsapi.org", "Your key is shown right after sign-up", "Paste it here"), "Free developer plan", Regex("^[a-f0-9]{32}$")),
        KeyGuide("alphavantage", "Alpha Vantage (stocks)", "https://www.alphavantage.co/support/#api-key",
            listOf("Fill the short form on the Alpha Vantage site", "Copy the key it shows", "Paste it here"), "Free: 25 calls a day", Regex("^[A-Z0-9]{16}$")),
        KeyGuide("spoonacular", "Spoonacular (recipes)", "https://spoonacular.com/food-api/console#Dashboard",
            listOf("Sign up at spoonacular.com/food-api", "Open the console → Profile", "Copy your API key and paste it here"), "Free: 150 points a day"),
        KeyGuide("unsplash", "Unsplash (photos)", "https://unsplash.com/oauth/applications",
            listOf("Join Unsplash as a developer", "New Application → accept terms", "Copy the Access Key and paste it here"), "Free: 50 requests an hour"),
        KeyGuide("nasa", "NASA APIs", "https://api.nasa.gov/",
            listOf("Fill name and email on api.nasa.gov", "The key arrives on screen and by email", "Paste it here"), "Free", Regex("^[A-Za-z0-9]{40}$")),
    )

    fun forService(service: String): KeyGuide {
        val s = service.lowercase().filter { it.isLetterOrDigit() }
        return known.firstOrNull { it.service == s || s.startsWith(it.service) || it.service.startsWith(s) }
            ?: KeyGuide(s, service, "https://www.google.com/search?q=" + java.net.URLEncoder.encode("$service API key", "UTF-8"),
                listOf("Search for \"$service API key\" and open the official developer site", "Create an account and generate a key", "Paste it here. It stays encrypted on this phone."), "Varies")
    }

    /** Light sanity check so obvious paste mistakes are caught before saving. */
    fun looksValid(service: String, key: String): Boolean {
        val k = key.trim()
        if (k.length < 8 || k.length > 300 || k.any { it.isWhitespace() }) return false
        return forService(service).pattern?.matches(k) ?: true
    }
}
