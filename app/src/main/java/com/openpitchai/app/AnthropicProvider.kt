package com.openpitchai.app

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.NotFoundException
import com.anthropic.errors.PaymentRequiredException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.helpers.BetaMessageAccumulator
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive
import com.anthropic.models.beta.messages.MessageCreateParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.time.Duration

/**
 * Anthropic Claude through the official Java SDK (com.anthropic:anthropic-java), which builds and runs on
 * Android minSdk 26. Per the claude-api guidance: default model Claude Opus 5.5, adaptive thinking with an
 * explicit effort, JSON via structured outputs (output_config.format, no forced tool_choice, no prefill, no
 * temperature / top_p), stop_reason checked before content (refusal handled), server-side fallbacks enabled,
 * and streaming for long session plans.
 */
class AnthropicProvider(
    private val key: String,
    private val model: String,
    private val effort: String = "high",
    /** Only for tests (MockWebServer); null means the real API. */
    private val baseUrl: String? = null
) : ChatProvider {

    companion object {
        const val DEFAULT_MODEL = "claude-opus-5-5"
        const val MAX_TOKENS = 16_000L
        const val MAX_TOKENS_STREAMING = 64_000L
        val EFFORTS = listOf("low", "medium", "high")

        private val schema: BetaJsonOutputFormat.Schema by lazy {
            BetaJsonOutputFormat.Schema.builder().apply {
                @Suppress("UNCHECKED_CAST")
                (AgentSchema.toPlain(AgentSchema.reply) as Map<String, Any?>).forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) }
            }.build()
        }
    }

    private val client: AnthropicClient by lazy {
        AnthropicOkHttpClient.builder()
            .apply { if (baseUrl != null) baseUrl(baseUrl) }
            .apiKey(key)
            .maxRetries(2)
            .timeout(Duration.ofMinutes(10))
            .build()
    }

    val modelId get() = model.ifBlank { DEFAULT_MODEL }

    fun buildParams(req: AgentRequest): MessageCreateParams {
        val b = MessageCreateParams.builder()
            .model(modelId)
            .maxTokens(if (req.long) MAX_TOKENS_STREAMING else MAX_TOKENS)
            // The manual and dictionary are identical on every call: cache them; the live drill follows uncached.
            .systemOfBetaTextBlockParams(
                listOf(
                    BetaTextBlockParam.builder().text(req.system).cacheControl(BetaCacheControlEphemeral.builder().build()).build(),
                    BetaTextBlockParam.builder().text(req.live).build()
                )
            )
            .thinking(BetaThinkingConfigAdaptive.builder().build())
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.of(effort.takeIf { it in EFFORTS } ?: "high"))
                    .format(BetaJsonOutputFormat.builder().schema(schema).build())
                    .build()
            )
            // Server-side fallbacks: a refused request is retried on a fallback model chosen by refusal category.
            .fallbacksDefault()
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
        // Text-only history, alternating roles, starting with the coach.
        val turns = ArrayList<ChatTurn>()
        for (t in req.history.dropWhile { !it.fromCoach }) {
            if (turns.isNotEmpty() && turns.last().fromCoach == t.fromCoach) turns[turns.size - 1] = t.copy(text = turns.last().text + "\n\n" + t.text)
            else turns += t
        }
        if (turns.lastOrNull()?.fromCoach == true) turns.removeAt(turns.size - 1)
        turns.forEach { if (it.fromCoach) b.addUserMessage(it.text) else b.addAssistantMessage(it.text) }
        b.addUserMessage(req.prompt)
        return b.build()
    }

    /** Checks stop_reason before reading content. */
    fun interpret(msg: BetaMessage): ProviderResult {
        val reason = msg.stopReason().orElse(null)
        if (reason == BetaStopReason.REFUSAL) {
            val d = msg.stopDetails().orElse(null)
            return ProviderResult.Refused(d?.explanation()?.orElse(null), d?.category()?.orElse(null)?.toString())
        }
        if (reason == BetaStopReason.MAX_TOKENS) return ProviderResult.Failed(Failure.TRUNCATED, "The reply hit the length limit before it finished")
        if (reason == BetaStopReason.MODEL_CONTEXT_WINDOW_EXCEEDED) return ProviderResult.Failed(Failure.TRUNCATED, "The conversation is too long; clear the chat and try again")
        val text = msg.content().mapNotNull { block -> block.text().orElse(null)?.text() }.joinToString("")
        if (text.isBlank()) return ProviderResult.Failed(Failure.SERVER, "Empty reply")
        val served = msg.model().asString()
        val note = if (served.isNotBlank() && !served.startsWith(modelId)) "Answered by ${AgentConfig.prettyModel(served)} (fallback)" else null
        return ProviderResult.Text(text, note)
    }

    override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit): ProviderResult {
        if (key.isBlank()) return ProviderResult.Failed(Failure.NO_KEY, "No API key saved")
        val params = buildParams(req)
        return guarded {
            runInterruptible(Dispatchers.IO) {
                if (!req.long) interpret(client.beta().messages().create(params))
                else client.beta().messages().createStreaming(params).use { stream ->
                    val acc = BetaMessageAccumulator.create()
                    var chars = 0
                    for (event in stream) {
                        acc.accumulate(event)
                        event.contentBlockDelta().ifPresent { d ->
                            d.delta().text().ifPresent { t -> chars += t.text().length; onProgress(chars) }
                        }
                    }
                    interpret(acc.message())
                }
            }
        }
    }

    override suspend fun listModels(): Result<List<ModelChoice>> {
        if (key.isBlank()) return Result.failure(IllegalStateException("No API key"))
        return try {
            Result.success(runInterruptible(Dispatchers.IO) {
                client.models().list().autoPager().take(100).map { ModelChoice(it.id(), it.displayName()) }
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException((mapError(e) as? ProviderResult.Failed)?.detail ?: "Could not list models"))
        }
    }

    private suspend fun guarded(block: suspend () -> ProviderResult): ProviderResult = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        mapError(e)
    }

    private fun mapError(e: Exception): ProviderResult = when (e) {
        is UnauthorizedException, is PermissionDeniedException -> ProviderResult.Failed(Failure.AUTH, "Anthropic rejected the key")
        is NotFoundException -> ProviderResult.Failed(Failure.MODEL, "Model \"$modelId\" was not found for this key")
        is RateLimitException -> ProviderResult.Failed(Failure.RATE_LIMIT, "Rate limited; try again in a moment")
        is PaymentRequiredException -> ProviderResult.Failed(Failure.RATE_LIMIT, "The account has no credit left")
        is BadRequestException -> ProviderResult.Failed(Failure.BAD_REQUEST, e.message?.take(240) ?: "Bad request")
        is AnthropicServiceException -> ProviderResult.Failed(if (e.statusCode() >= 500) Failure.SERVER else Failure.BAD_REQUEST, "Anthropic error ${e.statusCode()}")
        is AnthropicIoException -> ProviderResult.Failed(Failure.NETWORK, "Could not reach Anthropic")
        else -> ProviderResult.Failed(Failure.SERVER, e.message?.take(200) ?: e.javaClass.simpleName)
    }
}
