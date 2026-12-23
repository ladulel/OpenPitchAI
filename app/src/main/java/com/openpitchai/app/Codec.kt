package com.openpitchai.app

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class CodecException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Reads and writes .openpitchai files (JSON) and repairs/validates AI-generated content. */
object Codec {
    private val strict = Json {
        ignoreUnknownKeys = false
        encodeDefaults = false
        explicitNulls = false
    }
    private val pretty = Json(strict) { prettyPrint = true }

    fun encode(file: OpenPitchFile, prettyPrint: Boolean = false): String =
        (if (prettyPrint) pretty else strict).encodeToString(OpenPitchFile.serializer(), file)

    fun encode(session: Session, prettyPrint: Boolean = false) = encode(OpenPitchFile.of(session), prettyPrint)
    fun encode(exercise: Exercise, prettyPrint: Boolean = false) = encode(OpenPitchFile.of(exercise), prettyPrint)
    fun encode(pack: Pack, prettyPrint: Boolean = false) = encode(OpenPitchFile.of(pack), prettyPrint)

    /** Parses and checks the header and payload; unknown fields are rejected. Does not range-check values: see [validate]. */
    fun decode(text: String): OpenPitchFile {
        val file = try {
            strict.decodeFromString(OpenPitchFile.serializer(), text)
        } catch (e: SerializationException) {
            throw CodecException(e.message ?: "Invalid file", e)
        } catch (e: IllegalArgumentException) {
            throw CodecException(e.message ?: "Invalid file", e)
        }
        if (file.app != OpenPitchFile.APP_NAME) throw CodecException("Not an OpenPitchAI file (app='${file.app}')")
        if (file.schemaVersion != OpenPitchFile.SCHEMA_VERSION) {
            throw CodecException("Unsupported schemaVersion ${file.schemaVersion}")
        }
        val ok = when (file.kind) {
            FileKind.SESSION -> file.session != null
            FileKind.EXERCISE -> file.exercise != null
            FileKind.PACK -> file.pack != null
        }
        if (!ok) throw CodecException("kind='${file.kind.name.lowercase()}' but that payload is missing")
        return file
    }

    fun decodeExercise(text: String): Exercise =
        decode(text).exercise ?: throw CodecException("File is not an exercise")

    fun decodeSession(text: String): Session =
        decode(text).session ?: throw CodecException("File is not a session")

    // ---- sanitize: clamp numbers into the ranges the schema allows ----

    fun sanitize(file: OpenPitchFile): OpenPitchFile = file.copy(
        session = file.session?.let(::sanitize),
        exercise = file.exercise?.let(::sanitize),
        pack = file.pack?.let { it.copy(exercises = it.exercises.map(::sanitize)) }
    )

    fun sanitize(s: Session): Session = s.copy(
        playerCount = s.playerCount?.coerceIn(1, 40),
        targetDurationMinutes = s.targetDurationMinutes?.coerceIn(1, 300),
        intensity = s.intensity?.coerceIn(0, 10),
        exercises = s.exercises.map(::sanitize)
    )

    fun sanitize(e: Exercise): Exercise = e.copy(
        durationMinutes = e.durationMinutes?.coerceIn(1, 300),
        sets = e.sets?.coerceIn(1, 50),
        graphic = sanitize(e.graphic)
    )

    fun sanitize(g: Graphic): Graphic = g.copy(
        unitsPerYard = g.unitsPerYard.finiteOr(25f).coerceIn(4f, 100f),
        players = g.players.map {
            it.copy(
                x = it.x.coord(), y = it.y.coord(),
                facingAngle = it.facingAngle?.angle(),
                scale = it.scale.finiteOr(1f).coerceIn(0.3f, 3f)
            )
        },
        equipment = g.equipment.map {
            it.copy(
                x = it.x.coord(), y = it.y.coord(),
                rotation = it.rotation.angle(),
                scale = it.scale.finiteOr(1f).coerceIn(0.3f, 3f)
            )
        },
        lines = g.lines.map {
            it.copy(
                startX = it.startX.coord(), startY = it.startY.coord(),
                endX = it.endX.coord(), endY = it.endY.coord(),
                controlX = it.controlX?.coord(), controlY = it.controlY?.coord(),
                strokeWidth = it.strokeWidth.finiteOr(4f).coerceIn(1f, 20f),
                sequenceNumber = it.sequenceNumber?.coerceIn(1, 99)
            )
        },
        zones = g.zones.map {
            it.copy(
                x = it.x.coord(), y = it.y.coord(),
                width = it.width.finiteOr(1f).coerceIn(1f, 1000f),
                height = it.height.finiteOr(1f).coerceIn(1f, 1000f),
                alpha = it.alpha.finiteOr(0.2f).coerceIn(0f, 1f)
            )
        },
        labels = g.labels.map { it.copy(x = it.x.coord(), y = it.y.coord(), rotation = it.rotation.angle()) }
    )

    private fun Float.finiteOr(fallback: Float) = if (isFinite()) this else fallback
    private fun Float.coord() = finiteOr(500f).coerceIn(0f, 1000f)
    private fun Float.angle() = finiteOr(0f).coerceIn(-360f, 360f)

    // ---- validate: report schema violations that sanitize does not repair ----

    private val hex = Regex("^#[0-9A-Fa-f]{6}$")

    fun validate(file: OpenPitchFile): List<String> {
        val problems = mutableListOf<String>()
        file.session?.let { checkSyncFields("session '${it.id}'", it.updatedAt, it.authorId, problems) }
        file.session?.exercises?.forEach { validate(it, problems) }
        file.exercise?.let { validate(it, problems) }
        file.pack?.exercises?.forEach { validate(it, problems) }
        return problems
    }

    /** Schema pattern for the optional sync timestamp (ISO-8601 UTC). */
    private val isoUtc = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?Z$")

    private fun checkSyncFields(at: String, updatedAt: String?, authorId: String?, out: MutableList<String>) {
        if (updatedAt != null && !isoUtc.matches(updatedAt)) out += "$at: updatedAt must be ISO-8601 UTC"
        if (authorId != null && authorId.length !in 1..64) out += "$at: authorId must be 1..64 chars"
    }

    private fun validate(e: Exercise, out: MutableList<String>) {
        val at = "exercise '${e.id}'"
        if (e.id.isEmpty() || e.id.length > 64) out += "$at: id must be 1..64 chars"
        checkSyncFields(at, e.updatedAt, e.authorId, out)
        val g = e.graphic
        val ids = (g.players.map { it.id } + g.equipment.map { it.id } + g.lines.map { it.id } +
            g.zones.map { it.id } + g.labels.map { it.id })
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += "$at: duplicate element id '$it'" }
        val playerIds = g.players.map { it.id }.toSet()
        g.equipment.forEach { eq ->
            eq.attachedToPlayerId?.let { if (it !in playerIds) out += "$at: ${eq.id} attached to unknown player '$it'" }
        }
        (g.equipment.mapNotNull { it.colorHex } + g.lines.mapNotNull { it.colorHex } +
            g.zones.mapNotNull { it.colorHex } + g.labels.mapNotNull { it.colorHex } +
            listOfNotNull(g.homeKit, g.awayKit, g.neutralKit).flatMap {
                listOfNotNull(it.primaryColorHex, it.secondaryColorHex, it.gkColorHex)
            }).filter { !hex.matches(it) }.forEach { out += "$at: bad colour '$it'" }
        g.players.filter { it.label.length > 12 }.forEach { out += "$at: player label too long '${it.label}'" }
    }
}
