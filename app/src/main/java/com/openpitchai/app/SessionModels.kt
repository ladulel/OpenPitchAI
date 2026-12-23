@file:OptIn(ExperimentalSerializationApi::class)

package com.openpitchai.app

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

// Mirrors schema/openpitchai.schema.json (v1). Field names, enum values and ranges must stay in
// sync with that file; the web app reads the same format. Optional fields without a schema default
// are nullable (omitted when null); booleans/numbers carry the defaults noted on each class.

fun newId(prefix: String = ""): String = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

enum class FileKind {
    @SerialName("session") SESSION,
    @SerialName("exercise") EXERCISE,
    @SerialName("pack") PACK
}

enum class MeasurementUnit(val short: String, val perYard: Float) {
    YARDS("yd", 1f),
    METERS("m", 0.9144f)
}

enum class IntensityLoad(val label: String) {
    LOW_TECHNICAL("Low / technical"),
    MEDIUM_TACTICAL("Medium / tactical"),
    HIGH_CONDITIONING("High / conditioning")
}

enum class PitchPreset(val label: String) {
    FULL_11V11("11v11 full pitch"),
    HALF_PITCH("Half pitch"),
    BUILD_UP_THIRD("Build-up third"),
    SET_PIECE_BOX("Set-piece box"),
    NINE_V_NINE("9v9 pitch"),
    SEVEN_V_SEVEN("7v7 pitch"),
    PENALTY_BOX("Penalty box"),
    BLANK_GRASS("Blank grass")
}

enum class Team { HOME, AWAY, NEUTRAL, GOALKEEPER }

enum class EquipmentType(val label: String) {
    BALL("Ball"),
    CONE("Cone"),
    DISC_MARKER("Disc"),
    GOAL_FULL("Goal"),
    GOAL_MINI("Mini goal"),
    MANNEQUIN("Mannequin"),
    COACH("Coach"),
    POLE("Pole"),
    HURDLE("Hurdle"),
    AGILITY_LADDER("Ladder"),
    REBOUNDER("Rebounder")
}

enum class LineStyle(val label: String) {
    SOLID_PASS("Pass"),
    DASHED_RUN("Run"),
    SNAKED_DRIBBLE("Dribble"),
    TRANSITION_COUNTER("Transition"),
    SHOT("Shot")
}

enum class ZoneShape { RECTANGLE, ELLIPSE }

@Serializable
data class Trigger(val ifCondition: String, val thenAction: String)

@Serializable
data class Kit(
    val name: String? = null,
    val primaryColorHex: String,
    val secondaryColorHex: String? = null,
    val gkColorHex: String? = null
)

@Serializable
data class Player(
    @EncodeDefault val id: String = newId("p"),
    val x: Float,
    val y: Float,
    val team: Team,
    val label: String,
    /** Degrees clockwise from "up" (towards y=0). The schema leaves the zero direction open; this is the app's choice. */
    val facingAngle: Float? = null,
    val scale: Float = 1f,
    val linkedUnitId: String? = null,
    val showCoverShadow: Boolean = false,
    val showGkAngleArc: Boolean = false,
    val squadPlayerId: String? = null
)

@Serializable
data class Equipment(
    @EncodeDefault val id: String = newId("e"),
    val type: EquipmentType,
    val x: Float,
    val y: Float,
    val rotation: Float = 0f,
    val colorHex: String? = null,
    val scale: Float = 1f,
    val attachedToPlayerId: String? = null
)

@Serializable
data class Line(
    @EncodeDefault val id: String = newId("l"),
    val style: LineStyle,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val controlX: Float? = null,
    val controlY: Float? = null,
    val hasArrow: Boolean = true,
    val colorHex: String? = null,
    val strokeWidth: Float = 4f,
    val sequenceNumber: Int? = null
)

/** A plain line (no arrowhead): the "Line" tool stores SOLID_PASS (solid) or DASHED_RUN (dashed) with hasArrow = false. */
fun Line.isPlain(): Boolean = !hasArrow && (style == LineStyle.SOLID_PASS || style == LineStyle.DASHED_RUN)

@Serializable
data class Zone(
    @EncodeDefault val id: String = newId("z"),
    val shape: ZoneShape = ZoneShape.RECTANGLE,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val colorHex: String? = null,
    val alpha: Float = 0.2f,
    val isLocked: Boolean = false,
    val zIndex: Int = 0
)

@Serializable
data class Label(
    @EncodeDefault val id: String = newId("t"),
    val x: Float,
    val y: Float,
    val text: String,
    val colorHex: String? = null,
    val rotation: Float = 0f
)

@Serializable
data class Graphic(
    val pitch: PitchPreset,
    // Always written, even when true, so other readers never have to guess the default orientation.
    @EncodeDefault val isHorizontalPitch: Boolean = true,
    val showVerticalChannels: Boolean = false,
    val showFieldThirds: Boolean = false,
    val unitsPerYard: Float = 25f,
    val displayUnit: MeasurementUnit = MeasurementUnit.YARDS,
    val homeKit: Kit? = null,
    val awayKit: Kit? = null,
    val neutralKit: Kit? = null,
    val players: List<Player> = emptyList(),
    val equipment: List<Equipment> = emptyList(),
    val lines: List<Line> = emptyList(),
    val zones: List<Zone> = emptyList(),
    val labels: List<Label> = emptyList()
) {
    val isEmpty: Boolean
        get() = players.isEmpty() && equipment.isEmpty() && lines.isEmpty() && zones.isEmpty() && labels.isEmpty()

    companion object {
        /** A fresh, empty graphic sized so the whole preset fits the 0..1000 world. */
        fun blank(preset: PitchPreset = PitchPreset.HALF_PITCH, horizontal: Boolean = true) = Graphic(
            pitch = preset,
            isHorizontalPitch = horizontal,
            unitsPerYard = PitchSpecs.of(preset).fitUnitsPerYard
        )
    }
}

@Serializable
data class SquadPlayer(
    @EncodeDefault val id: String = newId("sq"),
    val name: String,
    val number: String? = null,
    val position: String? = null,
    val benchOrder: Int? = null,
    val subMinute: Int? = null
)

@Serializable
data class Exercise(
    @EncodeDefault val id: String = newId("ex"),
    val title: String? = null,
    val durationMinutes: Int? = null,
    val sets: Int? = null,
    val repsOrInterval: String? = null,
    val fieldDimensions: String? = null,
    val intensityLoad: IntensityLoad? = null,
    val setupNotes: String? = null,
    val rulesAndScoring: String? = null,
    val coachingPoints: List<String> = emptyList(),
    val triggers: List<Trigger> = emptyList(),
    val tags: List<String> = emptyList(),
    val parentExerciseId: String? = null,
    val graphic: Graphic,
    /** Sync only (docs/SYNC_PROTOCOL.md 7.1): last edit, ISO-8601 UTC with milliseconds. Omitted when null. */
    val updatedAt: String? = null,
    /** Sync only: team member ID of the author of a shared item. Omitted when null. */
    val authorId: String? = null
) {
    val displayTitle: String get() = title?.takeIf { it.isNotBlank() } ?: "Untitled exercise"
    /** Without the sync-only fields: what the local library and exports keep. */
    fun stripSync(): Exercise = if (updatedAt == null && authorId == null) this else copy(updatedAt = null, authorId = null)
}

@Serializable
data class Session(
    @EncodeDefault val id: String = newId("s"),
    val title: String? = null,
    val date: String? = null,
    val ageGroup: String? = null,
    val playerCount: Int? = null,
    val topicTags: List<String> = emptyList(),
    val targetDurationMinutes: Int? = null,
    val intensity: Int? = null,
    val debriefNotes: String? = null,
    val isMatchdayLineup: Boolean = false,
    val squadRoster: List<SquadPlayer> = emptyList(),
    val exercises: List<Exercise>,
    /** Sync only (docs/SYNC_PROTOCOL.md 7.1): last edit, ISO-8601 UTC with milliseconds. Omitted when null. */
    val updatedAt: String? = null,
    /** Sync only: team member ID of the author of a shared item. Omitted when null. */
    val authorId: String? = null
) {
    val displayTitle: String get() = title?.takeIf { it.isNotBlank() } ?: "Untitled session"
    /** Without the sync-only fields (here and in every exercise): what the local library and exports keep. */
    fun stripSync(): Session = copy(updatedAt = null, authorId = null, exercises = exercises.map { it.stripSync() })
}

@Serializable
data class Pack(
    val name: String,
    val author: String? = null,
    val license: String? = null,
    val description: String? = null,
    val exercises: List<Exercise>
)

/** Top-level file: exactly one of [session], [exercise], [pack] is set, matching [kind]. */
@Serializable
data class OpenPitchFile(
    @EncodeDefault val app: String = APP_NAME,
    @EncodeDefault val schemaVersion: Int = SCHEMA_VERSION,
    val kind: FileKind,
    val session: Session? = null,
    val exercise: Exercise? = null,
    val pack: Pack? = null
) {
    companion object {
        const val APP_NAME = "OpenPitchAI"
        const val SCHEMA_VERSION = 1
        fun of(session: Session) = OpenPitchFile(kind = FileKind.SESSION, session = session)
        fun of(exercise: Exercise) = OpenPitchFile(kind = FileKind.EXERCISE, exercise = exercise)
        fun of(pack: Pack) = OpenPitchFile(kind = FileKind.PACK, pack = pack)
    }
}
