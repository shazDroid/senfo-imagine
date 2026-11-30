package app.senfo.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SystemBlock(val text: String, val cache: Boolean = false)
data class Msg(val role: String, val content: String)
data class ModelRequest(
    val tier: String,
    val system: List<SystemBlock>,
    val messages: List<Msg>,
    val maxTokens: Int = 6000,
)

data class Usage(val input: Int = 0, val output: Int = 0, val cacheRead: Int = 0, val cacheWrite: Int = 0) {
    val total get() = input + output + cacheRead + cacheWrite
    operator fun plus(o: Usage) = Usage(input + o.input, output + o.output, cacheRead + o.cacheRead, cacheWrite + o.cacheWrite)
}

sealed interface ModelEvent {
    data class Delta(val text: String) : ModelEvent
    data class Fallback(val from: String, val reason: String) : ModelEvent
    data class Done(val model: String, val stop: String, val usage: Usage, val costCents: Double = 0.0, val spentCents: Double = 0.0) : ModelEvent
}

/** Typed failures so the agent can tell the user what to do. */
class ModelError(val code: String, message: String, val retryable: Boolean = false) : Exception(message)

fun interface ModelClient {
    fun stream(req: ModelRequest): Flow<ModelEvent>
}

/**
 * Talks to the Senfo proxy (see /proxy). The phone never holds provider keys; it sends a
 * device id and an optional app token, and reads normalized SSE events back.
 */
class ProxyModelClient(
    private val baseUrl: String,
    private val deviceId: String,
    private val appToken: String? = null,
    private val http: OkHttpClient = OkHttpClient.Builder().readTimeout(90, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS).build(),
) : ModelClient {
    override fun stream(req: ModelRequest): Flow<ModelEvent> = flow {
        val body = buildJsonObject {
            put("tier", req.tier)
            put("maxTokens", req.maxTokens)
            putJsonArray("system") { req.system.forEach { b -> addJsonObject { put("text", b.text); put("cache", b.cache) } } }
            putJsonArray("messages") { req.messages.forEach { m -> addJsonObject { put("role", m.role); put("content", m.content) } } }
        }.toString()
        val request = Request.Builder().url(baseUrl.trimEnd('/') + "/v1/generate")
            .header("x-senfo-device", deviceId)
            .apply { appToken?.let { header("authorization", "Bearer $it") } }
            .post(body.toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(request)
        val res = try { call.execute() } catch (e: IOException) { throw ModelError("offline", "Can't reach the Senfo server. Check your connection.", retryable = true) }
        res.use { r ->
            if (!r.isSuccessful) {
                val err = runCatching { Json.parseToJsonElement(r.body!!.string()).jsonObject }.getOrNull()
                val code = err?.get("error")?.jsonPrimitive?.contentOrNull ?: "http_${r.code}"
                val msg = err?.get("message")?.jsonPrimitive?.contentOrNull ?: "Server said ${r.code}"
                throw ModelError(code, msg, retryable = r.code >= 500)
            }
            val src = r.body!!.source()
            var event = ""
            var gotDone = false
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = src.readUtf8Line() ?: break
                when {
                    line.startsWith("event:") -> event = line.substring(6).trim()
                    line.startsWith("data:") -> {
                        val d = runCatching { Json.parseToJsonElement(line.substring(5).trim()).jsonObject }.getOrNull() ?: continue
                        when (event) {
                            "delta" -> emit(ModelEvent.Delta(d["t"]?.jsonPrimitive?.content ?: ""))
                            "fallback" -> emit(ModelEvent.Fallback(d.str("from"), d.str("reason")))
                            "done" -> {
                                gotDone = true
                                val u = d["usage"]?.jsonObject
                                emit(ModelEvent.Done(d.str("model"), d.str("stop"),
                                    Usage(u.int("input"), u.int("output"), u.int("cacheRead"), u.int("cacheWrite")),
                                    d["costCents"]?.jsonPrimitive?.doubleOrNull ?: 0.0, d["spentCents"]?.jsonPrimitive?.doubleOrNull ?: 0.0))
                            }
                            "error" -> throw ModelError(d.str("code"), d.str("message"), d["retryable"]?.jsonPrimitive?.booleanOrNull ?: false)
                        }
                    }
                }
            }
            if (!gotDone) throw ModelError("cut_off", "The connection dropped mid-answer.", retryable = true)
        }
    }.flowOn(Dispatchers.IO)

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
    private fun JsonObject?.int(k: String) = this?.get(k)?.jsonPrimitive?.intOrNull ?: 0
}

/** Scripted client for tests and the offline demo: returns text in small chunks like a real stream. */
class FakeModelClient(
    private val chunk: Int = 17,
    private val delayMs: Long = 0,
    private val reply: (ModelRequest) -> String,
) : ModelClient {
    val requests = mutableListOf<ModelRequest>()
    override fun stream(req: ModelRequest): Flow<ModelEvent> = flow {
        requests += req
        val text = reply(req)
        text.chunked(chunk).forEach { if (delayMs > 0) delay(delayMs); emit(ModelEvent.Delta(it)) }
        val inTok = Tokens.estimate(req.system.joinToString { it.text } + req.messages.joinToString { it.content })
        val cached = Tokens.estimate(req.system.filter { it.cache }.joinToString { it.text })
        emit(ModelEvent.Done("fake-${req.tier}", "end_turn", Usage(input = inTok - cached, output = Tokens.estimate(text), cacheRead = cached)))
    }
}

object Tokens {
    /** Rough token count (about 4 chars per token for code-like text; emoji count more). */
    fun estimate(s: String): Int {
        if (s.isEmpty()) return 0
        var n = 0.0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            n += if (cp < 128) 0.27 else 1.0
            i += Character.charCount(cp)
        }
        return maxOf(1, n.toInt())
    }
}
