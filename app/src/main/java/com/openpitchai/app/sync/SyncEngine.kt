package com.openpitchai.app.sync

import com.openpitchai.app.Codec
import com.openpitchai.app.Exercise
import com.openpitchai.app.FileKind
import com.openpitchai.app.OpenPitchFile
import com.openpitchai.app.Session
import com.openpitchai.app.newId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.random.Random

/** One library entry as sync sees it: kind is "session" or "exercise"; [updatedAt] is ISO-8601 UTC. */
data class LocalRecord(val kind: String, val id: String, val updatedAt: String, val exercise: Exercise? = null, val session: Session? = null) {
    val title get() = exercise?.displayTitle ?: session?.displayTitle ?: "Untitled"
}

/** What the screens show of one space. [link] is the invite link (QR content), when this device can invite. */
data class SpaceSnap(val space: SpaceState, val items: List<TeamItemView>, val isAdmin: Boolean, val hasKey: Boolean, val locked: Int, val link: String?) {
    val sid get() = space.sid
    val name get() = space.name.ifBlank { if (space.isTeam) "Team" else "Linked devices" }
    val others get() = space.members.filter { it.id != space.memberId }
}

/** One "wants to join" request waiting on this device, with the space it is for. */
data class OpenRequest(val sid: String, val spaceName: String, val pair: Boolean, val request: JoinRequest)

data class SyncSnapshot(
    /** False until the engine has loaded its state; screens show nothing definite before that. */
    val loaded: Boolean = false,
    val displayName: String = "",
    val teams: List<SpaceSnap> = emptyList(),
    val pairs: List<SpaceSnap> = emptyList(),
    val shared: Map<String, Map<String, String>> = emptyMap()
) {
    val activeTeams get() = teams.filter { it.space.active }
    /** Requests still inside their 5-minute approval window at [nowMs], newest first. */
    fun openRequests(nowMs: Long): List<OpenRequest> = (teams + pairs).filter { it.space.active }.flatMap { sp ->
        sp.space.requests.values.filter { (SyncTime.ms(it.expiresAt) ?: 0L) > nowMs }.map { OpenRequest(sp.sid, sp.name, !sp.space.isTeam, it) }
    }.sortedByDescending { it.request.claimedAt }
    fun team(sid: String) = teams.firstOrNull { it.sid == sid } ?: pairs.firstOrNull { it.sid == sid }
}

/** The local library, as the sync engine reads and writes it. Writes made through here never echo back as local edits. */
interface SyncLibrary {
    fun all(): List<LocalRecord>
    fun get(id: String): LocalRecord?
    fun saveFromSync(rec: LocalRecord)
    fun deleteFromSync(kind: String, id: String)
}

/** Where the engine keeps its state (encrypted on the phone; in memory in tests). */
interface SyncStorage {
    fun load(): String?
    fun save(text: String)
}

data class SyncStatus(val state: String = "off", val transport: TransportName? = null, val pending: Int = 0, val notice: String? = null)

/** A team library entry for the UI. [mine] items open in the editor; others open read-only with "Copy to my work". */
data class TeamItemView(
    val sid: String, val id: String, val author: String, val authorName: String, val updatedAt: String,
    val kind: String, val exercise: Exercise?, val session: Session?, val mine: Boolean, val localId: String?
) {
    val title get() = exercise?.displayTitle ?: session?.displayTitle ?: "Untitled"
}

/**
 * The sync client (docs/SYNC_PROTOCOL.md): spaces (teams and linked devices), keys, the outbox and push handling.
 * A port of web/src/sync/engine.ts, so both clients behave the same. All state changes run on one serial
 * dispatcher; transports run on their own threads and hand messages in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncEngine(
    private val storage: SyncStorage,
    private val library: SyncLibrary,
    val api: RelayApi = RelayApi(),
    private val device: String = "Phone",
    private val webOrigin: String = "https://pitch.futurestarsjuba.org",
    private val transports: Boolean = true
) : TransportEvents {
    private val serial = Dispatchers.IO.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob() + serial)
    private var db = SyncDb()
    private val conns = HashMap<String, RelayConnection>()
    private val connStates = HashMap<String, Pair<String, TransportName?>>()
    private var started = false
    private var retryJob: Job? = null
    private var retryDelay = 1000L
    private var counter = 0
    var forcedTransport: TransportName? = null

    /** Each relay's push mode (9.6). Answers are kept in memory for the connection threads and in [db] across restarts. */
    private val pushMemo = java.util.concurrent.ConcurrentHashMap<String, PushMemo>()
    private val pushModes = PushModes(api, object : PushConfigStore {
        override fun get(base: String) = pushMemo[base]
        override fun put(base: String, m: PushMemo) {
            val changed = pushMemo.put(base, m)?.let { it.push != m.push || it.pollMs != m.pollMs } ?: true
            if (changed) scope.launch { db.pushModes[base] = m; persist() }
        }
    })

    // ---- poll mode (9.6): screens that wait on someone else ask for faster polls ----
    private val fastHolds = java.util.concurrent.atomic.AtomicInteger(0)
    private val fastHeld: Boolean get() = fastHolds.get() > 0
    @Volatile private var connSnapshot: List<RelayConnection> = emptyList()

    /**
     * A join or approve screen is open and waiting: relays in poll mode are asked about every 1.75 s instead of every few
     * seconds, and at once now. Call the returned function when the screen closes or the wait is over. A hold ends by
     * itself after [maxMs] (default: the 5-minute approval window), so a forgotten one cannot poll fast for ever.
     * Relays in live mode ignore it: their news is pushed.
     */
    fun holdFast(maxMs: Long = PollSchedule.FAST_WINDOW_MS): () -> Unit {
        fastHolds.incrementAndGet()
        val released = java.util.concurrent.atomic.AtomicBoolean(false)
        val release = { if (released.compareAndSet(false, true)) fastHolds.decrementAndGet() }
        scope.launch { delay(maxOf(1000L, maxMs)); release() }
        nudgeAll()
        return { release() }
    }

    /** Ask every poll-mode relay for news now (after a local edit, a join, an approve or a share). Safe from any thread. */
    fun nudgeAll() { connSnapshot.forEach { it.nudge() } }

    /** The coach touched the screen; poll-mode relays slow down after a minute without one. */
    fun activity() { connSnapshot.forEach { it.activity() } }

    /** True when this relay is served by short polling. */
    fun isPolling(relay: String) = connSnapshot.any { it.polling && it.base == relay }

    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status
    /** Bumps on every change the UI may want to show. */
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version

    // ---------------------------------------------------------------- lifecycle and state

    suspend fun start() = withContext(serial) {
        if (started) return@withContext
        started = true
        db = storage.load()?.let { runCatching { SyncJson.store.decodeFromString(SyncDb.serializer(), it) }.getOrNull() } ?: SyncDb()
        pushMemo.putAll(db.pushModes)
        publish()
        reconnectAll()
        countPending()
        flush()
    }

    /** Closes every push channel (queued edits stay queued). [reconnectAll] opens them again. */
    fun stop() {
        conns.values.forEach { it.stop() }; conns.clear(); connStates.clear(); connSnapshot = emptyList()
        _status.value = _status.value.copy(state = if (db.spaces.values.any { it.active }) "offline" else "off", transport = null)
    }

    private fun persist() {
        storage.save(SyncJson.store.encodeToString(SyncDb.serializer(), db))
        refreshSubs()
        publish()
        emit()
    }

    /**
     * What the screens show, kept ready for them. It is rebuilt here, on the serial thread, after every change
     * ([persist]); the screens read it without waiting. They used to read through [read], which queues behind the
     * serial thread, and that thread is busy for up to 35 seconds in every relay call: on a slow sync server a new
     * team's screen said "This team is not on this device" and the team list stayed empty until the call returned.
     */
    private val _published = MutableStateFlow(SyncSnapshot())
    val published: StateFlow<SyncSnapshot> = _published
    private fun publish() { _published.value = snapshot() }

    /** What the transports subscribe with, per relay; rebuilt on the serial thread, read from the transport threads. */
    @Volatile private var subsSnapshot: Map<String, List<Sub>> = emptyMap()
    private fun refreshSubs() {
        subsSnapshot = db.spaces.values.filter { it.active }.groupBy { it.relay }
            .mapValues { (_, l) -> l.map { Sub(it.sid, it.memberId, it.token, it.since, it.rev) } }
    }
    private fun emit() { _version.value = _version.value + 1 }
    fun notice(msg: String?) { _status.value = _status.value.copy(notice = msg); emit() }

    val displayName get() = db.displayName
    fun spaces(): List<SpaceState> = db.spaces.values.toList()
    fun space(sid: String) = db.spaces[sid]
    fun teams() = db.spaces.values.filter { it.isTeam }
    fun pairs() = db.spaces.values.filter { !it.isTeam }
    fun sharedIn(localId: String): Map<String, String> = db.shared[localId].orEmpty()
    private fun auth(s: SpaceState) = RelayAuth(s.memberId, s.token)
    private fun key(s: SpaceState, epoch: Int) = s.keys[epoch.toString()]?.let(SyncCrypto::unb64u)
    fun hasCurrentKey(s: SpaceState) = s.keys.containsKey(s.epoch.toString())
    fun isAdmin(s: SpaceState) = s.isTeam && s.admin == s.memberId
    private fun nowIso(base: String) = api.nowIso(base)
    private fun nextN(): Long = System.currentTimeMillis() * 1000 + (counter++ % 1000)

    private fun setConnState(base: String, state: String, t: TransportName?) {
        connStates[base] = state to t
        val anySpace = db.spaces.values.any { it.active }
        val states = connStates.filterKeys { k -> conns.containsKey(k) }.values
        val st = when {
            !anySpace -> "off"
            states.any { it.first == "live" } -> "live"
            states.any { it.first == "connecting" } -> "connecting"
            else -> "offline"
        }
        _status.value = _status.value.copy(state = st, transport = states.firstOrNull { it.first == "live" }?.second)
        emit()
    }

    // ---------------------------------------------------------------- connections

    private val memoStore = object : TransportMemoStore {
        private val memo = java.util.concurrent.ConcurrentHashMap<String, TransportMemo>()
        override fun get(base: String) = memo[base]
        override fun put(base: String, m: TransportMemo) { memo[base] = m }
        override fun remove(base: String) { memo.remove(base) }
    }

    fun reconnectAll() {
        refreshSubs()
        if (!transports) return
        val bases = db.spaces.values.filter { it.active }.map { it.relay }.toSet()
        conns.keys.filter { it !in bases }.forEach { conns.remove(it)?.stop(); connStates.remove(it) }
        for (base in bases) {
            val c = conns[base]
            if (c == null) {
                val conn = RelayConnection(base, api, { runCatchingSubs(base) }, this, memoStore, forcedTransport, pushModes, { fastHeld })
                conns[base] = conn
                conn.start()
            } else c.resubscribe()
        }
        if (bases.isEmpty()) _status.value = _status.value.copy(state = "off", transport = null)
        connSnapshot = conns.values.toList()
        emit()
    }

    private fun runCatchingSubs(base: String): List<Sub> = subsSnapshot[base].orEmpty()

    /** The network is back: skip any wait and reconnect every relay now, then send what is queued. */
    fun reconnectNow() { scope.launch { conns.values.forEach { it.restartNow() }; flush() } }

    override fun onState(base: String, state: String, transport: TransportName?) { scope.launch { setConnState(base, state, transport) } }

    override fun onMessage(base: String, m: PushMessage) { scope.launch { onPush(m) } }

    private suspend fun onPush(m: PushMessage) {
        val s = db.spaces[m.sid] ?: return
        if (m.t == "error") {
            when (m.error) {
                "removed", "unauthorized" -> { s.removed = true; persist(); reconnectAll(); notice("You no longer have access to ${label(s)}.") }
                "gone", "not_found" -> { s.gone = true; persist(); reconnectAll(); notice("${label(s)} was deleted.") }
            }
            return
        }
        val revChanged = m.rev != s.rev
        // A poll that found nothing new (no items, same seq and rev) changes nothing: no disk write, no refresh.
        if (!revChanged && !m.resync && !m.more && m.items.isEmpty() && m.seq <= s.since) { if (db.outbox.isNotEmpty()) flush(); return }
        if (m.resync) s.since = 0
        try {
            if (revChanged || m.resync) refreshInfo(s.sid)
            applyEnvelopes(s.sid, m.items)
            val cur = db.spaces[s.sid] ?: return
            cur.since = maxOf(cur.since, m.seq)
            cur.rev = maxOf(cur.rev, m.rev)
            persist()
            if (m.more) pull(s.sid)
        } catch (e: Exception) { /* next push or pull retries */ }
        flush()
    }

    suspend fun pull(sid: String) = withContext(serial) {
        val s = db.spaces[sid] ?: return@withContext
        if (!s.active) return@withContext
        repeat(200) {
            val r = SyncJson.lenient.decodeFromJsonElement(Changes.serializer(),
                api.call(s.relay, "GET", "/v1/spaces/$sid/changes?since=${s.since}", null, auth(s))!!)
            if (r.resync) s.since = 0
            applyEnvelopes(sid, r.items)
            s.since = r.seq
            persist()
            if (!r.more) return@withContext
        }
    }

    /** Full refresh of one space: info (keys, members), then changes. */
    suspend fun sync(sid: String) = withContext(serial) {
        try { refreshInfo(sid); pull(sid) } catch (_: RelayException) { }
        flush()
    }

    suspend fun syncAll() = withContext(serial) { for (s in db.spaces.values.toList()) if (s.active) sync(s.sid) }

    // ---------------------------------------------------------------- space info and keys

    suspend fun refreshInfo(sid: String) = withContext(serial) {
        val s = db.spaces[sid] ?: return@withContext
        if (!s.active) return@withContext
        val info = try { api.call(s.relay, "GET", "/v1/spaces/$sid", null, auth(s))!! } catch (e: RelayException) {
            if (e.code == "removed" || e.code == "unauthorized") { s.removed = true; persist(); reconnectAll() }
            if (e.status == 404) { s.gone = true; persist(); reconnectAll() }
            return@withContext
        }
        applyInfo(s, info)
    }

    private suspend fun applyInfo(s: SpaceState, json: JsonElement) {
        val info = SyncJson.lenient.decodeFromJsonElement(SpaceInfo.serializer(), json)
        s.epoch = info.epoch
        s.rev = maxOf(s.rev, info.rev)
        s.admin = info.admin ?: s.admin
        s.needsKey = info.needsKey
        val prev = s.members.associateBy { it.id }
        s.members = info.members.map { m -> (prev[m.id] ?: Member(m.id)).also { it.role = m.role; it.joinedAt = m.joinedAt } }.toMutableList()
        refreshProfiles(s)
        for (w in info.wraps) if (!s.keys.containsKey(w.epoch.toString())) {
            runCatching { s.keys[w.epoch.toString()] = SyncCrypto.b64u(SyncCrypto.unwrapRewrap(s.keyPair, s.sid, w)) }
        }
        val ladder = info.ladder.associateBy { it.epoch }
        for (e in s.epoch downTo 2) {
            val k = key(s, e) ?: continue
            if (s.keys.containsKey((e - 1).toString())) continue
            val entry = ladder[e] ?: continue
            runCatching { s.keys[(e - 1).toString()] = SyncCrypto.b64u(SyncCrypto.unwrapLadder(k, s.sid, e, Sealed(entry.nonce, entry.ct))) }
        }
        persist()
        retryLocked(s.sid)
        if (hasCurrentKey(s)) {
            val others = s.needsKey.filter { it != s.memberId }
            if (others.isNotEmpty()) serveWraps(s, others)
            if (info.needsRotation && (isAdmin(s) || !s.isTeam)) runCatching { rotate(s.sid, emptyList()) }
            if (isAdmin(s)) claimMeta(s)
        }
        collectRequests(s, info.pendingClaims)
        emit()
    }

    /** A new admin (after "Make admin") rewrites meta, because clients honour meta only from the current admin (8.3.6). */
    private fun claimMeta(s: SpaceState) {
        val held = db.items["${s.sid}/meta"] ?: return  // nothing pulled yet
        if (held.author == s.memberId || s.invite == null) return  // already ours
        if (db.outbox.containsKey("${s.sid}/meta")) return
        queue(OutboxEntry(s.sid, "meta", "meta", "put", 0, nowIso(s.relay), plain = metaPlain(s)))
    }

    private fun serveWraps(s: SpaceState, ids: List<String>) {
        val r = key(s, s.epoch) ?: return
        val eph = SyncCrypto.generateKeyPair()
        val wraps = ids.mapNotNull { id -> s.members.firstOrNull { it.id == id }?.pub?.let { SyncCrypto.rewrap(eph, it, s.sid, s.epoch, id, r) } }
        if (wraps.isEmpty()) return
        runCatching {
            api.call(s.relay, "POST", "/v1/spaces/${s.sid}/wraps", buildJsonObject {
                put("epoch", s.epoch); put("wraps", JsonArray(wraps.map { SyncJson.lenient.encodeToJsonElement(Wrap.serializer(), it) }))
            }, auth(s))
        }
    }

    private fun refreshProfiles(s: SpaceState) {
        for (r in db.items.values) if (r.sid == s.sid && r.type == "profile" && r.profile != null) {
            val m = s.members.firstOrNull { it.id == r.author } ?: continue
            m.name = r.profile["name"]?.jsonPrimitive?.contentOrNull
            m.pub = r.profile["pub"]?.jsonPrimitive?.contentOrNull
            m.device = r.profile["device"]?.jsonPrimitive?.contentOrNull
        }
    }

    // ---------------------------------------------------------------- incoming items

    private suspend fun retryLocked(sid: String) {
        val envs = db.items.values.filter { it.sid == sid && it.locked && it.env != null }.mapNotNull { it.env }
        if (envs.isNotEmpty()) applyEnvelopes(sid, envs)
    }

    private suspend fun applyEnvelopes(sid: String, envs: List<Envelope>) {
        for (env in envs) runCatching { applyEnvelope(sid, env) }
        if (envs.isNotEmpty()) { publish(); emit() }
    }

    /** The checks of section 8.3, then the item lands in the mirror (and, for linked devices, in the library). */
    internal suspend fun applyEnvelope(sid: String, env: Envelope) {
        val s = db.spaces[sid] ?: return
        val k = "$sid/${env.id}"
        val held = db.items[k]
        // 8.3.3 author lock and 8.3.4 no going back.
        if (s.isTeam && held != null && !held.locked && held.author != env.author && env.type == "item" && !env.deleted) return
        if (held != null && !held.locked && env.updatedAt < held.updatedAt) return
        // The exact version we already hold (usually our own write coming back): nothing to do.
        if (held != null && !held.locked && env.ct != null && held.ctHash != null && held.ctHash == SyncCrypto.sha256hex(SyncCrypto.utf8(env.ct))) return

        if (env.deleted) {
            // 8.3.5: honoured only from the author or the space admin.
            val ok = !s.isTeam || held == null || env.deletedBy == held.author || env.deletedBy == s.admin
            if (!ok) return
            db.items.remove(k)
            if (held?.type == "item") onItemGone(s, env.id, held)
            persist()
            return
        }
        val r = key(s, env.epoch)
        if (r == null || env.nonce == null || env.ct == null) {
            db.items[k] = StoredItem(sid, env.id, env.type, env.author, env.updatedAt, env.epoch, locked = true, env = env)
            return
        }
        // 8.3.1: throws on a wrong AAD (re-labelled author, re-dated item, tampering).
        val pt = SyncJson.lenient.parseToJsonElement(
            SyncCrypto.openItem(r, sid, env.id, env.type, env.author, env.epoch, env.updatedAt, env.nonce, env.ct)
        ).jsonObject
        if (pt["v"]?.jsonPrimitive?.intOrNull != 1 || pt["type"]?.jsonPrimitive?.contentOrNull != env.type) return

        when (env.type) {
            "profile" -> {
                if (env.id != "p_${env.author}") return  // 8.3.6
                val name = pt["name"]?.jsonPrimitive?.contentOrNull.orEmpty().take(40)
                val prof = buildJsonObject {
                    put("name", name); put("pub", pt["pub"]?.jsonPrimitive?.contentOrNull.orEmpty()); put("device", pt["device"]?.jsonPrimitive?.contentOrNull.orEmpty())
                }
                val m = s.members.firstOrNull { it.id == env.author }
                if (m != null) { m.name = name; m.pub = pt["pub"]?.jsonPrimitive?.contentOrNull; m.device = pt["device"]?.jsonPrimitive?.contentOrNull }
                else s.members.add(Member(env.author, "member", env.updatedAt, name, pt["pub"]?.jsonPrimitive?.contentOrNull, pt["device"]?.jsonPrimitive?.contentOrNull))
                db.items[k] = StoredItem(sid, env.id, env.type, env.author, env.updatedAt, env.epoch, profile = prof)
                persist()
            }
            "meta" -> {
                if (s.isTeam && env.author != s.admin) return  // 8.3.6
                pt["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { s.name = it.take(60) }
                pt["invite"]?.jsonPrimitive?.contentOrNull?.let { s.invite = it }
                db.items[k] = StoredItem(sid, env.id, env.type, env.author, env.updatedAt, env.epoch)
                persist()
            }
            "vault" -> {
                if (s.isTeam) return
                db.items[k] = StoredItem(sid, env.id, env.type, env.author, env.updatedAt, env.epoch)
                importVault(pt["teams"] as? JsonArray ?: JsonArray(emptyList()))
                persist()
            }
            "item" -> {
                // 8.3.2: a valid OpenPitchAI file whose updatedAt (and, in teams, authorId) match the envelope.
                val dataJson = pt["data"]?.toString() ?: return
                val file = Codec.decode(dataJson)
                val (kind, upd, author) = when (file.kind) {
                    FileKind.SESSION -> Triple("session", file.session!!.updatedAt, file.session.authorId)
                    FileKind.EXERCISE -> Triple("exercise", file.exercise!!.updatedAt, file.exercise.authorId)
                    else -> return
                }
                if (upd != env.updatedAt) return
                if (s.isTeam && author != env.author) return
                val row = StoredItem(sid, env.id, "item", env.author, env.updatedAt, env.epoch, kind = kind, data = dataJson,
                    src = pt["src"]?.jsonPrimitive?.contentOrNull, ctHash = SyncCrypto.sha256hex(SyncCrypto.utf8(env.ct)))
                db.items[k] = row
                onItemArrived(s, row, file)
                persist()
            }
        }
    }

    private fun recordOf(kind: String, file: OpenPitchFile, updatedAt: String) = when (kind) {
        "session" -> file.session!!.stripSync().let { LocalRecord(kind, it.id, updatedAt, session = it) }
        else -> file.exercise!!.stripSync().let { LocalRecord(kind, it.id, updatedAt, exercise = it) }
    }

    private fun onItemArrived(s: SpaceState, row: StoredItem, file: OpenPitchFile) {
        if (!s.isTeam) {
            val incoming = recordOf(row.kind!!, file, row.updatedAt)
            val pending = db.outbox[row.sid + "/" + row.id]
            if (pending != null && pending.op == "put" && pending.editedAt > row.updatedAt) return  // our newer edit goes out
            if (pending != null) {
                db.outbox.remove(pending.key)
                library.get(incoming.id)?.let { keepConflictedCopy(it) }
                countPending()
            }
            val local = library.get(incoming.id)
            if (local != null && local.updatedAt > row.updatedAt && pending == null) return
            library.saveFromSync(incoming)
            return
        }
        // Team: our own item from another of our devices links to our local copy.
        if (row.author == s.memberId && row.src != null && library.get(row.src) != null) {
            db.shared.getOrPut(row.src) { mutableMapOf() }[s.sid] = row.id
        }
    }

    private fun onItemGone(s: SpaceState, id: String, held: StoredItem) {
        if (!s.isTeam) {
            val file = held.data?.let { runCatching { Codec.decode(it) }.getOrNull() } ?: return
            val localId = file.session?.id ?: file.exercise?.id ?: return
            library.deleteFromSync(held.kind ?: return, localId)
            return
        }
        for ((localId, m) in db.shared) if (m[s.sid] == id) m.remove(s.sid)
    }

    private fun keepConflictedCopy(local: LocalRecord) {
        val copy = when (local.kind) {
            "session" -> local.session!!.stripSync().let { se ->
                LocalRecord("session", newId("s"), SyncTime.iso(System.currentTimeMillis()), session = se.copy(
                    id = newId("s"), title = (se.title ?: "Session") + " (conflicted copy)", exercises = se.exercises.map { it.copy(id = newId("ex")) }))
            }
            else -> local.exercise!!.stripSync().let { ex ->
                LocalRecord("exercise", newId("ex"), SyncTime.iso(System.currentTimeMillis()), exercise = ex.copy(id = newId("ex"), title = (ex.title ?: "Exercise") + " (conflicted copy)"))
            }
        }
        library.saveFromSync(copy.copy(id = copy.session?.id ?: copy.exercise!!.id))
        notice("Two devices changed the same item offline. Your version was kept as a \"(conflicted copy)\".")
    }

    // ---------------------------------------------------------------- outbox (9.5)

    private fun countPending(): Int {
        val n = db.outbox.size
        if (n != _status.value.pending) _status.value = _status.value.copy(pending = n)
        return n
    }

    private fun queue(e: OutboxEntry) {
        db.outbox[e.key] = e.copy(n = nextN())
        countPending()
        persist()
        scope.launch { flush() }
    }

    /** Sends queued changes in order. Network trouble keeps them queued and retries with backoff. */
    suspend fun flush(): Unit = withContext(serial) {
        if (db.outbox.isEmpty()) { countPending(); return@withContext }  // nothing to send: no disk write either
        val entries = db.outbox.values.sortedBy { it.n }
        var sent = false
        for (e in entries) {
            val s = db.spaces[e.sid]
            if (s == null || !s.active) { db.outbox.remove(e.key); continue }
            if (!hasCurrentKey(s)) continue  // waiting for a key
            if (db.outbox[e.key]?.n != e.n) continue
            if (!send(s, e)) { scheduleRetry(); countPending(); persist(); return@withContext }
            sent = true
        }
        retryDelay = 1000
        countPending()
        persist()
        if (sent) nudgeAll()  // poll mode: push and pull in the same breath
    }

    private fun scheduleRetry() {
        retryJob?.cancel()
        val d = (retryDelay * (0.8 + Random.nextDouble() * 0.4)).toLong()
        retryDelay = minOf(30_000, retryDelay * 2)
        retryJob = scope.launch { delay(d); flush() }
    }

    /** Sends one queued change. Returns false when it should be retried later. */
    private suspend fun send(s: SpaceState, e: OutboxEntry): Boolean {
        val held = db.items[e.key]
        val updatedAt = SyncTime.max(SyncTime.max(e.editedAt, nowIso(s.relay)), held?.let { SyncTime.plusMs(it.updatedAt, 1) } ?: "")
        try {
            if (e.op == "delete") {
                api.call(s.relay, "DELETE", "/v1/spaces/${s.sid}/items/${e.id}", buildJsonObject { put("updatedAt", updatedAt) }, auth(s))
                db.items.remove(e.key)
            } else {
                val plain: JsonObject
                var stored: StoredItem
                if (e.type == "item") {
                    val file = Codec.decode(e.data!!)
                    val out = when (e.kind) {
                        "session" -> OpenPitchFile.of(file.session!!.stripSync().copy(updatedAt = updatedAt, authorId = if (s.isTeam) s.memberId else null))
                        else -> OpenPitchFile.of(file.exercise!!.stripSync().copy(updatedAt = updatedAt, authorId = if (s.isTeam) s.memberId else null))
                    }
                    val dataJson = Codec.encode(out)
                    plain = buildJsonObject {
                        put("v", 1); put("type", "item"); put("data", SyncJson.lenient.parseToJsonElement(dataJson))
                        e.src?.let { put("src", it) }
                    }
                    stored = StoredItem(s.sid, e.id, "item", s.memberId, updatedAt, s.epoch, kind = e.kind, data = dataJson, src = e.src)
                } else {
                    plain = JsonObject(mapOf("v" to JsonPrimitive(1), "type" to JsonPrimitive(e.type)) + (e.plain ?: JsonObject(emptyMap())))
                    stored = StoredItem(s.sid, e.id, e.type, s.memberId, updatedAt, s.epoch, profile = if (e.type == "profile") e.plain else null)
                }
                val sealed = SyncCrypto.sealItem(key(s, s.epoch)!!, s.sid, e.id, e.type, s.memberId, s.epoch, updatedAt, plain.toString())
                api.call(s.relay, "PUT", "/v1/spaces/${s.sid}/items/${e.id}", buildJsonObject {
                    put("type", e.type); put("epoch", s.epoch); put("nonce", sealed.nonce); put("ct", sealed.ct); put("updatedAt", updatedAt)
                }, auth(s))
                db.items[e.key] = stored.copy(ctHash = SyncCrypto.sha256hex(SyncCrypto.utf8(sealed.ct)))
            }
            if (db.outbox[e.key]?.n == e.n) db.outbox.remove(e.key)
            countPending(); persist()
            return true
        } catch (err: RelayException) {
            if (err.transient) return false
            if (err.code == "clock_skew") return false  // offset was updated from serverTime; retry
            if (err.code == "epoch") { refreshInfo(s.sid); return true }
            if (err.code == "stale") {
                db.outbox.remove(e.key)
                val cur = (err.body?.get("current") as? JsonObject)?.let { runCatching { SyncJson.lenient.decodeFromJsonElement(Envelope.serializer(), it) }.getOrNull() }
                when {
                    e.type != "item" || e.data == null -> Unit
                    // The relay already holds exactly this content (our own write whose answer we never saw):
                    // nothing was lost, so no conflicted copy.
                    cur != null && sameContent(s, cur, e.data) -> Unit
                    // SYNC_PROTOCOL 8.1: the losing device keeps its version as a private "(conflicted copy)".
                    else -> {
                        val localId = if (!s.isTeam) runCatching { Codec.decode(e.data).let { it.session?.id ?: it.exercise?.id } }.getOrNull() else e.src
                        localId?.let(library::get)?.let { keepConflictedCopy(it) }
                    }
                }
                cur?.let { runCatching { applyEnvelope(s.sid, it) } }
                persist()
                return true
            }
            if (err.code == "removed" || err.code == "unauthorized") { s.removed = true; reconnectAll() }
            if (err.code == "deleted_by_admin" && e.src != null) {
                db.shared[e.src]?.remove(s.sid)
                notice("The admin of ${label(s)} removed one of your shared items.")
            } else if (err.status in listOf(403, 410, 413, 507)) notice("${label(s)}: ${err.message}")
            db.outbox.remove(e.key)
            persist()
            return true
        } catch (_: Exception) {
            db.outbox.remove(e.key)  // undecodable local data: never retry forever
            persist()
            return true
        }
    }

    /** Does the relay's version [cur] carry the same session/exercise as our queued [data]? */
    private fun sameContent(s: SpaceState, cur: Envelope, data: String): Boolean = runCatching {
        val r = key(s, cur.epoch) ?: return false
        val pt = SyncJson.lenient.parseToJsonElement(
            SyncCrypto.openItem(r, s.sid, cur.id, cur.type, cur.author, cur.epoch, cur.updatedAt, cur.nonce ?: return false, cur.ct ?: return false)
        ).jsonObject
        val theirs = Codec.decode(pt["data"].toString()); val ours = Codec.decode(data)
        (theirs.exercise?.stripSync() ?: theirs.session?.stripSync()) == (ours.exercise?.stripSync() ?: ours.session?.stripSync())
    }.getOrDefault(false)

    // ---------------------------------------------------------------- local changes

    private fun fileJson(kind: String, exercise: Exercise?, session: Session?): String =
        if (kind == "session") Codec.encode(OpenPitchFile.of(session!!.stripSync())) else Codec.encode(OpenPitchFile.of(exercise!!.stripSync()))

    /** A local edit (editor autosave, new item). Queued for every linked device and every team it is shared with. */
    fun onLocalSave(rec: LocalRecord) {
        scope.launch {
            val data = fileJson(rec.kind, rec.exercise, rec.session)
            for (s in pairs()) if (s.active) queue(OutboxEntry(s.sid, SyncCrypto.pairItemId(rec.id), "item", "put", 0, nowIso(s.relay), rec.kind, data))
            for ((sid, itemId) in db.shared[rec.id].orEmpty().toMap()) {
                val s = db.spaces[sid] ?: continue
                if (!s.isTeam || !s.active) continue
                queue(OutboxEntry(sid, itemId, "item", "put", 0, nowIso(s.relay), rec.kind, data, src = rec.id))
            }
        }
    }

    fun onLocalDelete(kind: String, id: String) {
        scope.launch {
            for (s in pairs()) if (s.active) queue(OutboxEntry(s.sid, SyncCrypto.pairItemId(id), "item", "delete", 0, nowIso(s.relay)))
        }
    }

    // ---------------------------------------------------------------- teams

    fun label(s: SpaceState) = if (!s.isTeam) "your linked devices" else s.name.ifBlank { "the team" }

    private fun profilePlain(pub: String) = buildJsonObject { put("name", db.displayName.ifBlank { "Coach" }.take(40)); put("pub", pub); put("device", device) }

    private fun newSpace(kind: String, name: String, relay: String): SpaceState {
        val sid = SyncCrypto.randomId(); val memberId = SyncCrypto.randomId()
        val token = SyncCrypto.b64u(SyncCrypto.randomBytes(32)); val invite = SyncCrypto.b64u(SyncCrypto.randomBytes(16))
        val r = SyncCrypto.randomBytes(32)
        val kp = SyncCrypto.generateKeyPair()
        val now = nowIso(relay)
        val profile = profilePlain(kp.pub)
        val sealed = SyncCrypto.sealItem(r, sid, "p_$memberId", "profile", memberId, 1, now,
            JsonObject(mapOf("v" to JsonPrimitive(1), "type" to JsonPrimitive("profile")) + profile).toString())
        val info = api.call(relay, "POST", "/v1/spaces", buildJsonObject {
            put("kind", kind); put("spaceId", sid); put("memberId", memberId)
            put("tokenHash", SyncCrypto.secretHash(token)); put("inviteHash", SyncCrypto.secretHash(invite))
            put("profile", buildJsonObject { put("type", "profile"); put("epoch", 1); put("nonce", sealed.nonce); put("ct", sealed.ct); put("updatedAt", now) })
        })!!
        val s = SpaceState(sid, kind, relay, name, memberId, token, kp, mutableMapOf("1" to SyncCrypto.b64u(r)), 1, invite,
            if (kind == "team") memberId else null, joinedAt = now)
        db.items["$sid/p_$memberId"] = StoredItem(sid, "p_$memberId", "profile", memberId, now, 1, profile = profile)
        db.spaces[sid] = s
        return s.also { pendingInfo = info }
    }
    private var pendingInfo: JsonElement? = null

    suspend fun createTeam(name: String, relay: String): SpaceState = withContext(serial) {
        val s = newSpace("team", name.trim().take(60).ifBlank { "My team" }, relay)
        applyInfo(s, pendingInfo!!)
        queue(OutboxEntry(s.sid, "meta", "meta", "put", 0, nowIso(relay), plain = metaPlain(s)))
        reconnectAll()
        pushVault()
        nudgeAll()
        s
    }

    private fun metaPlain(s: SpaceState) = buildJsonObject { put("name", s.name); put("invite", s.invite.orEmpty()); put("admin", s.admin.orEmpty()) }

    fun linkParams(s: SpaceState) = LinkParams(1, s.kind, s.sid, s.epoch, s.keys[s.epoch.toString()].orEmpty(), s.invite.orEmpty(),
        SyncLinks.relayParam(s.relay), if (s.isTeam && s.name.isNotBlank()) s.name else null)

    /** The invite link (and QR content) for a space (section 4). */
    fun linkFor(s: SpaceState) = SyncLinks.build(webOrigin, linkParams(s))

    suspend fun joinByLink(input: String): SpaceState = joinByParams(SyncLinks.parse(input))

    suspend fun joinByParams(p: LinkParams): SpaceState = withContext(serial) {
        db.spaces[p.s]?.takeIf { it.active }?.let { sync(it.sid); return@withContext it }
        val relay = SyncLinks.relayBase(p.r)
        if (!SyncLinks.allowedRelay(relay)) throw LinkException("This link points to a sync server that is not secure (HTTPS).")
        val memberId = SyncCrypto.randomId(); val token = SyncCrypto.b64u(SyncCrypto.randomBytes(32))
        val kp = SyncCrypto.generateKeyPair()
        val now = nowIso(relay)
        val profile = profilePlain(kp.pub)
        val r = SyncCrypto.unb64u(p.k)
        val sealed = SyncCrypto.sealItem(r, p.s, "p_$memberId", "profile", memberId, p.e, now,
            JsonObject(mapOf("v" to JsonPrimitive(1), "type" to JsonPrimitive("profile")) + profile).toString())
        val info = api.call(relay, "POST", "/v1/spaces/${p.s}/join", buildJsonObject {
            put("invite", p.i); put("memberId", memberId); put("tokenHash", SyncCrypto.secretHash(token)); put("epoch", p.e)
            put("profile", buildJsonObject { put("type", "profile"); put("epoch", p.e); put("nonce", sealed.nonce); put("ct", sealed.ct); put("updatedAt", now) })
        })!!
        db.spaces.remove(p.s)
        val s = SpaceState(p.s, p.t, relay, p.n.orEmpty(), memberId, token, kp, mutableMapOf(p.e.toString() to p.k), p.e, p.i, joinedAt = now)
        db.items["${p.s}/p_$memberId"] = StoredItem(p.s, "p_$memberId", "profile", memberId, now, p.e, profile = profile)
        db.spaces[p.s] = s
        applyInfo(s, info)
        persist()
        runCatching { pull(s.sid) }
        reconnectAll()
        if (!s.isTeam) pushWholeLibrary(s)
        pushVault()
        nudgeAll()
        s
    }

    /** Share (or keep sharing) a local item with a team; later edits to it update the team copy. */
    suspend fun share(sid: String, rec: LocalRecord) = withContext(serial) {
        val s = db.spaces[sid]?.takeIf { it.isTeam } ?: return@withContext
        val itemId = db.shared[rec.id]?.get(sid) ?: SyncCrypto.randomId()
        db.shared.getOrPut(rec.id) { mutableMapOf() }[sid] = itemId
        queue(OutboxEntry(sid, itemId, "item", "put", 0, nowIso(s.relay), rec.kind, fileJson(rec.kind, rec.exercise, rec.session), src = rec.id))
    }

    /** Stop sharing one of my items (author), or remove someone else's item (team admin, section 8.2). */
    suspend fun deleteTeamItem(sid: String, itemId: String) = withContext(serial) {
        val s = db.spaces[sid] ?: return@withContext
        queue(OutboxEntry(sid, itemId, "item", "delete", 0, nowIso(s.relay)))
        for (m in db.shared.values) if (m[sid] == itemId) m.remove(sid)
        persist()
    }

    @Synchronized fun teamItems(sid: String): List<TeamItemView> {
        val s = db.spaces[sid] ?: return emptyList()
        val localFor = db.shared.entries.mapNotNull { (local, m) -> m[sid]?.let { it to local } }.toMap()
        val kept = HashMap<String, CachedView>()
        val out = db.items.values.filter { it.sid == sid && it.type == "item" && !it.locked && it.data != null }
            .sortedByDescending { it.updatedAt }
            .mapNotNull { r ->
                val key = "${r.sid}/${r.id}"
                val name = memberName(s, r.author)
                val hit = viewCache[key]?.takeIf { it.item === r && it.name == name && it.localId == localFor[r.id] }
                val view = if (hit != null) hit.view else {
                    val f = runCatching { Codec.decode(r.data!!) }.getOrNull()
                    f?.let { TeamItemView(sid, r.id, r.author, name, r.updatedAt, r.kind ?: "exercise", it.exercise, it.session, r.author == s.memberId, localFor[r.id]) }
                }
                kept[key] = CachedView(r, name, localFor[r.id], view)
                view
            }
        viewCache.keys.removeAll { it.startsWith("$sid/") }
        viewCache.putAll(kept)
        return out
    }

    /** The screens' snapshot is rebuilt after every change; decoding every shared file each time would not scale. */
    private class CachedView(val item: StoredItem, val name: String, val localId: String?, val view: TeamItemView?)
    private val viewCache = HashMap<String, CachedView>()

    /** Who wrote the `meta` item this device holds (after "Make admin" the new admin rewrites it). */
    fun metaAuthor(sid: String): String? = db.items["$sid/meta"]?.author

    fun lockedCount(sid: String) = db.items.values.count { it.sid == sid && it.locked }

    /** 7.2: copy a team item into the personal library. */
    fun copyToMyWork(item: TeamItemView): LocalRecord {
        val now = SyncTime.iso(System.currentTimeMillis())
        return if (item.kind == "exercise") {
            val src = item.exercise!!.stripSync()
            src.copy(id = newId("ex"), parentExerciseId = src.id).let { LocalRecord("exercise", it.id, now, exercise = it) }
        } else {
            val src = item.session!!.stripSync()
            src.copy(id = newId("s"), exercises = src.exercises.map { it.copy(id = newId("ex"), parentExerciseId = it.id) })
                .let { LocalRecord("session", it.id, now, session = it) }
        }
    }

    fun memberName(s: SpaceState, id: String): String =
        s.members.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
            // A coach who has left (or was removed) still has a signed profile in the space.
            ?: db.items["${s.sid}/p_$id"]?.profile?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: if (id == s.memberId) db.displayName.ifBlank { "You" } else "A coach"

    suspend fun setDisplayName(name: String) = withContext(serial) {
        db.displayName = name.trim().take(40)
        persist()
        for (s in db.spaces.values.toList()) if (s.active) {
            queue(OutboxEntry(s.sid, "p_${s.memberId}", "profile", "put", 0, nowIso(s.relay), plain = profilePlain(s.keyPair.pub)))
        }
    }

    // ---- admin and membership (6.4, 6.5) ----

    suspend fun rotate(sid: String, remove: List<String>) = withContext(serial) {
        val s = db.spaces[sid] ?: return@withContext
        if (!hasCurrentKey(s)) return@withContext
        refreshProfiles(s)
        val rOld = key(s, s.epoch)!!
        val rNew = SyncCrypto.randomBytes(32)
        val newEpoch = s.epoch + 1
        val eph = SyncCrypto.generateKeyPair()
        val wraps = s.members.filter { it.id !in remove }.mapNotNull { m ->
            val pub = if (m.id == s.memberId) s.keyPair.pub else m.pub
            pub?.let { SyncCrypto.rewrap(eph, it, sid, newEpoch, m.id, rNew) }
        }
        val ladder = SyncCrypto.wrapLadder(rNew, rOld, sid, newEpoch)
        val invite = SyncCrypto.b64u(SyncCrypto.randomBytes(16))
        val info = api.call(s.relay, "POST", "/v1/spaces/$sid/rotate", buildJsonObject {
            put("newEpoch", newEpoch)
            put("remove", JsonArray(remove.map(::JsonPrimitive)))
            put("ladder", buildJsonObject { put("nonce", ladder.nonce); put("ct", ladder.ct) })
            put("wraps", JsonArray(wraps.map { SyncJson.lenient.encodeToJsonElement(Wrap.serializer(), it) }))
            put("inviteHash", SyncCrypto.secretHash(invite))
        }, auth(s))!!
        s.keys[newEpoch.toString()] = SyncCrypto.b64u(rNew)
        s.invite = invite
        s.pins.clear(); s.requests.clear()  // the relay cancelled every PIN of the space, answered ones too (6.4)
        applyInfo(s, info)
        if (s.isTeam) queue(OutboxEntry(sid, "meta", "meta", "put", 0, nowIso(s.relay), plain = metaPlain(s)))
        pushVault()
    }

    /** Admin: remove a member. Rotates the key so they cannot read anything written afterwards. */
    suspend fun removeMember(sid: String, memberId: String) = rotate(sid, listOf(memberId))

    /**
     * Reset the invite (6.5): a key rotation with nobody removed and a new invite secret, so an old QR code, link or PIN
     * neither joins nor decrypts anything written from now on. (`POST /invite` no longer exists.)
     */
    suspend fun resetInvite(sid: String) {
        val hasKey = read { db.spaces[sid]?.let(::hasCurrentKey) } ?: return
        if (!hasKey) throw IllegalStateException("This device is still waiting for the current team key. Try again in a moment.")
        rotate(sid, emptyList())
    }

    /** Hand the team admin role to another coach (6.8). One admin per team; the new admin's client rewrites `meta`. */
    suspend fun makeAdmin(sid: String, memberId: String) = withContext(serial) {
        val s = db.spaces[sid] ?: return@withContext
        if (!isAdmin(s)) throw IllegalStateException("Only the team admin can hand over the team.")
        val info = api.call(s.relay, "POST", "/v1/spaces/$sid/admin", buildJsonObject { put("memberId", memberId) }, auth(s))!!
        applyInfo(s, info)
        pushVault()
    }

    /**
     * Leave a team or unlink this device. A team admin cannot leave (the relay answers `403 admin_cannot_leave`): hand
     * over with [makeAdmin] first, or [deleteTeam]. Leaving never deletes a team.
     */
    suspend fun leave(sid: String) = withContext(serial) {
        val s = db.spaces[sid] ?: return@withContext
        if (s.active) {
            try {
                api.call(s.relay, "DELETE", "/v1/spaces/$sid/members/me", null, auth(s))
            } catch (e: RelayException) { if (e.transient || e.code == "admin_cannot_leave") throw e }
        }
        forget(sid)
        pushVault()
    }

    /** The admin deletes the team and its library for everyone. An explicit action, separate from leaving. */
    suspend fun deleteTeam(sid: String) = withContext(serial) {
        val s = db.spaces[sid] ?: return@withContext
        if (s.active) {
            if (!isAdmin(s)) throw IllegalStateException("Only the team admin can delete the team.")
            try {
                api.call(s.relay, "DELETE", "/v1/spaces/$sid", null, auth(s))
            } catch (e: RelayException) { if (e.transient || e.code == "not_admin") throw e }
        }
        forget(sid)
        pushVault()
    }

    suspend fun forget(sid: String) = withContext(serial) {
        db.spaces.remove(sid)
        db.items.keys.filter { it.startsWith("$sid/") }.forEach { db.items.remove(it) }
        db.outbox.keys.filter { it.startsWith("$sid/") }.forEach { db.outbox.remove(it) }
        for (m in db.shared.values) m.remove(sid)
        reconnectAll()
        countPending()
        persist()
    }

    // ---- PIN invites (6.3) ----

    data class PinInvite(val pin: String, val inviteId: String, val expiresAt: String)

    suspend fun createPin(sid: String): PinInvite = withContext(serial) {
        val s = db.spaces[sid]!!
        val eph = SyncCrypto.generateKeyPair()
        val r = api.callObj(s.relay, "POST", "/v1/spaces/$sid/pins", buildJsonObject { put("eph", eph.pub) }, auth(s))
        val inv = PinInvite(r["pin"]!!.jsonPrimitive.content, r["inviteId"]!!.jsonPrimitive.content, r["expiresAt"]!!.jsonPrimitive.content)
        s.pins[inv.inviteId] = PinState(eph.d, eph.pub, inv.pin, inv.expiresAt)
        persist()
        nudgeAll()
        inv
    }

    /** Turns the relay's pendingClaims into join requests: safety code plus the joiner's name (6.3). Sends nothing. */
    private fun collectRequests(s: SpaceState, pending: List<PendingClaim>) {
        val next = LinkedHashMap<String, JoinRequest>()
        for (c in pending) {
            val mine = s.pins[c.inviteId] ?: continue
            val prev = s.requests[c.inviteId]
            runCatching {
                val (kHs, sas) = SyncCrypto.pinKeys(KeyPairB64(mine.d, mine.pub), c.eph, mine.pub, c.eph, c.inviteId)
                var name = prev?.name; var device = prev?.device
                if (name == null && c.intro != null) {
                    // A forged or damaged intro does not decrypt: keep waiting, Approve stays off.
                    runCatching {
                        val who = SyncJson.lenient.parseToJsonElement(String(SyncCrypto.open(kHs, c.intro.nonce, c.intro.ct, SyncCrypto.pinIntroInfo(c.inviteId)), Charsets.UTF_8)).jsonObject
                        name = who["name"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(40).ifBlank { "A coach" }
                        device = who["device"]?.jsonPrimitive?.contentOrNull?.take(20)
                    }
                }
                next[c.inviteId] = JoinRequest(c.inviteId, sas, c.eph, c.claimedAt, c.expiresAt.ifBlank { mine.expiresAt }, name, device)
            }
        }
        if (next != s.requests) { s.requests = next; persist() }
    }

    /** Approve: only now does the joiner receive the join link (key and invite), sealed with K_hs. */
    suspend fun approveRequest(sid: String, inviteId: String) = withContext(serial) {
        val s = db.spaces[sid]; val req = s?.requests?.get(inviteId); val mine = s?.pins?.get(inviteId)
        if (s == null || req == null || mine == null) throw IllegalStateException("This request is no longer open.")
        if (req.name == null) throw IllegalStateException("Wait until their name has arrived before approving.")
        val (kHs, _) = SyncCrypto.pinKeys(KeyPairB64(mine.d, mine.pub), req.eph, mine.pub, req.eph, inviteId)
        val sealed = SyncCrypto.seal(kHs, SyncCrypto.utf8(SyncJson.lenient.encodeToString(LinkParams.serializer(), linkParams(s))), SyncCrypto.pinInfo(inviteId))
        finishRequest(s, req, buildJsonObject { put("nonce", sealed.nonce); put("ct", sealed.ct) }, "approved")
    }

    /** Deny: the joiner is told no and nothing about the space is sent. */
    suspend fun denyRequest(sid: String, inviteId: String) = withContext(serial) {
        val s = db.spaces[sid]; val req = s?.requests?.get(inviteId) ?: return@withContext
        finishRequest(s, req, buildJsonObject { put("denied", true) }, "denied")
    }

    private fun finishRequest(s: SpaceState, req: JoinRequest, body: JsonObject, outcome: String) {
        try {
            api.call(s.relay, "POST", "/v1/spaces/${s.sid}/pins/${req.inviteId}/answer", body, auth(s))
        } catch (e: RelayException) {
            if (e.code == "expired" || e.status == 404 || e.status == 410) {
                s.requests.remove(req.inviteId); persist()
                throw IllegalStateException("This request expired. Make a new PIN.")
            }
            throw e
        }
        s.claims[req.inviteId] = ClaimState(req.sas, nowIso(s.relay), req.name, req.device, outcome)
        s.requests.remove(req.inviteId)
        s.pins.remove(req.inviteId)
        persist()
        nudgeAll()
    }

    enum class PinFailure { DENIED, EXPIRED, CANCELLED }

    /** Why a PIN join ended without joining; the screen offers "try again" for every reason. */
    class PinJoinException(val reason: PinFailure, message: String) : Exception(message)

    /**
     * Joiner side of a PIN join (6.3): claim the PIN, show the safety code via [onSas] (and the approval deadline, in
     * device-clock ms, via [onDeadline]), send our name sealed with K_hs, then wait for the inviter to approve (join
     * exactly as with a link), deny, or let it expire. Long-polls off the serial thread.
     */
    suspend fun joinByPin(pin: String, relay: String, onSas: (String) -> Unit, onDeadline: (Long) -> Unit = {}): SpaceState {
        val params = withContext(Dispatchers.IO) {
            val eph = SyncCrypto.generateKeyPair()
            val claim = api.callObj(relay, "POST", "/v1/pins/claim", buildJsonObject { put("pin", pin.filter(Char::isDigit)); put("eph", eph.pub) })
            val inviteId = claim["inviteId"]!!.jsonPrimitive.content
            val claimSecret = claim["claim"]!!.jsonPrimitive.content
            val aPub = claim["eph"]!!.jsonPrimitive.content
            val (kHs, sas) = SyncCrypto.pinKeys(eph, aPub, aPub, eph.pub, inviteId)
            val deadline = (claim["expiresAt"]?.jsonPrimitive?.contentOrNull?.let(SyncTime::ms)?.minus(api.serverOffset(relay)))
                ?: (System.currentTimeMillis() + 300_000)
            onSas(sas); onDeadline(deadline)
            val expired = { PinJoinException(PinFailure.EXPIRED, "Nobody approved the request in time. Ask for a new PIN and try again.") }
            // A relay in poll mode never holds a request: ask again every ~1.75 s instead of waiting 20 s (9.6).
            val shortPoll = pushModes.resolve(relay).isPoll
            val intro = SyncCrypto.seal(kHs, SyncCrypto.utf8(buildJsonObject {
                put("v", 1); put("name", db.displayName.ifBlank { "Coach" }.take(40)); put("device", device.take(20))
            }.toString()), SyncCrypto.pinIntroInfo(inviteId))
            try {
                api.call(relay, "POST", "/v1/pins/$inviteId/intro", buildJsonObject { put("claim", claimSecret); put("nonce", intro.nonce); put("ct", intro.ct) })
            } catch (e: RelayException) {
                if (e.status == 410) throw expired()
                if (e.status == 404) throw PinJoinException(PinFailure.CANCELLED, "This PIN was cancelled (the invite was reset). Ask for a new one.")
                throw e
            }
            var failures = 0
            while (System.currentTimeMillis() < deadline + 5_000) {
                ensureActive()
                val askedAt = System.currentTimeMillis()
                val ans = try {
                    api.call(relay, "GET", "/v1/pins/$inviteId/answer?claim=${SyncLinks.encode(claimSecret)}&wait=${if (shortPoll) 0 else 20}", readTimeoutS = 35)
                } catch (e: RelayException) {
                    when {
                        e.transient -> { delay(PollSchedule.errorDelay(++failures)); continue }  // 2, 4, 8 ... 60 s, jittered
                        e.code == "pin_denied" -> throw PinJoinException(PinFailure.DENIED, "The coach declined your request. Check with the coach who gave you the PIN.")
                        e.status == 410 || e.code == "expired" -> throw expired()
                        e.status == 404 -> throw if (System.currentTimeMillis() >= deadline) expired()
                            else PinJoinException(PinFailure.CANCELLED, "This PIN was cancelled (the invite was reset). Ask for a new one.")
                        else -> throw e
                    }
                }
                failures = 0
                val o = ans?.jsonObject
                if (o == null) {
                    // Nothing yet. A poll-mode relay answers at once, and so would a live relay that holds nothing: never loop tightly.
                    if (shortPoll || System.currentTimeMillis() - askedAt < 1000) delay(PollSchedule.jitter(PollSchedule.FAST_MS))
                    continue
                }
                val plain = SyncCrypto.open(kHs, o["nonce"]!!.jsonPrimitive.content, o["ct"]!!.jsonPrimitive.content, SyncCrypto.pinInfo(inviteId))
                return@withContext SyncJson.lenient.decodeFromString(LinkParams.serializer(), String(plain, Charsets.UTF_8))
            }
            throw expired()
        }
        return joinByParams(params.copy(v = 1))
    }

    // ---- linked devices and the vault (6.7, 7.4) ----

    suspend fun createPair(relay: String): SpaceState = withContext(serial) {
        val s = newSpace("pair", "", relay)
        applyInfo(s, pendingInfo!!)
        reconnectAll()
        pushWholeLibrary(s)
        pushVault()
        nudgeAll()
        s
    }

    private fun pushWholeLibrary(s: SpaceState) {
        val now = nowIso(s.relay)
        for (r in library.all()) {
            queue(OutboxEntry(s.sid, SyncCrypto.pairItemId(r.id), "item", "put", 0, if (r.updatedAt < now) r.updatedAt else now, r.kind,
                fileJson(r.kind, r.exercise, r.session)))
        }
    }

    private fun vaultTeams(): JsonArray = JsonArray(teams().filter { it.active }.map { t ->
        buildJsonObject {
            put("link", SyncJson.lenient.encodeToJsonElement(LinkParams.serializer(), linkParams(t)))
            put("memberId", t.memberId); put("token", t.token)
            put("keyPair", SyncJson.lenient.encodeToJsonElement(KeyPairB64.serializer(), t.keyPair))
            put("keys", JsonObject(t.keys.mapValues { JsonPrimitive(it.value) }))
            put("name", db.displayName); put("joinedAt", t.joinedAt)
            t.admin?.let { put("admin", it) }
        }
    })

    private fun pushVault() {
        for (p in pairs()) if (p.active) queue(OutboxEntry(p.sid, "vault", "vault", "put", 0, nowIso(p.relay), plain = buildJsonObject { put("teams", vaultTeams()) }))
    }

    private fun importVault(teams: JsonArray) {
        var added = false
        for (el in teams) runCatching {
            val t = el.jsonObject
            val p = SyncJson.lenient.decodeFromJsonElement(LinkParams.serializer(), t["link"]!!)
            if (p.t != "team" || !SyncCrypto.isItemId(p.s)) return@runCatching
            val memberId = t["memberId"]!!.jsonPrimitive.content
            val keys = (t["keys"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
            val known = db.spaces[p.s]
            if (known != null && known.memberId == memberId) {
                known.keys = (keys + known.keys).toMutableMap()
                p.n?.let { known.name = it }
                return@runCatching
            }
            if (known != null && known.active) return@runCatching  // already a member under another identity
            db.spaces[p.s] = SpaceState(p.s, "team", SyncLinks.relayBase(p.r), p.n.orEmpty(), memberId, t["token"]!!.jsonPrimitive.content,
                SyncJson.lenient.decodeFromJsonElement(KeyPairB64.serializer(), t["keyPair"]!!), keys.toMutableMap(), p.e, p.i,
                t["admin"]?.jsonPrimitive?.contentOrNull, joinedAt = t["joinedAt"]?.jsonPrimitive?.contentOrNull ?: nowIso(SyncLinks.relayBase(p.r)))
            added = true
            val sid = p.s
            scope.launch { sync(sid) }
        }
        if (added) reconnectAll()
    }

    /** The other devices in a pair space ("Linked devices"). */
    fun linkedDevices(s: SpaceState) = s.members.filter { it.id != s.memberId }

    /** Runs [block] on the engine's own thread, so the UI never reads state while it changes. */
    suspend fun <T> read(block: SyncEngine.() -> T): T = withContext(serial) { block() }

    /** A consistent copy of everything the screens show. Call through [read]. */
    fun snapshot(): SyncSnapshot {
        fun snap(s: SpaceState) = SpaceSnap(
            s.copy(members = s.members.map { it.copy() }.toMutableList(), keys = HashMap(s.keys), pins = HashMap(s.pins), claims = HashMap(s.claims), requests = HashMap(s.requests)),
            if (s.isTeam) teamItems(s.sid) else emptyList(),
            isAdmin(s), hasCurrentKey(s), lockedCount(s.sid),
            if (s.active && hasCurrentKey(s) && s.invite != null) linkFor(s) else null
        )
        return SyncSnapshot(
            true,
            db.displayName,
            teams().sortedBy { it.joinedAt }.map(::snap),
            pairs().sortedBy { it.joinedAt }.map(::snap),
            db.shared.mapValues { HashMap(it.value) }
        )
    }

    /** For tests: wait until everything queued so far has run. */
    suspend fun idle() = withContext(serial) { }
}
