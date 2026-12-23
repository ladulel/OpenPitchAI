package com.openpitchai.app

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Each provider's request building and response parsing, against recorded fixture JSON served by MockWebServer.
 * No real key and no network: the "key" is a dummy string that only ever reaches the local mock server.
 */
class AgentProvidersTest {
    private lateinit var server: MockWebServer
    private val dummyKey = "test-key-not-real"

    private fun fixture(name: String) = javaClass.classLoader!!.getResource("fixtures/$name")!!.readText()
    private fun ok(name: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(fixture(name))
    private fun body(r: RecordedRequest): JsonObject = Json.parseToJsonElement(r.body.readUtf8()).jsonObject

    private val req = AgentRequest(
        system = "SYSTEM", live = "LIVE",
        history = listOf(ChatTurn(true, "earlier question"), ChatTurn(false, "earlier answer")),
        prompt = "4v2 rondo please"
    )

    @Before fun start() { server = MockWebServer(); server.start() }
    @After fun stop() { server.shutdown() }

    private fun assertDrill(r: ProviderResult) {
        assertTrue("expected text, got $r", r is ProviderResult.Text)
        val reply = AgentProtocol.decode((r as ProviderResult.Text).text)!!
        assertEquals(ReplyKind.EXERCISE, reply.kind)
        assertEquals(6, reply.exercise!!.graphic.players.size)
    }

    // ---- OpenAI / OpenRouter ----

    @Test
    fun openAiBuildsChatCompletionsInJsonModeAndParsesTheReply() = runBlocking {
        server.enqueue(ok("openai_chat.json"))
        val p = OpenAiCompatibleProvider(AgentProvider.OPENAI, server.url("/v1").toString().trimEnd('/'), dummyKey, "gpt-test")
        assertDrill(p.complete(req))
        val r = server.takeRequest()
        assertEquals("/v1/chat/completions", r.path)
        assertEquals("Bearer $dummyKey", r.getHeader("Authorization"))
        val b = body(r)
        assertEquals("gpt-test", b["model"]!!.jsonPrimitive.content)
        assertEquals("json_object", b["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val msgs = b["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content }
        assertEquals(listOf("system", "user", "assistant", "user"), msgs)
        assertTrue(b["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content.contains("LIVE"))
        assertNull("no sampling parameters are sent", b["temperature"])
    }

    @Test
    fun openAiRefusalLengthAndBadKeyAreReported() = runBlocking {
        val p = OpenAiCompatibleProvider(AgentProvider.OPENAI, server.url("/v1").toString().trimEnd('/'), dummyKey, "gpt-test")
        server.enqueue(ok("openai_refusal.json"))
        assertTrue(p.complete(req) is ProviderResult.Refused)
        server.enqueue(ok("openai_length.json"))
        assertEquals(Failure.TRUNCATED, (p.complete(req) as ProviderResult.Failed).reason)
        server.enqueue(MockResponse().setResponseCode(401).setBody(fixture("openai_error_401.json")))
        val f = p.complete(req) as ProviderResult.Failed
        assertEquals(Failure.AUTH, f.reason)
        assertEquals("Incorrect API key provided.", f.detail)
        assertFalse("the key never appears in a message", f.detail.contains(dummyKey))
    }

    @Test
    fun openAiModelListDropsNonChatModels() = runBlocking {
        server.enqueue(ok("openai_models.json"))
        val p = OpenAiCompatibleProvider(AgentProvider.OPENAI, server.url("/v1").toString().trimEnd('/'), dummyKey, "")
        assertEquals(listOf("another-chat", "gpt-test"), p.listModels().getOrThrow().map { it.id })
        assertEquals(Failure.MODEL, (p.complete(req) as ProviderResult.Failed).reason)   // no model picked: no request sent
        assertEquals(1, server.requestCount)
    }

    @Test
    fun openRouterChecksTheKeyThenListsModelsWithTitleHeader() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"data\":{}}"))
        server.enqueue(ok("openrouter_models.json"))
        val p = OpenAiCompatibleProvider(AgentProvider.OPENROUTER, server.url("/api/v1").toString().trimEnd('/'), dummyKey, "")
        val models = p.listModels().getOrThrow()
        assertEquals(listOf("anthropic/claude-opus-5-5", "google/gemini-x"), models.map { it.id })
        assertEquals("/api/v1/key", server.takeRequest().path)
        val list = server.takeRequest()
        assertEquals("/api/v1/models", list.path)
        assertEquals("OpenPitchAI", list.getHeader("X-Title"))

        server.enqueue(MockResponse().setResponseCode(401).setBody(fixture("openai_error_401.json")))
        assertTrue(p.listModels().isFailure)
    }

    // ---- Gemini ----

    @Test
    fun geminiSendsKeyInHeaderNotUrlAndJoinsParts() = runBlocking {
        server.enqueue(ok("gemini_generate.json"))
        val p = GeminiProvider(server.url("/v1beta").toString().trimEnd('/'), dummyKey, "models/gemini-test")
        assertDrill(p.complete(req))
        val r = server.takeRequest()
        assertEquals("/v1beta/models/gemini-test:generateContent", r.path)
        assertEquals(dummyKey, r.getHeader("x-goog-api-key"))
        assertFalse(r.path!!.contains("key="))
        val b = body(r)
        assertEquals("application/json", b["generationConfig"]!!.jsonObject["responseMimeType"]!!.jsonPrimitive.content)
        assertEquals(listOf("user", "model", "user"), b["contents"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })
        assertTrue(b["systemInstruction"].toString().contains("SYSTEM"))
    }

    @Test
    fun geminiSafetyStopIsARefusalAndModelsAreFiltered() = runBlocking {
        val p = GeminiProvider(server.url("/v1beta").toString().trimEnd('/'), dummyKey, "gemini-test")
        server.enqueue(ok("gemini_safety.json"))
        assertTrue(p.complete(req) is ProviderResult.Refused)
        server.enqueue(ok("gemini_models.json"))
        assertEquals(listOf(ModelChoice("gemini-test", "Gemini Test")), p.listModels().getOrThrow())
    }

    // ---- Ollama ----

    @Test
    fun ollamaUsesChatWithJsonFormatAndLocalAddressesOnly() = runBlocking {
        server.enqueue(ok("ollama_chat.json"))
        val p = OllamaProvider(server.url("/").toString().trimEnd('/'), "llama-test")
        assertDrill(p.complete(req))
        val r = server.takeRequest()
        assertEquals("/api/chat", r.path)
        val b = body(r)
        assertEquals("json", b["format"]!!.jsonPrimitive.content)
        assertEquals("false", b["stream"]!!.jsonPrimitive.content)
        assertNull(r.getHeader("Authorization"))
        server.enqueue(ok("ollama_tags.json"))
        assertEquals(listOf("llama-test:latest", "qwen-test:7b"), p.listModels().getOrThrow().map { it.id })

        assertTrue(AgentHttp.isAllowedBase("http://192.168.1.20:11434"))
        assertTrue(AgentHttp.isAllowedBase("http://10.0.2.2:11434"))
        assertTrue(AgentHttp.isAllowedBase("http://my-pc.local:11434"))
        assertTrue(AgentHttp.isAllowedBase("https://ollama.example.com"))
        assertFalse(AgentHttp.isAllowedBase("http://ollama.example.com"))
        assertFalse(AgentHttp.isAllowedBase("http://8.8.8.8:11434"))
        val blocked = OllamaProvider("http://example.com:11434", "x").complete(req)
        assertEquals(Failure.BAD_REQUEST, (blocked as ProviderResult.Failed).reason)
    }

    // ---- Anthropic (official Java SDK) ----

    private fun anthropic(model: String = "", effort: String = "high") =
        AnthropicProvider(dummyKey, model, effort, baseUrl = server.url("/").toString().trimEnd('/'))

    @Test
    fun anthropicRequestFollowsTheClaudeApiGuidance() = runBlocking {
        server.enqueue(ok("anthropic_message.json"))
        val r0 = anthropic().complete(req)
        assertDrill(r0)
        assertNull((r0 as ProviderResult.Text).note)
        val r = server.takeRequest()
        assertTrue(r.path!!.startsWith("/v1/messages"))
        // The SDK owns authentication (API key as a static credential); the key reaches only this server.
        assertTrue(r.getHeader("x-api-key") == dummyKey || r.getHeader("Authorization") == "Bearer $dummyKey")
        assertTrue(r.getHeader("anthropic-version") != null)
        assertTrue(r.getHeader("anthropic-beta")!!.contains("server-side-fallback-2026-07-01"))
        val b = body(r)
        assertEquals("claude-opus-5-5", b["model"]!!.jsonPrimitive.content)
        assertEquals(16000, b["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals("adaptive", b["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val out = b["output_config"]!!.jsonObject
        assertEquals("high", out["effort"]!!.jsonPrimitive.content)
        assertEquals("json_schema", out["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(AgentSchema.reply, out["format"]!!.jsonObject["schema"])
        assertEquals("default", b["fallbacks"]!!.jsonPrimitive.content)
        for (absent in listOf("temperature", "top_p", "top_k", "tool_choice", "tools")) assertNull(absent, b[absent])
        // Cached static system block first, live state second.
        val system = b["system"]!!.jsonArray
        assertEquals("SYSTEM", system[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("ephemeral", system[0].jsonObject["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("LIVE", system[1].jsonObject["text"]!!.jsonPrimitive.content)
        // History alternates and ends with the new prompt from the coach; no assistant prefill.
        val roles = b["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content }
        assertEquals(listOf("user", "assistant", "user"), roles)
    }

    @Test
    fun anthropicChecksStopReasonBeforeContent() = runBlocking {
        server.enqueue(ok("anthropic_refusal.json"))
        val refused = anthropic().complete(req)
        assertTrue(refused is ProviderResult.Refused)
        assertEquals("This request was declined.", (refused as ProviderResult.Refused).explanation)
        server.enqueue(ok("anthropic_max_tokens.json"))
        assertEquals(Failure.TRUNCATED, (anthropic().complete(req) as ProviderResult.Failed).reason)
        server.enqueue(ok("anthropic_fallback.json"))
        val fb = anthropic().complete(req) as ProviderResult.Text
        assertEquals("Answered by Opus 4.8 (fallback)", fb.note)
    }

    @Test
    fun anthropicStreamsLongSessionPlans() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(fixture("anthropic_stream.sse")))
        val progress = ArrayList<Int>()
        val r = anthropic(effort = "medium").complete(req.copy(long = true)) { progress += it }
        val reply = AgentProtocol.decode((r as ProviderResult.Text).text)!!
        assertEquals(ReplyKind.SESSION, reply.kind)
        assertEquals(2, reply.session!!.exercises.size)
        assertEquals(2, progress.size)
        val b = body(server.takeRequest())
        assertEquals("true", b["stream"]!!.jsonPrimitive.content)
        assertEquals(64000, b["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals("medium", b["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun anthropicErrorsAndModelList() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody(fixture("anthropic_error_401.json")))
        val f = anthropic().complete(req) as ProviderResult.Failed
        assertEquals(Failure.AUTH, f.reason)
        assertFalse(f.detail.contains(dummyKey))
        server.enqueue(ok("anthropic_models.json"))
        val models = anthropic().listModels().getOrThrow()
        assertEquals(listOf("claude-opus-5-5", "claude-sonnet-5-5"), models.map { it.id })
        assertEquals("Claude Opus 5.5", models.first().label)
        assertTrue(server.takeRequest().path!!.startsWith("/v1/messages"))
        assertEquals("/v1/models", server.takeRequest().path!!.substringBefore('?'))
    }

    @Test
    fun noKeyMeansNoRequest() = runBlocking {
        assertEquals(Failure.NO_KEY, (AnthropicProvider("", "", baseUrl = server.url("/").toString()).complete(req) as ProviderResult.Failed).reason)
        assertEquals(Failure.NO_KEY, (OpenAiCompatibleProvider(AgentProvider.OPENAI, server.url("/v1").toString(), "", "m").complete(req) as ProviderResult.Failed).reason)
        assertEquals(Failure.NO_KEY, (GeminiProvider(server.url("/").toString(), "", "m").complete(req) as ProviderResult.Failed).reason)
        assertEquals(0, server.requestCount)
    }

    // ---- schema ----

    @Test
    fun replySchemaStaysInsideStructuredOutputLimits() {
        val schema = AgentSchema.reply
        var optional = 0
        fun walk(o: JsonObject) {
            assertNull("no numeric bounds", o["minimum"]); assertNull(o["maximum"]); assertNull("no unions", o["anyOf"])
            if ((o["type"] as? JsonPrimitive)?.content == "object") {
                assertEquals("closed object", JsonPrimitive(false), o["additionalProperties"])
                val props = o["properties"]!!.jsonObject.keys
                val required = o["required"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
                assertTrue(required.all { it in props })
                optional += (props - required).size
            }
            o.values.forEach { v ->
                when (v) { is JsonObject -> walk(v); is JsonArray -> v.filterIsInstance<JsonObject>().forEach(::walk); else -> Unit }
            }
        }
        walk(schema)
        assertTrue("optional properties: $optional", optional <= 8)
        assertNotNull(schema["\$defs"]!!.jsonObject["exercise"])
    }
}
