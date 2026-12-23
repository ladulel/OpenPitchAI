package com.openpitchai.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The four reply kinds of the agent contract (Handoff 1.3): talk only, a whole drill shown as a Ghost Diff,
 * a surgical change to the drill on the pitch, or a full session plan.
 */
enum class ReplyKind { CHAT_ONLY, EXERCISE, PATCH, SESSION }

/**
 * A surgical change to the live drill. App-level agent protocol, not part of the .openpitchai file format:
 * ids refer to elements already on the pitch; [add] holds new elements in the normal schema shapes.
 */
data class AgentPatch(
    val remove: List<String> = emptyList(),
    val moves: List<PatchMove> = emptyList(),
    val addPlayers: List<Player> = emptyList(),
    val addEquipment: List<Equipment> = emptyList(),
    val addLines: List<Line> = emptyList(),
    val addZones: List<Zone> = emptyList(),
    val addLabels: List<Label> = emptyList(),
    val pitch: PitchPreset? = null,
    val horizontal: Boolean? = null,
    val tidy: Boolean = false,
    /** Re-balance to this many players; 0 or null leaves the count alone. */
    val headcount: Int? = null
) {
    val isEmpty get() = remove.isEmpty() && moves.isEmpty() && addPlayers.isEmpty() && addEquipment.isEmpty() &&
        addLines.isEmpty() && addZones.isEmpty() && addLabels.isEmpty() && pitch == null && horizontal == null &&
        !tidy && (headcount ?: 0) <= 0
}

data class PatchMove(val id: String, val x: Float, val y: Float)

/**
 * What the Co-Coach hands the UI, whoever answered (offline engine, a cloud agent, Gemini Nano):
 * a message, plus for EXERCISE / PATCH the full proposed drill for the Ghost Diff, or a session plan.
 */
data class AgentOutcome(
    val kind: ReplyKind,
    val message: String,
    val proposal: Exercise? = null,
    val session: Session? = null,
    val source: String,
    /** A side note for the coach (fallback model used, items dropped, refusal reason). */
    val note: String? = null,
    val failed: Boolean = false
)

/** A validated agent reply. Everything in here has been through [Codec.sanitize] and [AgentProtocol.repair]. */
data class AgentReply(
    val kind: ReplyKind = ReplyKind.CHAT_ONLY,
    val message: String = "",
    val exercise: Exercise? = null,
    val session: Session? = null,
    val patch: AgentPatch? = null,
    /** Elements the decoder had to drop because they did not fit the schema. */
    val dropped: Int = 0
)

/**
 * Reads AI output defensively. Nothing from a model is trusted: the JSON is found inside prose or code fences,
 * enum spellings are normalised, every element is decoded on its own (one bad player does not sink the drill),
 * then numbers are clamped ([Codec.sanitize]) and references repaired ([repair]).
 */
object AgentProtocol {

    private val lenient = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        explicitNulls = false
    }
    private val encoder = Json { encodeDefaults = true; explicitNulls = false }

    /** The first complete top-level JSON object in [raw], or null. Handles fences, prose and braces inside strings. */
    fun extractJsonObject(raw: String): JsonObject? {
        var start = raw.indexOf('{')
        while (start >= 0) {
            var depth = 0; var inString = false; var escape = false
            for (i in start until raw.length) {
                val c = raw[i]
                if (inString) {
                    when { escape -> escape = false; c == '\\' -> escape = true; c == '"' -> inString = false }
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            val obj = runCatching { lenient.parseToJsonElement(raw.substring(start, i + 1)) as? JsonObject }.getOrNull()
                            if (obj != null) return obj
                            break
                        }
                    }
                }
            }
            start = raw.indexOf('{', start + 1)
        }
        return null
    }

    /** Decodes a model's raw text into a validated reply; null when it holds no JSON object at all. */
    fun decode(raw: String): AgentReply? {
        val root = extractJsonObject(raw) ?: return null
        var dropped = 0
        val kindText = root.str("actionType") ?: root.str("mode") ?: root.str("type")
        val message = (root.str("message") ?: root.str("reply") ?: root.str("assistantMessage") ?: root.str("text") ?: "").trim()

        val exercise = (root["exercise"] as? JsonObject)?.let { decodeExercise(it) }?.also { dropped += it.second }?.first
        val session = (root["session"] as? JsonObject)?.let { decodeSession(it) }?.also { dropped += it.second }?.first
        val patch = (root["patch"] as? JsonObject)?.let { decodePatch(it) }?.also { dropped += it.second }?.first

        // The declared kind must be backed by its payload; otherwise fall back to what actually arrived.
        val declared = runCatching { ReplyKind.valueOf(kindText!!.trim().uppercase().replace('-', '_').replace(' ', '_')) }.getOrNull()
        val kind = when {
            declared == ReplyKind.EXERCISE && exercise != null -> ReplyKind.EXERCISE
            declared == ReplyKind.SESSION && session != null && session.exercises.isNotEmpty() -> ReplyKind.SESSION
            declared == ReplyKind.PATCH && patch != null && !patch.isEmpty -> ReplyKind.PATCH
            declared == ReplyKind.CHAT_ONLY -> ReplyKind.CHAT_ONLY
            exercise != null -> ReplyKind.EXERCISE
            patch != null && !patch.isEmpty -> ReplyKind.PATCH
            session != null && session.exercises.isNotEmpty() -> ReplyKind.SESSION
            else -> ReplyKind.CHAT_ONLY
        }
        return AgentReply(
            kind = kind,
            message = message.take(4000),
            exercise = exercise.takeIf { kind == ReplyKind.EXERCISE },
            session = session.takeIf { kind == ReplyKind.SESSION },
            patch = patch.takeIf { kind == ReplyKind.PATCH },
            dropped = dropped
        )
    }

    // ---- element-wise decoding ----

    fun decodeExercise(obj: JsonObject): Pair<Exercise, Int> {
        val g = (obj["graphic"] as? JsonObject)?.let { decodeGraphic(it) } ?: (Graphic.blank() to 0)
        val shell = JsonObject(normalizeEnums(obj).filterKeys { it != "graphic" } + ("graphic" to JsonObject(mapOf("pitch" to JsonPrimitive(g.first.pitch.name)))))
        val meta = runCatching { lenient.decodeFromJsonElement<Exercise>(shell) }.getOrElse { Exercise(graphic = g.first) }
        val ex = meta.copy(
            title = meta.title?.take(120),
            coachingPoints = meta.coachingPoints.map { it.take(300) }.take(12),
            tags = meta.tags.map { it.take(32) }.take(10),
            graphic = g.first
        )
        return Codec.sanitize(ex).let { it.copy(graphic = repair(it.graphic)) } to g.second
    }

    fun decodeSession(obj: JsonObject): Pair<Session, Int> {
        var dropped = 0
        val exercises = (obj["exercises"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let { decodeExercise(it) }?.also { dropped += it.second }?.first
        }.take(12)
        val shell = JsonObject(normalizeEnums(obj).filterKeys { it != "exercises" } + ("exercises" to JsonArray(emptyList())))
        val meta = runCatching { lenient.decodeFromJsonElement<Session>(shell) }.getOrElse { Session(exercises = emptyList()) }
        return Codec.sanitize(meta.copy(title = meta.title?.take(120), exercises = exercises)) to dropped
    }

    fun decodeGraphic(obj: JsonObject): Pair<Graphic, Int> {
        val o = normalizeEnums(obj)
        val pitch = enumOrNull<PitchPreset>(o.str("pitch")) ?: PitchPreset.HALF_PITCH
        var dropped = 0
        fun <T> list(key: String, decode: (JsonObject) -> T?): List<T> =
            (o[key] as? JsonArray).orEmpty().mapNotNull { el -> (el as? JsonObject)?.let(decode).also { if (it == null) dropped++ } }

        var playerIndex = 0
        val players = list("players") { p ->
            playerIndex++
            val withLabel = if (p.str("label").isNullOrBlank()) JsonObject(p + ("label" to JsonPrimitive("$playerIndex"))) else p
            runCatching { lenient.decodeFromJsonElement<Player>(withLabel) }.getOrNull()
        }
        val equipment = list("equipment") { runCatching { lenient.decodeFromJsonElement<Equipment>(it) }.getOrNull() }
        val lines = list("lines") { runCatching { lenient.decodeFromJsonElement<Line>(it) }.getOrNull() }
        val zones = list("zones") { runCatching { lenient.decodeFromJsonElement<Zone>(it) }.getOrNull() }
        val labels = list("labels") { runCatching { lenient.decodeFromJsonElement<Label>(it) }.getOrNull() }
        val upy = o["unitsPerYard"]?.let { (it as? JsonPrimitive)?.floatOrNull }
        val shellKeys = setOf("isHorizontalPitch", "showVerticalChannels", "showFieldThirds", "displayUnit", "homeKit", "awayKit", "neutralKit")
        val shell = JsonObject(o.filterKeys { it in shellKeys } + ("pitch" to JsonPrimitive(pitch.name)))
        val base = runCatching { lenient.decodeFromJsonElement<Graphic>(shell) }.getOrElse { Graphic(pitch = pitch) }
        val g = base.copy(
            unitsPerYard = upy ?: PitchSpecs.of(pitch).fitUnitsPerYard,
            players = players.take(40), equipment = equipment.take(120), lines = lines.take(80),
            zones = zones.take(30), labels = labels.take(30)
        )
        return g to dropped
    }

    fun decodePatch(obj: JsonObject): Pair<AgentPatch, Int> {
        val o = normalizeEnums(obj)
        var dropped = 0
        val add = (o["add"] as? JsonObject)?.let { JsonObject(mapOf("pitch" to JsonPrimitive("HALF_PITCH")) + it) }
        val added = add?.let { decodeGraphic(it) }?.also { dropped += it.second }?.first
        val moves = ((o["update"] ?: o["move"] ?: o["moves"]) as? JsonArray).orEmpty().mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null.also { dropped++ }
            val id = m.str("id"); val x = m.num("x"); val y = m.num("y")
            if (id == null || x == null || y == null) { dropped++; null } else PatchMove(id, x, y)
        }
        val remove = (o["remove"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        return AgentPatch(
            remove = remove,
            moves = moves,
            addPlayers = added?.players.orEmpty(),
            addEquipment = added?.equipment.orEmpty(),
            addLines = added?.lines.orEmpty(),
            addZones = added?.zones.orEmpty(),
            addLabels = added?.labels.orEmpty(),
            pitch = enumOrNull<PitchPreset>(o.str("pitch")),
            horizontal = (o["isHorizontalPitch"] as? JsonPrimitive)?.booleanOrNull,
            tidy = (o["tidy"] as? JsonPrimitive)?.booleanOrNull ?: false,
            headcount = (o["headcount"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.coerceAtMost(40)
        ) to dropped
    }

    /** Applies [patch] to [g] as one change; the result is sanitized and repaired like any other agent output. */
    fun applyPatch(g: Graphic, patch: AgentPatch): Graphic {
        var out = g
        // Same rule as the Pitch sheet: a preset change keeps real-world sizes; on a preview nothing is left off the pitch.
        patch.pitch?.let { if (it != out.pitch) { out = GraphicOps.switchPreset(out, it); if (GraphicOps.offPitchCount(out) > 0) out = GraphicOps.fitIntoPitch(out) } }
        patch.horizontal?.let { if (it != out.isHorizontalPitch) out = GraphicOps.togglePitchOrientation(out) }
        out = GraphicOps.delete(out, patch.remove.toSet())
        for (m in patch.moves) out = GraphicOps.setPosition(out, m.id, m.x, m.y)
        val taken = HashSet<String>().apply {
            out.players.forEach { add(it.id) }; out.equipment.forEach { add(it.id) }; out.lines.forEach { add(it.id) }
            out.zones.forEach { add(it.id) }; out.labels.forEach { add(it.id) }
        }
        fun fresh(id: String, prefix: String) = if (taken.add(id)) id else newId(prefix).also { taken += it }
        // New players keep per-team numbering when the agent leaves labels out or repeats one.
        val newPlayers = ArrayList<Player>()
        for (p in patch.addPlayers) {
            val clash = (out.players + newPlayers).any { it.team == p.team && it.label == p.label }
            val label = if (clash) GraphicOps.nextPlayerLabel(out.copy(players = out.players + newPlayers), p.team) else p.label
            newPlayers += p.copy(id = fresh(p.id, "p"), label = label)
        }
        out = out.copy(
            players = out.players + newPlayers,
            equipment = out.equipment + patch.addEquipment.map { it.copy(id = fresh(it.id, "e")) },
            lines = out.lines + patch.addLines.map { it.copy(id = fresh(it.id, "l")) },
            zones = out.zones + patch.addZones.map { it.copy(id = fresh(it.id, "z")) },
            labels = out.labels + patch.addLabels.map { it.copy(id = fresh(it.id, "t")) }
        )
        patch.headcount?.let { out = LayoutTidier.rebalanceHeadcount(out, it) }
        if (patch.tidy) out = LayoutTidier.tidy(out).graphic
        return repair(Codec.sanitize(out))
    }

    // ---- repair ----

    private val hex = Regex("^#[0-9A-Fa-f]{6}$")

    /** Fixes what [Codec.validate] would flag: duplicate ids, dangling ball attachments, bad colours, long labels. */
    fun repair(g: Graphic): Graphic {
        val seen = HashSet<String>()
        fun uniq(id: String, prefix: String) = if (id.isNotBlank() && id.length <= 64 && seen.add(id)) id else newId(prefix).also { seen += it }
        fun col(c: String?) = c?.takeIf { hex.matches(it) }
        fun kit(k: Kit?) = k?.takeIf { hex.matches(it.primaryColorHex) }?.let {
            it.copy(secondaryColorHex = col(it.secondaryColorHex), gkColorHex = col(it.gkColorHex), name = it.name?.take(40))
        }
        val players = g.players.map { it.copy(id = uniq(it.id, "p"), label = it.label.trim().take(12).ifEmpty { "?" }) }
        val playerIds = players.map { it.id }.toSet()
        return g.copy(
            homeKit = kit(g.homeKit), awayKit = kit(g.awayKit), neutralKit = kit(g.neutralKit),
            players = players,
            equipment = g.equipment.map {
                it.copy(id = uniq(it.id, "e"), colorHex = col(it.colorHex), attachedToPlayerId = it.attachedToPlayerId?.takeIf { p -> p in playerIds })
            },
            lines = g.lines.map { it.copy(id = uniq(it.id, "l"), colorHex = col(it.colorHex)) },
            zones = g.zones.map { it.copy(id = uniq(it.id, "z"), colorHex = col(it.colorHex)) },
            labels = g.labels.map { it.copy(id = uniq(it.id, "t"), colorHex = col(it.colorHex), text = it.text.take(200)) }
        )
    }

    /** New ids for a whole session and its exercises, so an agent's "ex1" can never overwrite a saved drill. */
    fun freshIds(s: Session): Session = s.copy(id = newId("s"), exercises = s.exercises.map { it.copy(id = newId("ex"), parentExerciseId = null) })

    // ---- helpers ----

    private val enumKeys = setOf("team", "type", "style", "shape", "pitch", "displayUnit", "intensityLoad")

    /** Upper-cases enum values ("home" -> "HOME", "solid pass" -> "SOLID_PASS") anywhere in the tree. */
    fun normalizeEnums(o: JsonObject): JsonObject = JsonObject(o.mapValues { (k, v) -> normalizeValue(k, v) })

    private fun normalizeValue(key: String, v: JsonElement): JsonElement = when (v) {
        is JsonObject -> normalizeEnums(v)
        is JsonArray -> JsonArray(v.map { normalizeValue(key, it) })
        is JsonPrimitive -> if (key in enumKeys && v.isString) JsonPrimitive(v.content.trim().uppercase().replace('-', '_').replace(' ', '_')) else v
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.num(key: String): Float? = (this[key] as? JsonPrimitive)?.let { it.floatOrNull ?: it.content.toFloatOrNull() }
    private inline fun <reified E : Enum<E>> enumOrNull(s: String?): E? =
        s?.let { v -> runCatching { enumValueOf<E>(v.trim().uppercase().replace('-', '_').replace(' ', '_')) }.getOrNull() }

    /** Compact JSON of the live drill for the agent's context (ids kept so PATCH can refer to them). */
    fun graphicJson(g: Graphic): String = encoder.encodeToJsonElement(g).toString()
    fun exerciseJson(e: Exercise): String = encoder.encodeToJsonElement(e).toString()
}

/** Kept for callers of the round-1 API: tolerant parse returning the validated reply. */
fun Codec.decodeAgentReply(raw: String): AgentReply? = AgentProtocol.decode(raw)
