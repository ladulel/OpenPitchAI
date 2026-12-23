package com.openpitchai.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The bring-your-own-key presets (Handoff 1.3). Gemini Nano is offered only where the device reports it available. */
enum class AgentProvider(
    val label: String,
    val short: String,
    val needsKey: Boolean,
    val defaultBaseUrl: String,
    val keyHint: String,
    val keyPage: String,
    /** A sensible starting model where the provider documents one; otherwise the coach picks from the live list. */
    val defaultModel: String?
) {
    OPENROUTER("OpenRouter", "OpenRouter", true, "https://openrouter.ai/api/v1", "sk-or-…", "https://openrouter.ai/keys", null),
    GEMINI("Google Gemini", "Gemini", true, "https://generativelanguage.googleapis.com/v1beta", "AIza…", "https://aistudio.google.com/apikey", null),
    ANTHROPIC("Anthropic Claude", "Claude", true, "https://api.anthropic.com", "sk-ant-…", "https://platform.claude.com/settings/keys", AnthropicProvider.DEFAULT_MODEL),
    OPENAI("OpenAI", "OpenAI", true, "https://api.openai.com/v1", "sk-…", "https://platform.openai.com/api-keys", null),
    OLLAMA("Local Ollama", "Ollama", false, "http://192.168.1.10:11434", "", "https://ollama.com/download", null),
    GEMINI_NANO("Gemini Nano (on this phone)", "Gemini Nano", false, "", "", "", null);
}

/** Non-secret connection settings, kept in app prefs. The key itself lives in [KeyVault]. */
data class AgentConfig(
    val provider: AgentProvider? = null,
    val model: String = "",
    val baseUrl: String = "",
    /** Anthropic output_config.effort: low, medium or high. */
    val effort: String = "high"
) {
    val isOffline get() = provider == null
    val endpoint get() = baseUrl.ifBlank { provider?.defaultBaseUrl.orEmpty() }.trimEnd('/')
    fun badge(): String = when (provider) {
        null -> "Offline"
        else -> if (model.isBlank()) provider.short else "${provider.short} · ${prettyModel(model)}"
    }

    companion object {
        fun prettyModel(id: String): String {
            val m = id.substringAfterLast('/')
            Regex("^claude-(opus|sonnet|haiku|fable|mythos)-(\\d+)(?:-(\\d+))?").find(m)?.let { r ->
                val name = r.groupValues[1].replaceFirstChar { it.uppercase() }
                return "$name ${r.groupValues[2]}${r.groupValues[3].takeIf { it.isNotEmpty() }?.let { ".$it" } ?: ""}"
            }
            return m.take(28)
        }
    }
}

data class ChatTurn(val fromCoach: Boolean, val text: String)

data class AgentRequest(
    /** Static instructions (manual, dictionary, contract): the same on every call, so providers can cache it. */
    val system: String,
    /** Live state for this call (drill JSON, session, debriefs, club notes). */
    val live: String,
    val history: List<ChatTurn>,
    val prompt: String,
    /** A whole session is expected: long output, streamed where the provider supports it. */
    val long: Boolean = false
)

data class ModelChoice(val id: String, val label: String = id)

enum class Failure { NO_KEY, AUTH, RATE_LIMIT, MODEL, NETWORK, SERVER, TRUNCATED, BLOCKED, BAD_REQUEST, UNSUPPORTED }

sealed interface ProviderResult {
    data class Text(val text: String, val note: String? = null) : ProviderResult
    data class Refused(val explanation: String?, val category: String?) : ProviderResult
    data class Failed(val reason: Failure, val detail: String) : ProviderResult
}

interface ChatProvider {
    suspend fun listModels(): Result<List<ModelChoice>>
    suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit = {}): ProviderResult
}

/** The JSON schema of the reply contract, used for structured outputs. No numeric bounds, no unions, closed objects. */
object AgentSchema {
    private fun str() = buildJsonObject { put("type", "string") }
    private fun num() = buildJsonObject { put("type", "number") }
    private fun int() = buildJsonObject { put("type", "integer") }
    private fun bool() = buildJsonObject { put("type", "boolean") }
    private fun enumOf(values: List<String>) = buildJsonObject { put("type", "string"); putJsonArray("enum") { values.forEach { add(it) } } }
    private fun arr(items: JsonObject) = buildJsonObject { put("type", "array"); put("items", items) }
    private fun ref(name: String) = buildJsonObject { put("\$ref", "#/\$defs/$name") }
    private fun obj(props: List<Pair<String, JsonElement>>, optional: Set<String> = emptySet()) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { props.map { it.first }.filter { it !in optional }.forEach { add(it) } }
        put("additionalProperties", false)
    }

    val reply: JsonObject by lazy {
        val player = obj(listOf("id" to str(), "x" to num(), "y" to num(), "team" to enumOf(Team.entries.map { it.name }), "label" to str(), "facingAngle" to num()), optional = setOf("facingAngle"))
        val equipment = obj(listOf("id" to str(), "type" to enumOf(EquipmentType.entries.map { it.name }), "x" to num(), "y" to num(), "rotation" to num(), "attachedToPlayerId" to str()), optional = setOf("attachedToPlayerId"))
        val line = obj(listOf("id" to str(), "style" to enumOf(LineStyle.entries.map { it.name }), "startX" to num(), "startY" to num(), "endX" to num(), "endY" to num(), "hasArrow" to bool(), "sequenceNumber" to int()), optional = setOf("sequenceNumber"))
        val zone = obj(listOf("id" to str(), "shape" to enumOf(ZoneShape.entries.map { it.name }), "x" to num(), "y" to num(), "width" to num(), "height" to num(), "colorHex" to str(), "alpha" to num(), "isLocked" to bool()))
        val label = obj(listOf("id" to str(), "x" to num(), "y" to num(), "text" to str()))
        val lists = listOf("players" to arr(ref("player")), "equipment" to arr(ref("equipment")), "lines" to arr(ref("line")), "zones" to arr(ref("zone")), "labels" to arr(ref("label")))
        val graphic = obj(listOf("pitch" to enumOf(PitchPreset.entries.map { it.name }), "isHorizontalPitch" to bool(), "unitsPerYard" to num()) + lists)
        val exercise = obj(listOf(
            "title" to str(), "durationMinutes" to int(), "fieldDimensions" to str(), "rulesAndScoring" to str(),
            "coachingPoints" to arr(str()), "tags" to arr(str()), "graphic" to ref("graphic")
        ))
        val session = obj(listOf(
            "title" to str(), "ageGroup" to str(), "playerCount" to int(), "topicTags" to arr(str()), "targetDurationMinutes" to int(),
            "exercises" to arr(ref("exercise"))
        ))
        val patch = obj(listOf(
            "remove" to arr(str()),
            "update" to arr(obj(listOf("id" to str(), "x" to num(), "y" to num()))),
            "add" to obj(lists),
            "tidy" to bool(),
            "headcount" to int()
        ))
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                put("actionType", enumOf(ReplyKind.entries.map { it.name }))
                put("message", str())
                put("exercise", ref("exercise")); put("session", ref("session")); put("patch", ref("patch"))
            }
            putJsonArray("required") { add("actionType"); add("message") }
            put("additionalProperties", false)
            putJsonObject("\$defs") {
                put("player", player); put("equipment", equipment); put("line", line); put("zone", zone); put("label", label)
                put("graphic", graphic); put("exercise", exercise); put("session", session); put("patch", patch)
            }
        }
    }

    /** kotlinx JSON to plain Kotlin maps / lists / primitives (for SDKs that take Object trees). */
    fun toPlain(e: JsonElement): Any? = when (e) {
        is JsonObject -> e.mapValues { toPlain(it.value) }
        is JsonArray -> e.map { toPlain(it) }
        is JsonPrimitive -> when {
            e.isString -> e.content
            e.content == "true" -> true
            e.content == "false" -> false
            e.content == "null" -> null
            else -> e.content.toLongOrNull() ?: e.content.toDouble()
        }
    }
}

/** Shared HTTP plumbing: one OkHttp client, no logging interceptor (keys must never reach logs). */
object AgentHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(300, TimeUnit.SECONDS)
            .build()
    }
    val json = Json { ignoreUnknownKeys = true; isLenient = true }
    val JSON = "application/json; charset=utf-8".toMediaType()

    suspend fun send(request: Request): Response = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) { cont.resume(response) }
            })
        }
    }

    /** Maps an HTTP error to a failure kind and a short provider message (never echoing headers or the key). */
    fun failure(code: Int, body: String): ProviderResult.Failed {
        val msg = runCatching {
            val o = json.parseToJsonElement(body).jsonObject
            val err = o["error"]
            when (err) {
                is JsonObject -> (err["message"] as? JsonPrimitive)?.contentOrNull
                is JsonPrimitive -> err.contentOrNull
                else -> null
            }
        }.getOrNull()?.take(240) ?: "HTTP $code"
        val reason = when (code) {
            400 -> if (msg.contains("model", true)) Failure.MODEL else Failure.BAD_REQUEST
            401, 403 -> Failure.AUTH
            404 -> Failure.MODEL
            402, 429 -> Failure.RATE_LIMIT
            in 500..599 -> Failure.SERVER
            else -> Failure.BAD_REQUEST
        }
        return ProviderResult.Failed(reason, msg)
    }

    fun obj(text: String): JsonObject? = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

    /** Only plain HTTP to a local / private address is allowed (Ollama on the coach's own network). */
    fun isAllowedBase(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        if (u.scheme == "https") return true
        val h = u.host
        return h == "localhost" || h.endsWith(".local") || h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("127.") ||
            Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(h)
    }
}

/** OpenAI Chat Completions; OpenRouter speaks the same API at its own base URL. */
class OpenAiCompatibleProvider(
    private val provider: AgentProvider,
    private val baseUrl: String,
    private val key: String,
    private val model: String
) : ChatProvider {

    fun buildBody(req: AgentRequest): JsonObject = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            addJsonObject { put("role", "system"); put("content", req.system + "\n\n" + req.live) }
            req.history.forEach { t -> addJsonObject { put("role", if (t.fromCoach) "user" else "assistant"); put("content", t.text) } }
            addJsonObject { put("role", "user"); put("content", req.prompt) }
        }
        // JSON mode: the reply is a JSON object; the app still validates every field.
        putJsonObject("response_format") { put("type", "json_object") }
    }

    private fun Request.Builder.auth(): Request.Builder = apply {
        header("Authorization", "Bearer $key")
        if (provider == AgentProvider.OPENROUTER) header("X-Title", "OpenPitchAI")
    }

    override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit): ProviderResult {
        if (key.isBlank()) return ProviderResult.Failed(Failure.NO_KEY, "No API key saved")
        if (model.isBlank()) return ProviderResult.Failed(Failure.MODEL, "Pick a model first")
        val request = Request.Builder().url("$baseUrl/chat/completions").auth()
            .post(buildBody(req).toString().toRequestBody(AgentHttp.JSON)).build()
        return try {
            AgentHttp.send(request).use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) return AgentHttp.failure(r.code, body)
                parse(body)
            }
        } catch (e: IOException) {
            ProviderResult.Failed(Failure.NETWORK, e.message ?: "Network error")
        }
    }

    fun parse(body: String): ProviderResult {
        val o = AgentHttp.obj(body) ?: return ProviderResult.Failed(Failure.SERVER, "Unreadable response")
        val choice = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return ProviderResult.Failed(Failure.SERVER, "No choices in response")
        val msg = choice["message"] as? JsonObject
        (msg?.get("refusal") as? JsonPrimitive)?.contentOrNull?.let { return ProviderResult.Refused(it, null) }
        return when ((choice["finish_reason"] as? JsonPrimitive)?.contentOrNull) {
            "length" -> ProviderResult.Failed(Failure.TRUNCATED, "The reply was cut off")
            "content_filter" -> ProviderResult.Refused("The provider's content filter blocked the reply", "content_filter")
            else -> (msg?.get("content") as? JsonPrimitive)?.contentOrNull?.let { ProviderResult.Text(it) }
                ?: ProviderResult.Failed(Failure.SERVER, "Empty reply")
        }
    }

    override suspend fun listModels(): Result<List<ModelChoice>> = runCatching {
        if (key.isBlank()) error("No API key")
        if (provider == AgentProvider.OPENROUTER) {
            // The model list is public on OpenRouter, so check the key separately.
            AgentHttp.send(Request.Builder().url("$baseUrl/key").auth().get().build()).use { r ->
                if (r.code == 401 || r.code == 403) error("The key was rejected (HTTP ${r.code})")
            }
        }
        AgentHttp.send(Request.Builder().url("$baseUrl/models").auth().get().build()).use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) error(AgentHttp.failure(r.code, body).detail)
            parseModels(body)
        }
    }

    fun parseModels(body: String): List<ModelChoice> {
        val data = AgentHttp.obj(body)?.get("data")?.jsonArray.orEmpty()
        val skip = listOf("embedding", "whisper", "tts", "dall-e", "moderation", "davinci", "babbage", "transcribe", "image", "audio", "realtime", "search")
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (provider == AgentProvider.OPENAI && skip.any { id.contains(it) }) return@mapNotNull null
            ModelChoice(id, (o["name"] as? JsonPrimitive)?.contentOrNull ?: id)
        }.sortedBy { it.label.lowercase() }
    }
}

/** Google Gemini generateContent REST API; the key goes in a header, never in the URL. */
class GeminiProvider(private val baseUrl: String, private val key: String, private val model: String) : ChatProvider {

    fun buildBody(req: AgentRequest): JsonObject = buildJsonObject {
        putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", req.system + "\n\n" + req.live) } } }
        putJsonArray("contents") {
            req.history.forEach { t -> addJsonObject { put("role", if (t.fromCoach) "user" else "model"); putJsonArray("parts") { addJsonObject { put("text", t.text) } } } }
            addJsonObject { put("role", "user"); putJsonArray("parts") { addJsonObject { put("text", req.prompt) } } }
        }
        putJsonObject("generationConfig") { put("responseMimeType", "application/json") }
    }

    private val modelPath get() = model.removePrefix("models/")

    override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit): ProviderResult {
        if (key.isBlank()) return ProviderResult.Failed(Failure.NO_KEY, "No API key saved")
        if (model.isBlank()) return ProviderResult.Failed(Failure.MODEL, "Pick a model first")
        val request = Request.Builder().url("$baseUrl/models/$modelPath:generateContent").header("x-goog-api-key", key)
            .post(buildBody(req).toString().toRequestBody(AgentHttp.JSON)).build()
        return try {
            AgentHttp.send(request).use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) return AgentHttp.failure(r.code, body)
                parse(body)
            }
        } catch (e: IOException) {
            ProviderResult.Failed(Failure.NETWORK, e.message ?: "Network error")
        }
    }

    fun parse(body: String): ProviderResult {
        val o = AgentHttp.obj(body) ?: return ProviderResult.Failed(Failure.SERVER, "Unreadable response")
        (o["promptFeedback"] as? JsonObject)?.get("blockReason")?.let { return ProviderResult.Refused("Gemini blocked the prompt (${(it as? JsonPrimitive)?.contentOrNull})", "blocked") }
        val cand = (o["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return ProviderResult.Failed(Failure.SERVER, "No candidates in response")
        val finish = (cand["finishReason"] as? JsonPrimitive)?.contentOrNull
        if (finish == "SAFETY" || finish == "PROHIBITED_CONTENT" || finish == "BLOCKLIST") return ProviderResult.Refused("Gemini stopped for safety ($finish)", finish)
        if (finish == "MAX_TOKENS") return ProviderResult.Failed(Failure.TRUNCATED, "The reply was cut off")
        val text = (cand["content"] as? JsonObject)?.get("parts")?.jsonArray.orEmpty()
            .mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }.joinToString("")
        return if (text.isBlank()) ProviderResult.Failed(Failure.SERVER, "Empty reply") else ProviderResult.Text(text)
    }

    override suspend fun listModels(): Result<List<ModelChoice>> = runCatching {
        if (key.isBlank()) error("No API key")
        AgentHttp.send(Request.Builder().url("$baseUrl/models?pageSize=200").header("x-goog-api-key", key).get().build()).use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) error(AgentHttp.failure(r.code, body).detail)
            parseModels(body)
        }
    }

    fun parseModels(body: String): List<ModelChoice> =
        AgentHttp.obj(body)?.get("models")?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val methods = (o["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            if ("generateContent" !in methods) return@mapNotNull null
            val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.removePrefix("models/") ?: return@mapNotNull null
            ModelChoice(name, (o["displayName"] as? JsonPrimitive)?.contentOrNull ?: name)
        }
}

/** A local Ollama server on the coach's network (no key; plain HTTP allowed only to private addresses). */
class OllamaProvider(private val baseUrl: String, private val model: String) : ChatProvider {

    fun buildBody(req: AgentRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", false)
        put("format", "json")
        putJsonArray("messages") {
            addJsonObject { put("role", "system"); put("content", req.system + "\n\n" + req.live) }
            req.history.forEach { t -> addJsonObject { put("role", if (t.fromCoach) "user" else "assistant"); put("content", t.text) } }
            addJsonObject { put("role", "user"); put("content", req.prompt) }
        }
    }

    private fun checkBase(): ProviderResult.Failed? =
        if (!AgentHttp.isAllowedBase(baseUrl)) ProviderResult.Failed(Failure.BAD_REQUEST, "Use https, or http to an address on your own network (e.g. http://192.168.1.20:11434)") else null

    override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit): ProviderResult {
        checkBase()?.let { return it }
        if (model.isBlank()) return ProviderResult.Failed(Failure.MODEL, "Pick a model first")
        val request = Request.Builder().url("$baseUrl/api/chat").post(buildBody(req).toString().toRequestBody(AgentHttp.JSON)).build()
        return try {
            AgentHttp.send(request).use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) return AgentHttp.failure(r.code, body)
                parse(body)
            }
        } catch (e: IOException) {
            ProviderResult.Failed(Failure.NETWORK, e.message ?: "Could not reach the Ollama server")
        }
    }

    fun parse(body: String): ProviderResult {
        val o = AgentHttp.obj(body) ?: return ProviderResult.Failed(Failure.SERVER, "Unreadable response")
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { return ProviderResult.Failed(Failure.SERVER, it) }
        if ((o["done_reason"] as? JsonPrimitive)?.contentOrNull == "length") return ProviderResult.Failed(Failure.TRUNCATED, "The reply was cut off")
        val text = ((o["message"] as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull
        return if (text.isNullOrBlank()) ProviderResult.Failed(Failure.SERVER, "Empty reply") else ProviderResult.Text(text)
    }

    override suspend fun listModels(): Result<List<ModelChoice>> = runCatching {
        checkBase()?.let { error(it.detail) }
        AgentHttp.send(Request.Builder().url("$baseUrl/api/tags").get().build()).use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) error(AgentHttp.failure(r.code, body).detail)
            parseModels(body)
        }
    }

    fun parseModels(body: String): List<ModelChoice> =
        AgentHttp.obj(body)?.get("models")?.jsonArray.orEmpty().mapNotNull { el ->
            ((el as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.let { ModelChoice(it) }
        }
}
