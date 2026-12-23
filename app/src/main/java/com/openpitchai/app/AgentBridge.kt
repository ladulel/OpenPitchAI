package com.openpitchai.app

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The Co-Coach's switchboard (Handoff 1.3, 4): sends a prompt with the live context to the coach's own agent,
 * or to the offline engine when none is connected, and turns whatever comes back into a validated
 * [AgentOutcome]. Raw model JSON is never trusted: replies go through [AgentProtocol] (element-wise decode,
 * [Codec.sanitize], repair) before anything reaches the pitch, and then only as a Ghost Diff the coach accepts.
 */
object AgentBridge {

    data class Context(
        /** The drill on the pitch (null when generating for an empty session slot). */
        val exercise: Exercise?,
        val session: Session?,
        val unit: MeasurementUnit,
        val horizontal: Boolean,
        val debriefs: List<Pair<String, String>> = emptyList(),
        val clubNotes: String = "",
        val history: List<ChatTurn> = emptyList()
    )

    fun providerFor(config: AgentConfig, key: String?): ChatProvider? = when (config.provider) {
        null -> null
        AgentProvider.ANTHROPIC -> AnthropicProvider(
            key.orEmpty(), config.model, config.effort,
            // Only a test harness sets a base URL for Claude (a local mock server); the app never shows the field.
            baseUrl = config.baseUrl.takeIf { it.isNotBlank() && AgentHttp.isAllowedBase(it) }
        )
        AgentProvider.OPENAI, AgentProvider.OPENROUTER -> OpenAiCompatibleProvider(config.provider, config.endpoint, key.orEmpty(), config.model)
        AgentProvider.GEMINI -> GeminiProvider(config.endpoint, key.orEmpty(), config.model)
        AgentProvider.OLLAMA -> OllamaProvider(config.endpoint, config.model)
        AgentProvider.GEMINI_NANO -> GeminiNanoProvider()
    }

    fun buildLiveAgentContext(ctx: Context): String =
        TacticalKnowledgeBase.buildLiveAgentContext(ctx.unit, ctx.session, ctx.exercise, ctx.debriefs, ctx.clubNotes)

    /** A request for a whole session plan: long output, streamed where the provider supports it. */
    fun wantsSession(prompt: String): Boolean {
        val p = prompt.lowercase()
        return Regex("\\bsession\\b").containsMatchIn(p) && Regex("\\b(plan|build|create|make|design|full|whole|\\d+\\s*(min|minute))").containsMatchIn(p)
    }

    suspend fun send(
        prompt: String,
        ctx: Context,
        config: AgentConfig,
        key: String?,
        provider: ChatProvider? = providerFor(config, key),
        forceSession: Boolean = false,
        onProgress: (Int) -> Unit = {}
    ): AgentOutcome {
        val offline = { DrillParser.respond(prompt, ctx.exercise, ctx.unit, ctx.horizontal, ctx.clubNotes) }
        val p = config.provider ?: return offline()
        val source = config.badge()
        if (provider == null) return offline()
        if (p == AgentProvider.GEMINI_NANO) {
            // Nano is too small to write reliable geometry: the offline engine draws, Nano talks.
            val drawn = offline()
            if (drawn.kind != ReplyKind.CHAT_ONLY) return drawn.copy(note = "Drawn by the offline engine; Gemini Nano answers questions.")
        }
        val req = AgentRequest(
            system = TacticalKnowledgeBase.systemPrompt(),
            live = buildLiveAgentContext(ctx),
            history = ctx.history.takeLast(12),
            prompt = if (forceSession) "$prompt\n\n(Reply with actionType SESSION: a complete session plan.)" else prompt,
            long = forceSession || wantsSession(prompt)
        )
        return when (val r = provider.complete(req, onProgress)) {
            is ProviderResult.Text -> interpretReply(r.text, ctx, source, r.note)
            is ProviderResult.Refused -> AgentOutcome(
                ReplyKind.CHAT_ONLY,
                "The agent declined this request${r.explanation?.let { ": $it" } ?: "."} Nothing on the pitch changed.",
                source = source, failed = true
            )
            is ProviderResult.Failed -> {
                if (r.reason == Failure.NETWORK) {
                    val drawn = offline()
                    if (drawn.kind != ReplyKind.CHAT_ONLY) return drawn.copy(note = "Couldn't reach ${p.short}, so the offline engine drew this.")
                }
                AgentOutcome(ReplyKind.CHAT_ONLY, friendly(p, r), source = source, failed = true)
            }
        }
    }

    /** Turns a provider's text into an outcome. Exposed for tests: the whole validation path without a network. */
    fun interpretReply(text: String, ctx: Context, source: String, note: String? = null): AgentOutcome {
        val reply = AgentProtocol.decode(text)
            ?: return AgentOutcome(
                ReplyKind.CHAT_ONLY, text.trim().take(1500).ifEmpty { "(empty reply)" }, source = source,
                note = listOfNotNull(note, "The reply wasn't in the app's format, so the pitch was left alone.").joinToString(" ")
            )
        val notes = listOfNotNull(note, reply.dropped.takeIf { it > 0 }?.let { "$it item${if (it == 1) "" else "s"} the agent sent did not fit the format and were left out." })
            .joinToString(" ").ifEmpty { null }
        val msg = reply.message.ifBlank {
            when (reply.kind) {
                ReplyKind.EXERCISE -> "Here's a drill."; ReplyKind.PATCH -> "Here's the change."; ReplyKind.SESSION -> "Here's a session plan."; else -> "…"
            }
        }
        return when (reply.kind) {
            ReplyKind.CHAT_ONLY -> AgentOutcome(ReplyKind.CHAT_ONLY, msg, source = source, note = notes)
            ReplyKind.EXERCISE -> {
                val ex = reply.exercise!!
                val base = ctx.exercise
                val g = ex.graphic.copy(
                    displayUnit = ctx.unit,
                    homeKit = ex.graphic.homeKit ?: base?.graphic?.homeKit,
                    awayKit = ex.graphic.awayKit ?: base?.graphic?.awayKit,
                    neutralKit = ex.graphic.neutralKit ?: base?.graphic?.neutralKit
                )
                val (spaced, rep) = Spacing.enforce(g)
                AgentOutcome(ReplyKind.EXERCISE, msg, proposal = ex.copy(id = base?.id ?: newId("ex"), parentExerciseId = null, graphic = spaced), source = source, note = join(notes, rep.note))
            }
            ReplyKind.PATCH -> {
                val base = ctx.exercise ?: Exercise(graphic = Graphic.blank(horizontal = ctx.horizontal))
                val (spaced, rep) = Spacing.settle(base.graphic, AgentProtocol.applyPatch(base.graphic, reply.patch!!))
                AgentOutcome(ReplyKind.PATCH, msg, proposal = base.copy(graphic = spaced), source = source, note = join(notes, rep.note))
            }
            ReplyKind.SESSION -> {
                val session = AgentProtocol.freshIds(reply.session!!)
                var tight: String? = null
                val spaced = session.copy(exercises = session.exercises.map { ex ->
                    val (g, rep) = Spacing.enforce(ex.graphic)
                    if (rep.crowded && tight == null) tight = "\"${ex.title ?: "One drill"}\": ${rep.note}"
                    ex.copy(graphic = g)
                })
                AgentOutcome(ReplyKind.SESSION, msg, session = spaced, source = source, note = join(notes, tight))
            }
        }
    }

    private fun join(a: String?, b: String?) = listOfNotNull(a, b).joinToString(" ").ifEmpty { null }

    fun friendly(p: AgentProvider, r: ProviderResult.Failed): String = when (r.reason) {
        Failure.NO_KEY -> "Add your ${p.label} key in Connect agent first."
        Failure.AUTH -> "${p.label} rejected the key. Check it in Connect agent."
        Failure.RATE_LIMIT -> "${p.label}: ${r.detail}"
        Failure.MODEL -> "${r.detail}. Pick another model in Connect agent."
        Failure.NETWORK -> "Couldn't reach ${p.label}. Check the connection; the offline engine still works without one."
        Failure.SERVER -> "${p.label} had a problem: ${r.detail}"
        Failure.TRUNCATED -> "${r.detail}. Try asking for something smaller."
        Failure.BLOCKED -> "${p.label} blocked the reply."
        Failure.BAD_REQUEST, Failure.UNSUPPORTED -> r.detail
    }

    /** Lists the provider's models: the "Test connection" check. */
    suspend fun testConnection(config: AgentConfig, key: String?): Result<List<ModelChoice>> =
        providerFor(config, key)?.listModels() ?: Result.success(emptyList())

    /** Local, deterministic facts about an exercise (no AI call). */
    fun auditExercise(exercise: Exercise): String {
        val g = exercise.graphic
        val layout = PitchLayout.of(g)
        val areaYd2 = ((layout.right - layout.left) / layout.upy) * ((layout.bottom - layout.top) / layout.upy)
        val perPlayer = if (g.players.isEmpty()) "n/a" else "${(areaYd2 / g.players.size).toInt()} sq yd"
        return "Players: ${g.players.size} (space per player on ${g.pitch.label}: $perPlayer). Equipment: ${g.equipment.size}. Lines: ${g.lines.size}. Zones: ${g.zones.size}."
    }
}

/** One line of a Co-Coach conversation, kept per exercise or per session. */
@Serializable
data class ChatEntry(
    val fromCoach: Boolean,
    val text: String,
    val timeMs: Long = System.currentTimeMillis(),
    val kind: String = ReplyKind.CHAT_ONLY.name,
    val source: String = "",
    /** What the coach did with a suggestion: Accepted, Saved as progression, Rejected, or null while open. */
    val outcome: String? = null,
    val note: String? = null,
    val failed: Boolean = false
)

/**
 * Chat threads in app-private storage (files/agent_chats), separate from the library: never exported,
 * never inside .openpitchai files. No keys are ever written here.
 */
class ChatStore(private val dir: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "agent_chats"))
    init { dir.mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    private fun file(scope: String) = File(dir, scope.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64).ifEmpty { "default" } + ".json")

    fun load(scope: String): List<ChatEntry> = runCatching {
        file(scope).takeIf { it.exists() }?.readText()?.let { json.decodeFromString<List<ChatEntry>>(it) }
    }.getOrNull().orEmpty()

    fun save(scope: String, entries: List<ChatEntry>) {
        val f = file(scope)
        if (entries.isEmpty()) { f.delete(); return }
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(json.encodeToString(entries.takeLast(MAX)))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun clear(scope: String) { file(scope).delete() }

    companion object { const val MAX = 100 }
}

fun List<ChatEntry>.toTurns(): List<ChatTurn> = filter { !it.failed }.map { ChatTurn(it.fromCoach, it.text) }
