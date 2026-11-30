package app.senfo.runtime

import app.senfo.sul.Values
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class HttpDenied(message: String) : Exception(message)

fun interface HttpFetcher { suspend fun get(url: String, headers: Map<String, String>, allowedHosts: Set<String>): Any? }

/**
 * HTTP for generated apps: HTTPS only, host must be declared by the app (`need http:host`),
 * response capped at 2 MB, API key placeholders filled in natively so neither the model
 * nor app logic ever sees a key. Responses are data, never instructions.
 */
class OkHttpFetcher(
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build(),
    private val secrets: SecretResolver = SecretResolver { null },
    private val maxBytes: Long = 2_000_000,
) : HttpFetcher {
    override suspend fun get(url: String, headers: Map<String, String>, allowedHosts: Set<String>): Any? = withContext(Dispatchers.IO) {
        val real = fillSecrets(url)
        val parsed = real.toHttpUrlOrNull() ?: throw HttpDenied("bad url")
        if (!parsed.isHttps) throw HttpDenied("only https is allowed")
        if (!hostAllowed(parsed.host, allowedHosts)) throw HttpDenied("app did not declare need http:${parsed.host}")
        val req = Request.Builder().url(parsed).header("User-Agent", "SenfoImagine/0.1").apply {
            headers.forEach { (k, v) -> header(k, fillSecrets(v)) }
        }.build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpDenied("HTTP ${resp.code}")
            val body = resp.body ?: return@use null
            if (body.contentLength() > maxBytes) throw HttpDenied("response too large")
            val bytes = body.source().let { src -> src.request(maxBytes + 1); if (src.buffer.size > maxBytes) throw HttpDenied("response too large"); src.buffer.readByteArray() }
            val text = String(bytes, Charsets.UTF_8)
            val t = text.trimStart()
            if (t.startsWith("{") || t.startsWith("[")) runCatching { Values.parseJson(text) }.getOrElse { text } else text
        }
    }

    fun fillSecrets(s: String): String {
        if (!s.contains(KEY_TOKEN_START)) return s
        return Regex(Regex.escape(KEY_TOKEN_START) + "([A-Za-z0-9_.-]+)" + Regex.escape(KEY_TOKEN_END)).replace(s) { m ->
            secrets.secret(m.groupValues[1]) ?: throw HttpDenied("missing key ${m.groupValues[1]}")
        }
    }

    companion object {
        fun hostAllowed(host: String, allowed: Set<String>): Boolean = allowed.any { a ->
            val h = a.lowercase().removePrefix("*.")
            host.equals(h, true) || host.endsWith(".$h", true)
        }
    }
}
