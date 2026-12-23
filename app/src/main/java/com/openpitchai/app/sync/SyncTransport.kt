package com.openpitchai.app.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import kotlin.random.Random

enum class TransportName(val wire: String) { WS("ws"), SSE("sse"), POLL("poll") }

interface TransportEvents {
    fun onMessage(base: String, m: PushMessage)
    fun onState(base: String, state: String, transport: TransportName?)
}

/**
 * The push channel to one relay (docs/SYNC_PROTOCOL.md section 9): WebSocket, then Server-Sent Events, then
 * long-poll. Every subscription on this relay rides one connection. The working transport is remembered for 24 h;
 * after 10 minutes on a fallback the better ones are probed again. Reconnects back off 1..30 s with jitter and
 * resubscribe with the stored `since`/`rev`, so nothing is missed.
 */
class RelayConnection(
    val base: String,
    private val api: RelayApi,
    private val subs: () -> List<Sub>,
    private val ev: TransportEvents,
    private val memo: TransportMemoStore,
    private val forced: TransportName? = null,
    /** How this relay delivers news (9.6): `poll` means short polls and no WebSocket, SSE or held request. */
    private val pushModes: PushModes = PushModes(api, MemoryPushConfigStore()),
    /** True while a join or approve screen is waiting: poll mode then asks about every 1.75 s. */
    private val fast: () -> Boolean = { false }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var current: TransportName? = null
    @Volatile private var ws: WebSocket? = null
    @Volatile private var runJob: Job? = null
    @Volatile private var pollLoop: PollLoop? = null
    private val modeChanged = Channel<Unit>(Channel.CONFLATED)
    private var attempt = 0

    val transport get() = current

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch { run() }
    }

    fun stop() { scope.cancel(); ws?.cancel(); ev.onState(base, "offline", null) }

    /** Poll mode: ask now (a local edit, a join, an approve, a share). Does nothing on a live relay, where push does it. */
    fun nudge() { pollLoop?.nudge() }

    /** The coach touched the screen (poll mode slows down after a minute without one). */
    fun activity() { pollLoop?.activity() }

    /** True while this relay is served by short polling. */
    val polling get() = pollLoop != null

    /** Subscriptions changed: WebSocket re-sends hello; SSE and polls reconnect at once with the new set. */
    fun resubscribe() {
        if (pollLoop != null) { pollLoop?.nudge(); return }
        val socket = ws
        if (socket != null && current == TransportName.WS) { socket.send(hello(subs())); return }
        restartNow()
    }

    /** The network came back: drop whatever is open and connect again without waiting. */
    fun restartNow() {
        if (pollLoop != null) { scope.launch { recheckMode() }; return }  // poll mode: re-read the mode, then poll at once
        runJob?.cancel(); ws?.cancel(); attempt = 0; wake.trySend(Unit)
    }

    /** Poll mode: the relay's mode is read again on a reconnect. A change of mode rebuilds the connection. */
    private fun recheckMode() {
        val cfg = pushModes.refresh(base)
        if (!cfg.isPoll) modeChanged.trySend(Unit) else pollLoop?.nudge()
    }

    private suspend fun run() {
        while (scope.isActive) {
            if (subs().isEmpty()) { ev.onState(base, "offline", null); wake.receive(); continue }
            ev.onState(base, "connecting", current)
            val cfg = withContext(Dispatchers.IO) { pushModes.resolve(base) }
            if (cfg.isPoll) {
                runPollMode(cfg)
                ev.onState(base, "connecting", null)
                continue
            }
            val order = forced?.let { listOf(it) } ?: TransportName.entries
            val remembered = if (forced == null) memo.get(base)?.takeIf { System.currentTimeMillis() - it.at < 24 * 3600_000L }?.t else null
            val list = remembered?.let { r -> order.dropWhile { it.wire != r } }?.ifEmpty { order } ?: order
            var wasLive = false
            var liveFor = 0L
            for (t in list) {
                val started = System.currentTimeMillis()
                val result = CompletableDeferred<Boolean>()
                val job = scope.launch { runTransport(t, result) }
                runJob = job
                val live = result.await()
                if (live) {
                    wasLive = true
                    job.join()
                    liveFor = System.currentTimeMillis() - started
                    current = null
                    break
                } else job.cancel()
            }
            if (wasLive && liveFor > 60_000) attempt = 0 else attempt++
            ev.onState(base, "connecting", null)
            val wait = jitter(BACKOFF[(attempt - 1).coerceIn(0, BACKOFF.size - 1)])
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    // ---- poll mode (9.6): short polls on a schedule, nothing held open ----

    /** Returns when the relay has gone back to live mode (or the connection is stopped). */
    private suspend fun runPollMode(cfg: PushConfig) = coroutineScope {
        var checkedAt = System.currentTimeMillis()
        val loop = PollLoop(
            this,
            pollOnce = { withContext(Dispatchers.IO) { pollOnce(0) } },
            pollMs = { pushModes.cached(base)?.pollMs ?: cfg.pollMs },
            fast = fast,
            onResult = { ok, _ ->
                if (ok) {
                    if (current != TransportName.POLL) { current = TransportName.POLL; ev.onState(base, "live", TransportName.POLL) }
                    // A relay moved from poll to live is noticed here at the latest ten minutes later.
                    if (System.currentTimeMillis() - checkedAt > PushModes.FRESH_MS) { checkedAt = System.currentTimeMillis(); scope.launch { recheckMode() } }
                } else if (current == TransportName.POLL || current == null) {
                    current = null; ev.onState(base, "connecting", null)
                }
            }
        )
        pollLoop = loop
        modeChanged.tryReceive()
        loop.start()
        try { modeChanged.receive() } finally { loop.stop(); pollLoop = null; current = null }
    }

    private suspend fun runTransport(t: TransportName, live: CompletableDeferred<Boolean>) {
        try {
            when (t) {
                TransportName.WS -> runWs(live)
                TransportName.SSE -> runSse(live)
                TransportName.POLL -> runPoll(live)
            }
        } catch (_: Exception) {
        } finally {
            if (!live.isCompleted) live.complete(false)
            if (current == t) current = null
        }
    }

    private fun becameLive(t: TransportName, live: CompletableDeferred<Boolean>) {
        current = t
        if (forced == null) memo.put(base, TransportMemo(t.wire, System.currentTimeMillis()))
        ev.onState(base, "live", t)
        live.complete(true)
        if (t != TransportName.WS && forced == null) {
            // Probe a better transport again after 10 minutes on a fallback.
            val me = runJob
            scope.launch { delay(10 * 60_000L); if (runJob === me) { memo.remove(base); restartNow() } }
        }
    }

    // ---- WebSocket (9.1) ----

    private suspend fun runWs(live: CompletableDeferred<Boolean>) {
        val closed = CompletableDeferred<Unit>()
        val url = base.replaceFirst(Regex("^http"), "ws") + "/v1/ws"
        var lastSeen = System.currentTimeMillis()
        val socket = api.http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(hello(subs())) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                lastSeen = System.currentTimeMillis()
                val m = try { SyncJson.lenient.decodeFromString(PushMessage.serializer(), text) } catch (_: Exception) { return }
                when (m.t) {
                    "welcome" -> { api.noteServerTime(base, m.serverTime); ws = webSocket; becameLive(TransportName.WS, live) }
                    "ping" -> webSocket.send("""{"t":"pong"}""")
                    "sync", "error" -> ev.onMessage(base, m)
                }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.complete(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { closed.complete(Unit) }
        })
        try {
            if (withTimeoutOrNull(5_000) { select { live.onAwait { true }; closed.onAwait { false } } } != true) { socket.cancel(); return }
            while (!closed.isCompleted) {
                if (withTimeoutOrNull(10_000) { closed.await() } != null) break
                if (System.currentTimeMillis() - lastSeen > 60_000) { socket.cancel(); break }
            }
        } finally {
            if (ws === socket) ws = null
            socket.cancel()
        }
    }

    // ---- Server-Sent Events (9.2) ----

    private suspend fun runSse(live: CompletableDeferred<Boolean>) {
        val body = buildJsonObject { put("subs", subsJson(subs())) }
        val ticket = api.callObj(base, "POST", "/v1/stream-ticket", body)["ticket"]?.jsonPrimitive?.contentOrNull ?: return
        val client = api.http.newBuilder().readTimeout(45, TimeUnit.SECONDS).build()
        val call = client.newCall(Request.Builder().url("$base/v1/sse?ticket=${SyncLinks.encode(ticket)}").header("Accept", "text/event-stream").build())
        val readyTimer = scope.launch { delay(6_000); if (!live.isCompleted) call.cancel() }
        try {
            call.execute().use { res ->
                if (!res.isSuccessful) return
                val src = res.body?.source() ?: return
                var event = "message"; val data = StringBuilder()
                while (true) {
                    val line = src.readUtf8Line() ?: break
                    when {
                        line.isEmpty() -> {
                            if (data.isNotEmpty()) {
                                val text = data.toString()
                                if (event == "ready") {
                                    val t = runCatching { SyncJson.lenient.parseToJsonElement(text).jsonObject["serverTime"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                                    api.noteServerTime(base, t); becameLive(TransportName.SSE, live)
                                } else if (event == "sync" || event == "error") {
                                    runCatching { SyncJson.lenient.decodeFromString(PushMessage.serializer(), text) }.getOrNull()?.let { ev.onMessage(base, it) }
                                }
                            }
                            event = "message"; data.clear()
                        }
                        line.startsWith(":") -> Unit
                        line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> { if (data.isNotEmpty()) data.append('\n'); data.append(line.removePrefix("data:").trimStart()) }
                    }
                }
            }
        } finally { readyTimer.cancel(); call.cancel() }
    }

    // ---- long-poll (9.3) ----

    private suspend fun runPoll(live: CompletableDeferred<Boolean>) {
        pollOnce(0)
        becameLive(TransportName.POLL, live)
        while (scope.isActive) {
            val started = System.currentTimeMillis()
            pollOnce(25)
            // A long-poll that comes back at once (a relay that holds nothing) must not become a tight loop.
            if (System.currentTimeMillis() - started < 1000) delay(PollSchedule.jitter(PollSchedule.FAST_MS))
        }
    }

    /** One poll of every subscription, 20 at a time (the relay's limit). */
    private fun pollOnce(wait: Int) {
        for (chunk in subs().chunked(MAX_SUBS_PER_POLL)) pollChunk(chunk, wait)
    }

    private fun pollChunk(list: List<Sub>, wait: Int) {
        val r = api.call(base, "POST", "/v1/poll", buildJsonObject { put("subs", subsJson(list)); put("wait", wait) }, readTimeoutS = wait + 15L)
            ?.jsonObject ?: return
        api.noteServerTime(base, r["serverTime"]?.jsonPrimitive?.contentOrNull)
        for (el in r["subs"]?.jsonArray.orEmpty()) {
            val o = el.jsonObject
            val err = o["error"]?.jsonPrimitive?.contentOrNull
            val sid = o["sid"]?.jsonPrimitive?.contentOrNull ?: continue
            if (err != null) ev.onMessage(base, PushMessage("error", sid, error = err))
            else {
                val m = SyncJson.lenient.decodeFromJsonElement(PushMessage.serializer(), JsonObject(o + ("t" to JsonPrimitive("sync"))))
                ev.onMessage(base, m)
            }
        }
    }

    private fun subsJson(list: List<Sub>) = JsonArray(list.map { SyncJson.lenient.encodeToJsonElement(Sub.serializer(), it) })
    private fun hello(list: List<Sub>) = buildJsonObject { put("t", "hello"); put("v", 1); put("subs", subsJson(list)) }.toString()

    companion object {
        private const val MAX_SUBS_PER_POLL = 20
        private val BACKOFF = longArrayOf(1000, 2000, 4000, 8000, 16000, 30000)
        private fun jitter(ms: Long) = (ms * (0.8 + Random.nextDouble() * 0.4)).toLong()
    }
}

interface TransportMemoStore {
    fun get(base: String): TransportMemo?
    fun put(base: String, m: TransportMemo)
    fun remove(base: String)
}
