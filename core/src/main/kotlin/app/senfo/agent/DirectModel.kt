package app.senfo.agent

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.TextBlockParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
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

/** The user's own model keys, entered in Settings and kept in the encrypted vault. */
data class ModelKeys(val anthropic: String?, val openrouter: String?) {
    val any get() = !anthropic.isNullOrBlank() || !openrouter.isNullOrBlank()

    companion object {
        /** Reserved vault names. Generated apps and plugins can never read these. */
        const val ANTHROPIC = "senfo.model.anthropic"
        const val OPENROUTER = "senfo.model.openrouter"
        fun isReserved(name: String) = name.startsWith("senfo.model.")
    }
}

/** Model per tier, for each provider. Same defaults as the proxy. */
object ModelTiers {
    val anthropic = mapOf("fast" to "claude-haiku-5-5", "standard" to "claude-sonnet-5-5", "power" to "claude-sonnet-5-5")
    val openrouter = mapOf("fast" to "anthropic/claude-haiku-5.5", "standard" to "anthropic/claude-sonnet-5.5", "power" to "anthropic/claude-sonnet-5.5")
    fun anthropic(tier: String) = anthropic[tier] ?: anthropic.getValue("standard")
    fun openrouter(tier: String) = openrouter[tier] ?: openrouter.getValue("standard")

    /** Cents per million tokens: input, output, cache read. Cache writes bill at 1.25x input. */
    private val prices = mapOf("fast" to Triple(10.0, 50.0, 1.0), "standard" to Triple(200.0, 1000.0, 10.0), "power" to Triple(200.0, 1000.0, 10.0))
    fun costCents(tier: String, u: Usage): Double {
        val (pin, pout, pread) = prices[tier] ?: prices.getValue("standard")
        return ((u.input + u.cacheWrite * 1.25) * pin + u.cacheRead * pread + u.output * pout) / 1_000_000
    }
}

/**
 * Calls the models straight from the phone with the user's own keys, for when no Senfo proxy is set up.
 * Anthropic goes first (official SDK, cached system prompt); if it fails before any text arrives with
 * a retryable error, or there is no Anthropic key, OpenRouter answers instead.
 */
class DirectModelClient(
    private val keys: ModelKeys,
    private val http: OkHttpClient = OkHttpClient.Builder().readTimeout(120, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS).build(),
    private val anthropicBaseUrl: String? = null,
    private val openrouterBaseUrl: String = "https://openrouter.ai/api/v1",
    private val effort: OutputConfig.Effort = OutputConfig.Effort.LOW,
) : ModelClient {
    private val anthropic: AnthropicClient? by lazy {
        keys.anthropic?.takeIf { it.isNotBlank() }?.let { k ->
            AnthropicOkHttpClient.builder().apiKey(k).maxRetries(1).apply { anthropicBaseUrl?.let { baseUrl(it) } }.build()
        }
    }

    override fun stream(req: ModelRequest): Flow<ModelEvent> = flow {
        if (!keys.any) throw ModelError("not_configured", "Add an Anthropic or OpenRouter key in Settings.")
        var sentText = false
        val a = anthropic
        if (a != null) {
            try {
                streamAnthropic(a, req) { ev -> if (ev is ModelEvent.Delta) sentText = true; emit(ev) }
                return@flow
            } catch (e: ModelError) {
                if (sentText || !e.retryable || keys.openrouter.isNullOrBlank()) throw e
                emit(ModelEvent.Fallback("anthropic", e.code))
            }
        }
        streamOpenRouter(req) { emit(it) }
    }.flowOn(Dispatchers.IO)

    private suspend fun streamAnthropic(client: AnthropicClient, req: ModelRequest, emit: suspend (ModelEvent) -> Unit) {
        val model = ModelTiers.anthropic(req.tier)
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(req.maxTokens.toLong())
            .systemOfTextBlockParams(req.system.map { b ->
                TextBlockParam.builder().text(b.text).apply { if (b.cache) cacheControl(CacheControlEphemeral.builder().build()) }.build()
            })
            .outputConfig(OutputConfig.builder().effort(effort).build())
            .apply { req.messages.forEach { m -> if (m.role == "assistant") addAssistantMessage(m.content) else addUserMessage(m.content) } }
            .build()
        var input = 0L; var output = 0L; var cacheRead = 0L; var cacheWrite = 0L; var stop = "end_turn"; var served = model
        try {
            client.messages().createStreaming(params).use { sr ->
                val it = sr.stream().iterator()
                while (it.hasNext()) {
                    currentCoroutineContext().ensureActive()
                    val ev = it.next()
                    ev.messageStart().ifPresent { s ->
                        val u = s.message().usage()
                        input = u.inputTokens(); cacheRead = u.cacheReadInputTokens().orElse(0L); cacheWrite = u.cacheCreationInputTokens().orElse(0L)
                        served = s.message().model().asString()
                    }
                    val text = ev.contentBlockDelta().orElse(null)?.delta()?.text()?.orElse(null)?.text()
                    if (!text.isNullOrEmpty()) emit(ModelEvent.Delta(text))
                    ev.messageDelta().ifPresent { d ->
                        output = d.usage().outputTokens()
                        d.delta().stopReason().ifPresent { r -> stop = r.asString() }
                    }
                }
            }
        } catch (e: AnthropicServiceException) {
            val status = e.statusCode()
            val code = when (status) { 401, 403 -> "auth"; 429 -> "rate_limited"; 400 -> "bad_request"; else -> "upstream" }
            val msg = when (code) { "auth" -> "Anthropic rejected the key. Check it in Settings."; "rate_limited" -> "Anthropic is rate limiting this key. Try again shortly."; else -> "Anthropic error $status" }
            throw ModelError(code, msg, retryable = status == 408 || status == 429 || status >= 500)
        } catch (e: ModelError) { throw e
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            throw ModelError("network", "Could not reach Anthropic: ${e.message ?: e::class.simpleName}", retryable = true)
        }
        val usage = Usage(input.toInt(), output.toInt(), cacheRead.toInt(), cacheWrite.toInt())
        emit(ModelEvent.Done(served, if (stop == "max_tokens") "max_tokens" else stop, usage, ModelTiers.costCents(req.tier, usage)))
    }

    private suspend fun streamOpenRouter(req: ModelRequest, emit: suspend (ModelEvent) -> Unit) {
        val key = keys.openrouter?.takeIf { it.isNotBlank() } ?: throw ModelError("not_configured", "Add an OpenRouter key in Settings.")
        val model = ModelTiers.openrouter(req.tier)
        val sys = req.system.joinToString("\n\n") { it.text }
        val body = buildJsonObject {
            put("model", model); put("stream", true); put("max_tokens", req.maxTokens)
            putJsonObject("usage") { put("include", true) }
            putJsonArray("messages") {
                if (sys.isNotBlank()) addJsonObject { put("role", "system"); put("content", sys) }
                req.messages.forEach { m -> addJsonObject { put("role", m.role); put("content", m.content) } }
            }
        }
        val request = Request.Builder().url("$openrouterBaseUrl/chat/completions")
            .header("Authorization", "Bearer $key").header("X-Title", "Senfo Imagine")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(request)
        val res = try { call.execute() } catch (e: IOException) { throw ModelError("network", "Could not reach OpenRouter: ${e.message}", retryable = true) }
        res.use { r ->
            if (!r.isSuccessful) {
                val code = when (r.code) { 401, 403 -> "auth"; 402 -> "budget"; 429 -> "rate_limited"; else -> "upstream" }
                throw ModelError(code, if (code == "auth") "OpenRouter rejected the key. Check it in Settings." else "OpenRouter error ${r.code}", retryable = r.code == 429 || r.code >= 500)
            }
            var usage = Usage(); var stop = "end_turn"
            val src = r.body!!.source()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = src.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break
                val j = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                j["error"]?.let { throw ModelError("upstream", "OpenRouter: " + (it.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "error")) }
                val c = j["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                c?.get("delta")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { emit(ModelEvent.Delta(it)) }
                c?.get("finish_reason")?.jsonPrimitive?.contentOrNull?.let { stop = if (it == "length") "max_tokens" else "end_turn" }
                j["usage"]?.jsonObject?.let { u ->
                    fun n(k: String) = u[k]?.jsonPrimitive?.intOrNull ?: 0
                    usage = Usage(input = n("prompt_tokens"), output = n("completion_tokens"),
                        cacheRead = u["prompt_tokens_details"]?.jsonObject?.get("cached_tokens")?.jsonPrimitive?.intOrNull ?: 0)
                }
            }
            emit(ModelEvent.Done(model, stop, usage, ModelTiers.costCents(req.tier, usage)))
        }
    }

    /** One tiny call to check a key works. Returns null when fine, else a plain reason. */
    suspend fun check(): String? = runCatching {
        var ok = false
        stream(ModelRequest("fast", listOf(SystemBlock("Reply with OK.")), listOf(Msg("user", "ping")), maxTokens = 16)).collect { if (it is ModelEvent.Done) ok = true }
        if (ok) null else "no reply"
    }.getOrElse { it.message ?: "failed" }
}
