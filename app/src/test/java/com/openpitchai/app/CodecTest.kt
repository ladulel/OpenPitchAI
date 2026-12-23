package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class CodecTest {

    /** Gradle runs unit tests with the module dir (app/) as working dir; the schema lives one level up. */
    private fun exampleFiles(): List<File> {
        val dir = listOf(File("../schema/examples"), File("schema/examples")).firstOrNull { it.isDirectory }
            ?: fail("schema/examples not found from ${File(".").absolutePath}").let { error("unreachable") }
        return dir.listFiles { f -> f.name.endsWith(".openpitchai") }!!.sortedBy { it.name }
    }

    @Test
    fun examplesExist() {
        assertTrue("expected at least the two shipped examples", exampleFiles().size >= 2)
    }

    @Test
    fun everyExampleDecodesReEncodesAndDecodesToTheSameModel() {
        for (f in exampleFiles()) {
            val first = Codec.decode(f.readText())
            val second = Codec.decode(Codec.encode(first))
            assertEquals("round trip changed ${f.name}", first, second)
            val third = Codec.decode(Codec.encode(second, prettyPrint = true))
            assertEquals("pretty round trip changed ${f.name}", first, third)
            assertEquals(emptyList<String>(), Codec.validate(first))
        }
    }

    @Test
    fun exampleContentIsReadFaithfully() {
        val ladder = exampleFiles().first { it.name.startsWith("passing-ladder") }.let { Codec.decodeExercise(it.readText()) }
        assertEquals(PitchPreset.BLANK_GRASS, ladder.graphic.pitch)
        assertEquals(6, ladder.graphic.players.size)
        assertEquals(10, ladder.graphic.equipment.size)
        assertEquals("p2", ladder.graphic.equipment.first { it.id == "b1" }.attachedToPlayerId)
        assertEquals(IntensityLoad.LOW_TECHNICAL, ladder.intensityLoad)
        assertEquals(3, ladder.graphic.lines.mapNotNull { it.sequenceNumber }.size)
        assertTrue(ladder.graphic.zones.all { it.isLocked })

        val session = exampleFiles().first { it.name.startsWith("session-with") }.let { Codec.decodeSession(it.readText()) }
        val full = session.exercises[1].graphic
        assertEquals(9.09f, full.unitsPerYard, 0.0001f)
        assertEquals(false, full.isHorizontalPitch)
        assertEquals(Team.GOALKEEPER, full.players.first { it.id == "gk" }.team)
        assertEquals(450f, full.lines.first().controlX!!, 0.0001f)
    }

    @Test
    fun headerAndRequiredFieldsAreAlwaysWritten() {
        val json = Codec.encode(Session(exercises = emptyList()))
        assertTrue(json.contains("\"app\":\"OpenPitchAI\""))
        assertTrue(json.contains("\"schemaVersion\":1"))
        assertTrue(json.contains("\"kind\":\"session\""))
        assertTrue("required exercises array must be present even when empty", json.contains("\"exercises\":[]"))
        val ex = Codec.encode(Exercise(graphic = Graphic(pitch = PitchPreset.BLANK_GRASS)))
        assertTrue(ex.contains("\"graphic\""))
        assertTrue(ex.contains("\"pitch\":\"BLANK_GRASS\""))
    }

    @Test
    fun defaultsAndNullsAreOmitted() {
        val json = Codec.encode(Exercise(id = "e1", graphic = Graphic(pitch = PitchPreset.HALF_PITCH, isHorizontalPitch = true, players = listOf(
            Player(id = "p1", x = 1f, y = 2f, team = Team.HOME, label = "1")
        ))))
        assertFalse(json.contains("facingAngle"))
        assertFalse(json.contains("scale"))
        assertFalse(json.contains("null"))
        assertFalse(json.contains("unitsPerYard"))
    }

    @Test
    fun unknownFieldsAreRejected() {
        val bad = """{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","exercise":{"id":"a","graphic":{"pitch":"HALF_PITCH",
            "players":[{"id":"p","x":1,"y":2,"team":"HOME","label":"1","nickname":"Zed"}]}}}"""
        try {
            Codec.decode(bad)
            fail("unknown field must be rejected")
        } catch (e: CodecException) {
            assertTrue(e.message!!.contains("nickname"))
        }
        try {
            Codec.decode("""{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","extra":1,"exercise":{"id":"a","graphic":{"pitch":"BLANK_GRASS"}}}""")
            fail("unknown top-level field must be rejected")
        } catch (_: CodecException) { }
    }

    @Test
    fun wrongHeaderOrMissingPayloadIsRejected() {
        fun rejects(text: String) = try { Codec.decode(text); fail("should reject: $text") } catch (_: CodecException) { }
        rejects("""{"app":"SomethingElse","schemaVersion":1,"kind":"pack","pack":{"name":"x","exercises":[]}}""")
        rejects("""{"app":"OpenPitchAI","schemaVersion":2,"kind":"pack","pack":{"name":"x","exercises":[]}}""")
        rejects("""{"app":"OpenPitchAI","schemaVersion":1,"kind":"session"}""")
        rejects("""{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","exercise":{"id":"a"}}""")   // graphic is required
        rejects("""{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","exercise":{"id":"a","graphic":{"pitch":"NOT_A_PITCH"}}}""")
        rejects("not json at all")
    }

    @Test
    fun packRoundTrips() {
        val pack = Pack(name = "Club drills", author = "me", license = "CC-BY-4.0", exercises = listOf(Exercise(id = "x1", graphic = Graphic(pitch = PitchPreset.BLANK_GRASS))))
        assertEquals(OpenPitchFile.of(pack), Codec.decode(Codec.encode(pack)))
    }

    @Test
    fun sanitizeClampsCoordinatesAndRanges() {
        val dirty = Exercise(
            id = "e", durationMinutes = 9999, sets = 0,
            graphic = Graphic(
                pitch = PitchPreset.BLANK_GRASS, unitsPerYard = 500f,
                players = listOf(Player(id = "p", x = -50f, y = 1500f, team = Team.HOME, label = "1", facingAngle = 720f, scale = 9f)),
                equipment = listOf(Equipment(id = "c", type = EquipmentType.CONE, x = 1000.5f, y = Float.NaN, rotation = -999f, scale = 0f)),
                lines = listOf(Line(id = "l", style = LineStyle.SOLID_PASS, startX = -1f, startY = 2000f, endX = 3f, endY = 4f, controlX = 5000f, controlY = -5f, strokeWidth = 99f, sequenceNumber = 500)),
                zones = listOf(Zone(id = "z", x = -3f, y = 1200f, width = 0f, height = 5000f, alpha = 7f)),
                labels = listOf(Label(id = "t", x = 2000f, y = -1f, text = "hi", rotation = 1000f))
            )
        )
        val g = Codec.sanitize(dirty).graphic
        val p = g.players.single()
        assertEquals(0f, p.x, 0f); assertEquals(1000f, p.y, 0f)
        assertEquals(360f, p.facingAngle!!, 0f); assertEquals(3f, p.scale, 0f)
        val c = g.equipment.single()
        assertEquals(1000f, c.x, 0f); assertEquals(500f, c.y, 0f)     // NaN falls back to the centre
        assertEquals(-360f, c.rotation, 0f); assertEquals(0.3f, c.scale, 0f)
        val l = g.lines.single()
        assertEquals(0f, l.startX, 0f); assertEquals(1000f, l.startY, 0f)
        assertEquals(1000f, l.controlX!!, 0f); assertEquals(0f, l.controlY!!, 0f)
        assertEquals(20f, l.strokeWidth, 0f); assertEquals(99, l.sequenceNumber)
        val z = g.zones.single()
        assertEquals(0f, z.x, 0f); assertEquals(1000f, z.y, 0f)
        assertEquals(1f, z.width, 0f); assertEquals(1000f, z.height, 0f); assertEquals(1f, z.alpha, 0f)
        val t = g.labels.single()
        assertEquals(1000f, t.x, 0f); assertEquals(0f, t.y, 0f); assertEquals(360f, t.rotation, 0f)
        assertEquals(100f, g.unitsPerYard, 0f)
        assertEquals(300, Codec.sanitize(dirty).durationMinutes)
        assertEquals(1, Codec.sanitize(dirty).sets)
    }

    @Test
    fun sanitizedAiOutputPassesValidation() {
        val raw = """{"actionType":"EXERCISE","message":"ok","exercise":{"id":"ai1","graphic":{"pitch":"HALF_PITCH","bogusKey":1,
            "players":[{"id":"p1","x":-20,"y":1300,"team":"HOME","label":"9"}]}}}"""
        val reply = Codec.decodeAgentReply("Here you go:\n```json\n$raw\n```")
        assertNotNull(reply)
        val player = reply!!.exercise!!.graphic.players.single()
        assertEquals(0f, player.x, 0f); assertEquals(1000f, player.y, 0f)
        assertEquals(emptyList<String>(), Codec.validate(OpenPitchFile.of(reply.exercise!!)))
        assertEquals(null, Codec.decodeAgentReply("no json here"))
    }

    @Test
    fun validateFlagsBrokenReferencesAndColours() {
        val ex = Exercise(
            id = "e", graphic = Graphic(
                pitch = PitchPreset.BLANK_GRASS,
                players = listOf(Player(id = "dup", x = 1f, y = 1f, team = Team.HOME, label = "1")),
                equipment = listOf(
                    Equipment(id = "dup", type = EquipmentType.BALL, x = 1f, y = 1f, attachedToPlayerId = "ghost"),
                    Equipment(id = "c", type = EquipmentType.CONE, x = 1f, y = 1f, colorHex = "orange")
                )
            )
        )
        val problems = Codec.validate(OpenPitchFile.of(ex))
        assertTrue(problems.any { it.contains("duplicate") })
        assertTrue(problems.any { it.contains("ghost") })
        assertTrue(problems.any { it.contains("orange") })
    }

    @Test
    fun orientationIsAlwaysWrittenEvenWhenDefault() {
        for (h in listOf(true, false)) {
            val json = Codec.encode(Exercise(id = "e1", graphic = Graphic(pitch = PitchPreset.HALF_PITCH, isHorizontalPitch = h)))
            assertTrue("isHorizontalPitch=$h missing from $json", json.contains("\"isHorizontalPitch\":$h"))
            assertEquals(h, Codec.decodeExercise(json).graphic.isHorizontalPitch)
        }
    }

    @Test
    fun fileWithoutOrientationStillReadsAsHorizontal() {
        val json = Codec.encode(Exercise(id = "e1", graphic = Graphic(pitch = PitchPreset.HALF_PITCH)))
            .replace(",\"isHorizontalPitch\":true", "").replace("\"isHorizontalPitch\":true,", "")
        assertFalse(json.contains("isHorizontalPitch"))
        assertTrue(Codec.decodeExercise(json).graphic.isHorizontalPitch)
    }

    @Test
    fun shotLineRoundTripsAndMatchesTheSchemaEnum() {
        val shot = Line(id = "l1", style = LineStyle.SHOT, startX = 400f, startY = 300f, endX = 500f, endY = 40f,
            controlX = 470f, controlY = 160f, sequenceNumber = 3, strokeWidth = DesignTokens.Lines.defaultStroke(LineStyle.SHOT))
        val ex = Exercise(id = "e1", graphic = Graphic(pitch = PitchPreset.HALF_PITCH, lines = listOf(shot)))
        val json = Codec.encode(ex)
        assertTrue(json.contains("\"style\":\"SHOT\""))
        assertEquals(ex, Codec.decodeExercise(json))
        assertEquals(emptyList<String>(), Codec.validate(Codec.decode(json)))
        val schema = listOf(File("../schema/openpitchai.schema.json"), File("schema/openpitchai.schema.json")).first { it.isFile }.readText()
        val enum = Regex("\"style\":\\s*\\{\\s*\"enum\":\\s*\\[([^\\]]*)\\]").find(schema)!!.groupValues[1]
        assertEquals(LineStyle.entries.map { "\"${it.name}\"" }.toSet(), enum.split(",").map { it.trim() }.toSet())
    }

    /** Sync fields (docs/SYNC_PROTOCOL.md 7.1): optional, omitted when null, decoded strictly, validated. */
    @Test
    fun syncFieldsRoundTripAndAreOmittedWhenNull() {
        val plain = Exercise(id = "ex1", title = "Rondo", graphic = Graphic.blank())
        val plainJson = Codec.encode(plain)
        assertTrue(plainJson, !plainJson.contains("updatedAt") && !plainJson.contains("authorId"))

        // The exact item from docs/sync-test-vectors.json decodes with ignoreUnknownKeys = false.
        val web = """{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","exercise":{"id":"ex1","title":"Rondo","updatedAt":"2026-12-16T10:00:00.000Z","authorId":"EBESExQVFhcYGRobHB0eHw","graphic":{"pitch":"BLANK_GRASS","isHorizontalPitch":true}}}"""
        val ex = Codec.decodeExercise(web)
        assertEquals("2026-12-16T10:00:00.000Z", ex.updatedAt)
        assertEquals("EBESExQVFhcYGRobHB0eHw", ex.authorId)
        assertEquals(ex, Codec.decodeExercise(Codec.encode(ex)))
        assertEquals(emptyList<String>(), Codec.validate(OpenPitchFile.of(ex)))

        val session = Session(id = "s1", exercises = listOf(ex), updatedAt = "2026-12-16T10:00:00.000Z", authorId = "abc")
        val back = Codec.decodeSession(Codec.encode(session))
        assertEquals(session, back)
        val stripped = back.stripSync()
        assertEquals(null, stripped.updatedAt); assertEquals(null, stripped.authorId)
        assertEquals(null, stripped.exercises.single().updatedAt); assertEquals(null, stripped.exercises.single().authorId)
        assertTrue(!Codec.encode(stripped).contains("updatedAt"))

        val bad = ex.copy(updatedAt = "16/12/2026", authorId = "")
        assertEquals(2, Codec.validate(OpenPitchFile.of(bad)).size)
    }
}
