package com.openpitchai.app.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * How a relay delivers news (docs/SYNC_PROTOCOL.md 9.6). A relay on a host that cannot hold connections open answers
 * `GET /v1/config` with `{push: "poll", pollMs}`; everything else, including a relay with no /v1/config, is `live`.
 * A port of web/src/sync/pushmode.ts.
 */
data class PushConfig(val push: String, val pollMs: Long) {
    val isPoll get() = push == "poll"
    companion object {
        const val DEFAULT_POLL_MS = 4000L
        val LIVE = PushConfig("live", DEFAULT_POLL_MS)

        /** Anything unreadable, missing or unknown means today's behaviour: live. [pollMs] is clamped to 1..60 s. */
        fun parse(json: JsonElement?): PushConfig {
            val o = json as? JsonObject ?: return LIVE
            if (o["push"]?.jsonPrimitive?.contentOrNull != "poll") return LIVE
            val n = o["pollMs"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            val ms = if (n != null && n.isFinite() && n > 0) Math.round(n).coerceIn(1000L, 60_000L) else DEFAULT_POLL_MS
            return PushConfig("poll", ms)
        }
    }
}

/** What is kept per relay, across restarts. */
@Serializable
data class PushMemo(val push: String, val pollMs: Long, val at: Long) {
    fun config() = if (push == "poll") PushConfig("poll", pollMs.coerceIn(1000L, 60_000L)) else PushConfig.LIVE
}

interface PushConfigStore {
    fun get(base: String): PushMemo?
    fun put(base: String, m: PushMemo)
}

class MemoryPushConfigStore : PushConfigStore {
    private val map = java.util.concurrent.ConcurrentHashMap<String, PushMemo>()
    override fun get(base: String) = map[base]
    override fun put(base: String, m: PushMemo) { map[base] = m }
}

class PushModes(
    private val api: RelayApi,
    private val store: PushConfigStore,
    private val now: () -> Long = System::currentTimeMillis,
    /** Refreshes a cached answer in the background (default: a thread). Tests run it inline. */
    private val background: (() -> Unit) -> Unit = { Thread(it, "pushmode-refresh").apply { isDaemon = true }.start() }
) {
    /** The answer kept for [base], if any. */
    fun cached(base: String): PushConfig? = store.get(base)?.config()

    /**
     * Asks the relay. Never throws: a 404, a bad body or an unknown mode means live; a 5xx, 429 or a network error says
     * nothing new, so it returns what was kept (or null). Blocking; call it off the main thread. About 8 s at most.
     */
    fun fetch(base: String): PushConfig? {
        if (!SyncLinks.allowedRelay(base)) return cached(base)
        return try {
            val client = api.http.newBuilder().callTimeout(FETCH_TIMEOUT_S, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url("$base/v1/config").header("Cache-Control", "no-store").build()).execute().use { res ->
                if (res.code >= 500 || res.code == 429) return cached(base)
                val cfg = if (!res.isSuccessful) PushConfig.LIVE
                else try { PushConfig.parse(SyncJson.lenient.parseToJsonElement(res.body?.string().orEmpty())) } catch (_: Exception) { PushConfig.LIVE }
                store.put(base, PushMemo(cfg.push, cfg.pollMs, now()))
                cfg
            }
        } catch (_: Exception) { cached(base) }
    }

    /**
     * The mode to start with. A cached answer is used at once (and refreshed in the background when it is old), so a
     * slow host does not delay start-up. With none, one fetch is awaited; no answer means live.
     */
    fun resolve(base: String): PushConfig {
        val m = store.get(base)
        if (m != null) {
            if (now() - m.at > FRESH_MS) background { fetch(base) }
            return m.config()
        }
        return fetch(base) ?: PushConfig.LIVE
    }

    /** A fresh answer (on a reconnect); falls back to whatever is known. */
    fun refresh(base: String): PushConfig = fetch(base) ?: cached(base) ?: PushConfig.LIVE

    companion object {
        const val FRESH_MS = 10 * 60 * 1000L
        const val FETCH_TIMEOUT_S = 8L
    }
}
