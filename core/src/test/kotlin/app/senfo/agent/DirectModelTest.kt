package app.senfo.agent

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The phone talking to Anthropic and OpenRouter directly with the user's keys (mock servers, no real calls). */
class DirectModelTest {
    private fun anthropicSse(vararg parts: String) = buildString {
        fun ev(type: String, json: String) { append("event: $type\ndata: $json\n\n") }
        ev("message_start", """{"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-5-5","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":12,"output_tokens":1,"cache_read_input_tokens":900,"cache_creation_input_tokens":0}}}""")
        ev("content_block_start", """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
        parts.forEach { ev("content_block_delta", """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$it"}}""") }
        ev("content_block_stop", """{"type":"content_block_stop","index":0}""")
        ev("message_delta", """{"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":7}}""")
        ev("message_stop", """{"type":"message_stop"}""")
    }
    private fun sse(body: String) = MockResponse().setHeader("content-type", "text/event-stream").setBody(body)
    private val req = ModelRequest("standard", listOf(SystemBlock("kernel rules", cache = true), SystemBlock("memory")), listOf(Msg("user", "make a timer")), maxTokens = 500)

    @Test fun anthropicStreamsWithTheUsersKey(): Unit = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(sse(anthropicSse("app ", "\\\"Timer\\\"")))
            val events = DirectModelClient(ModelKeys("sk-ant-test-1234567890", null), anthropicBaseUrl = s.url("/").toString().trimEnd('/')).stream(req).toList()
            assertEquals("app \"Timer\"", events.filterIsInstance<ModelEvent.Delta>().joinToString("") { it.text })
            val done = events.last() as ModelEvent.Done
            assertEquals(12, done.usage.input); assertEquals(7, done.usage.output); assertEquals(900, done.usage.cacheRead)
            val r = s.takeRequest()
            // the SDK sends the key as a bearer credential unless x-api-key is set; either way the user's key is what goes out
            assertTrue(r.getHeader("x-api-key") == "sk-ant-test-1234567890" || r.getHeader("Authorization") == "Bearer sk-ant-test-1234567890")
            val body = r.body.readUtf8()
            assertTrue("\"model\":\"claude-sonnet-5-5\"" in body, body)
            assertTrue("\"cache_control\":{\"type\":\"ephemeral\"}" in body, "the kernel prompt is cached: $body")
            assertTrue("\"effort\":\"low\"" in body && "\"stream\":true" in body, body)
        }
    }

    @Test fun fallsBackToOpenRouterWhenAnthropicIsOverloaded(): Unit = runBlocking {
        MockWebServer().use { a -> MockWebServer().use { o ->
            repeat(2) { a.enqueue(MockResponse().setResponseCode(529).setBody("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""")) }
            o.enqueue(sse("data: {\"choices\":[{\"delta\":{\"content\":\"hi \"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"there\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":2}}\n\ndata: [DONE]\n\n"))
            val c = DirectModelClient(ModelKeys("sk-ant-test-1234567890", "sk-or-test-1234567890"), anthropicBaseUrl = a.url("/").toString().trimEnd('/'), openrouterBaseUrl = o.url("/v1").toString())
            val events = c.stream(req).toList()
            assertTrue(events.any { it is ModelEvent.Fallback })
            assertEquals("hi there", events.filterIsInstance<ModelEvent.Delta>().joinToString("") { it.text })
            assertEquals(30, (events.last() as ModelEvent.Done).usage.input)
            val r = o.takeRequest()
            assertEquals("Bearer sk-or-test-1234567890", r.getHeader("Authorization"))
            assertTrue("anthropic/claude-sonnet-5.5" in r.body.readUtf8())
        } }
    }

    @Test fun badKeyIsAPlainErrorWithoutFallback(): Unit = runBlocking {
        MockWebServer().use { a ->
            a.enqueue(MockResponse().setResponseCode(401).setBody("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""))
            val c = DirectModelClient(ModelKeys("sk-ant-wrong-1234567890", "sk-or-test-1234567890"), anthropicBaseUrl = a.url("/").toString().trimEnd('/'), openrouterBaseUrl = "http://127.0.0.1:9/v1")
            val e = assertFailsWith<ModelError> { c.stream(req).toList() }
            assertEquals("auth", e.code)
            assertTrue("Settings" in (e.message ?: ""))
        }
    }

    @Test fun noKeysAsksForThem(): Unit = runBlocking {
        assertEquals("not_configured", assertFailsWith<ModelError> { DirectModelClient(ModelKeys(null, null)).stream(req).toList() }.code)
    }
}
