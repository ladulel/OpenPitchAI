package com.openpitchai.app

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.CancellationException

/**
 * Gemini Nano on the phone through ML Kit's GenAI Prompt API (AICore). Offered only when [status] reports the
 * model available or downloadable, so it is hidden on emulators and unsupported phones. Nano's context is small,
 * so it gets a compact prompt and answers coaching questions; drawing stays with the offline engine.
 */
class GeminiNanoProvider : ChatProvider {

    companion object {
        /** Set once at launch; ML Kit itself is only initialised when Nano is first checked or used. */
        @Volatile var appContext: android.content.Context? = null

        private fun ensureMlKit(): Boolean {
            val c = appContext ?: return false
            com.google.mlkit.common.sdkinternal.MlKitContext.initializeIfNeeded(c)
            return true
        }

        /** True when this device can run Gemini Nano (now or after a download). */
        suspend fun isSupported(): Boolean = try {
            if (!ensureMlKit()) false else {
            val s = Generation.getClient().checkStatus()
            s == FeatureStatus.AVAILABLE || s == FeatureStatus.DOWNLOADABLE || s == FeatureStatus.DOWNLOADING
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }

        fun compactPrompt(req: AgentRequest): String = buildString {
            appendLine("You are a soccer coaching assistant inside a session-planning app. Answer in at most 120 words, plain language.")
            appendLine(req.live.lines().filterNot { it.startsWith("Drill JSON:") }.joinToString("\n").take(1500))
            req.history.takeLast(4).forEach { appendLine((if (it.fromCoach) "Coach: " else "Assistant: ") + it.text.take(300)) }
            append("Coach: ").append(req.prompt.take(600)).appendLine().append("Assistant:")
        }
    }

    override suspend fun listModels(): Result<List<ModelChoice>> =
        if (isSupported()) Result.success(listOf(ModelChoice("gemini-nano", "Gemini Nano"))) else Result.failure(IllegalStateException("Gemini Nano is not available on this phone"))

    override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit): ProviderResult = try {
        if (!ensureMlKit()) throw IllegalStateException("Gemini Nano is not available")
        val model = Generation.getClient()
        val text = model.generateContent(compactPrompt(req)).candidates.firstOrNull()?.text.orEmpty().trim()
        if (text.isEmpty()) ProviderResult.Failed(Failure.SERVER, "Gemini Nano returned nothing")
        // Nano answers in prose; wrap it in the contract so it goes through the same validation as every reply.
        else ProviderResult.Text(kotlinx.serialization.json.buildJsonObject {
            put("actionType", kotlinx.serialization.json.JsonPrimitive("CHAT_ONLY")); put("message", kotlinx.serialization.json.JsonPrimitive(text))
        }.toString())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        ProviderResult.Failed(Failure.UNSUPPORTED, e.message?.take(200) ?: "Gemini Nano is not available")
    }
}
