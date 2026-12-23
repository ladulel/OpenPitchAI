package com.openpitchai.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * App-wide Co-Coach state: which agent is connected, the coach's club notes, and the chat threads.
 * The key never sits in Compose state; it is read from [KeyVault] only when a request is built.
 */
@Stable
class AgentHub(
    private val vault: KeyVault,
    private val chats: ChatStore,
    private val prefs: AppPrefs?,
    /** Recent debriefs (title, notes), newest first: what the agent learns from past sessions. */
    private val debriefSource: () -> List<Pair<String, String>> = { emptyList() }
) {
    var config by mutableStateOf(prefs?.agent ?: AgentConfig()); private set
    var clubNotes by mutableStateOf(prefs?.clubNotes ?: ""); private set
    /** Set once AICore answers; Gemini Nano is offered only when true. */
    var nanoSupported by mutableStateOf(false)
    /** Bumped when a thread changes, so open chat views reload. */
    var chatVersion by mutableIntStateOf(0); private set

    val badge get() = config.badge()
    val isOffline get() = config.isOffline
    fun hasKey(p: AgentProvider) = vault.has(p)
    fun keyHint(p: AgentProvider) = vault.hint(p)

    fun connect(cfg: AgentConfig, newKey: String?) {
        if (cfg.provider != null && newKey != null && newKey.isNotBlank()) vault.put(cfg.provider, newKey)
        config = cfg
        prefs?.agent = cfg
    }

    fun removeKey(p: AgentProvider) {
        vault.remove(p)
        if (config.provider == p) connect(AgentConfig(), null)
    }

    fun saveClubNotes(text: String) { clubNotes = text.take(4000); prefs?.clubNotes = clubNotes }

    fun thread(scope: String): List<ChatEntry> = chats.load(scope)
    fun clearThread(scope: String) { chats.clear(scope); chatVersion++ }

    /** Marks the newest open suggestion in [scope] with what the coach did with it. */
    fun resolve(scope: String, outcome: String) {
        val list = chats.load(scope).toMutableList()
        val i = list.indexOfLast { !it.fromCoach && it.kind != ReplyKind.CHAT_ONLY.name && it.outcome == null }
        if (i >= 0) { list[i] = list[i].copy(outcome = outcome); chats.save(scope, list); chatVersion++ }
    }

    /** Tests the connection with a key that may not be saved yet. */
    suspend fun test(cfg: AgentConfig, typedKey: String?): Result<List<ModelChoice>> {
        val key = typedKey?.takeIf { it.isNotBlank() } ?: cfg.provider?.let { vault.get(it) }
        return AgentBridge.testConnection(cfg, key)
    }

    /**
     * Sends [prompt] about [exercise] / [session] and records both sides in the [scope] thread.
     * Never throws: failures come back as a CHAT_ONLY outcome with [AgentOutcome.failed] set.
     */
    suspend fun ask(
        prompt: String,
        scope: String,
        exercise: Exercise?,
        session: Session?,
        unit: MeasurementUnit,
        horizontal: Boolean,
        forceSession: Boolean = false,
        onProgress: (Int) -> Unit = {}
    ): AgentOutcome {
        val history = chats.load(scope)
        val cfg = config
        val ctx = AgentBridge.Context(
            exercise = exercise, session = session, unit = unit, horizontal = horizontal,
            debriefs = runCatching(debriefSource).getOrDefault(emptyList()), clubNotes = clubNotes,
            history = history.toTurns()
        )
        val key = cfg.provider?.takeIf { it.needsKey }?.let { vault.get(it) }
        val out = try {
            AgentBridge.send(prompt, ctx, cfg, key, forceSession = forceSession, onProgress = onProgress)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AgentOutcome(ReplyKind.CHAT_ONLY, "Something went wrong: ${e.message?.take(160) ?: e.javaClass.simpleName}. Nothing on the pitch changed.", source = cfg.badge(), failed = true)
        }
        chats.save(scope, history + ChatEntry(true, prompt.take(2000)) + ChatEntry(
            fromCoach = false, text = out.message.take(4000), kind = out.kind.name, source = out.source, note = out.note, failed = out.failed
        ))
        chatVersion++
        return out
    }
}
