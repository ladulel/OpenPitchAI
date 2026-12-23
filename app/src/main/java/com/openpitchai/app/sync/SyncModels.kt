package com.openpitchai.app.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// ---- what the relay sends (docs/SYNC_PROTOCOL.md 5.3, 5.4); unknown fields are ignored (section 11) ----

@Serializable
data class Envelope(
    val id: String,
    val type: String,
    val author: String = "",
    val epoch: Int = 0,
    val nonce: String? = null,
    val ct: String? = null,
    val updatedAt: String,
    val seq: Long = 0,
    val size: Long = 0,
    val deleted: Boolean = false,
    val deletedBy: String? = null
)

@Serializable data class MemberInfo(val id: String, val role: String = "member", val joinedAt: String = "")
@Serializable data class LadderEntry(val epoch: Int, val nonce: String, val ct: String)
/** A PIN claim waiting on this device (5.4). [intro] is null until the joiner has sent it; [expiresAt] is the approval deadline. */
@Serializable data class PendingClaim(val inviteId: String, val eph: String, val claimedAt: String = "", val expiresAt: String = "", val intro: Sealed? = null)

@Serializable
data class SpaceInfo(
    val id: String,
    val kind: String,
    val epoch: Int,
    val rev: Long = 0,
    val seq: Long = 0,
    val admin: String? = null,
    val members: List<MemberInfo> = emptyList(),
    val ladder: List<LadderEntry> = emptyList(),
    val wraps: List<Wrap> = emptyList(),
    val needsKey: List<String> = emptyList(),
    val needsRotation: Boolean = false,
    val pendingClaims: List<PendingClaim> = emptyList(),
    val serverTime: String? = null
)

@Serializable
data class Changes(val seq: Long, val rev: Long, val items: List<Envelope> = emptyList(), val more: Boolean = false, val resync: Boolean = false)

/** One push from any transport (section 9): `t` is "sync" or "error". */
@Serializable
data class PushMessage(
    val t: String,
    val sid: String = "",
    val seq: Long = 0,
    val rev: Long = 0,
    val items: List<Envelope> = emptyList(),
    val more: Boolean = false,
    val resync: Boolean = false,
    val error: String? = null,
    val serverTime: String? = null
)

@Serializable data class Sub(val sid: String, val mid: String, val tok: String, val since: Long, val rev: Long)

// ---- what this device keeps (encrypted at rest, see SyncStorage) ----

@Serializable
data class Member(
    val id: String,
    var role: String = "member",
    var joinedAt: String = "",
    var name: String? = null,
    var pub: String? = null,
    var device: String? = null
)

@Serializable data class PinState(val d: String, val pub: String, val pin: String, val expiresAt: String)
/** What this device did with a PIN claim: [outcome] is "approved" or "denied". */
@Serializable data class ClaimState(val sas: String, val at: String, val name: String? = null, val device: String? = null, val outcome: String = "approved")

/** Someone who entered one of our PINs and waits for Approve or Deny (6.3). [name] is null until their intro has decrypted. */
@Serializable data class JoinRequest(
    val inviteId: String, val sas: String, val eph: String, val claimedAt: String, val expiresAt: String,
    val name: String? = null, val device: String? = null
)

@Serializable
data class SpaceState(
    val sid: String,
    val kind: String,
    val relay: String,
    var name: String,
    val memberId: String,
    val token: String,
    val keyPair: KeyPairB64,
    var keys: MutableMap<String, String>,
    var epoch: Int,
    var invite: String? = null,
    var admin: String? = null,
    var members: MutableList<Member> = mutableListOf(),
    var since: Long = 0,
    var rev: Long = 0,
    val joinedAt: String,
    var needsKey: List<String> = emptyList(),
    var removed: Boolean = false,
    var gone: Boolean = false,
    var pins: MutableMap<String, PinState> = mutableMapOf(),
    var claims: MutableMap<String, ClaimState> = mutableMapOf(),
    var requests: MutableMap<String, JoinRequest> = mutableMapOf()
) {
    val isTeam get() = kind == "team"
    val active get() = !removed && !gone
}

/** The decrypted mirror of one relay item. [data] is a complete .openpitchai file (JSON) for `type: item`. */
@Serializable
data class StoredItem(
    val sid: String,
    val id: String,
    val type: String,
    val author: String,
    val updatedAt: String,
    val epoch: Int,
    val kind: String? = null,
    val data: String? = null,
    val src: String? = null,
    val locked: Boolean = false,
    val env: Envelope? = null,
    val profile: JsonObject? = null,
    /** SHA-256 (hex) of the ciphertext this copy came from, to skip our own writes when the relay echoes them. */
    val ctHash: String? = null
)

@Serializable
data class OutboxEntry(
    val sid: String,
    val id: String,
    val type: String,
    val op: String,
    val n: Long,
    val editedAt: String,
    val kind: String? = null,
    val data: String? = null,
    val src: String? = null,
    val plain: JsonObject? = null
) {
    val key get() = "$sid/$id"
}

@Serializable data class TransportMemo(val t: String, val at: Long)

@Serializable
data class SyncDb(
    var displayName: String = "",
    val spaces: MutableMap<String, SpaceState> = mutableMapOf(),
    val items: MutableMap<String, StoredItem> = mutableMapOf(),
    val outbox: MutableMap<String, OutboxEntry> = mutableMapOf(),
    /** Local library id -> (team space id -> shared item id). */
    val shared: MutableMap<String, MutableMap<String, String>> = mutableMapOf(),
    val transports: MutableMap<String, TransportMemo> = mutableMapOf(),
    /** Each relay's push mode (9.6), kept so start-up needs no wait: relay base -> live or poll. */
    val pushModes: MutableMap<String, PushMemo> = mutableMapOf()
)

object SyncJson {
    /** For relay messages and plaintexts: unknown keys are ignored (section 11). */
    val lenient = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    /** For what this device stores. */
    val store = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
}

object SyncTime {
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    fun iso(ms: Long): String = fmt.format(Instant.ofEpochMilli(ms))
    fun ms(iso: String): Long? = try { Instant.parse(iso).toEpochMilli() } catch (_: Exception) { null }
    fun plusMs(iso: String, d: Long): String = ms(iso)?.let { iso(it + d) } ?: iso
    fun max(a: String, b: String) = if (a > b) a else b
}
