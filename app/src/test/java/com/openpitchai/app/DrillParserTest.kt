package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** The offline engine's geometry: real sizes in yards (or metres), right head counts, nothing off the pitch, sensible spacing. */
class DrillParserTest {

    private fun build(prompt: String, horizontal: Boolean = false, current: Exercise? = null): Pair<AgentOutcome, Graphic> {
        val out = DrillParser.respond(prompt, current, horizontal = horizontal)
        assertTrue("'$prompt' should draw, got ${out.kind}: ${out.message}", out.kind == ReplyKind.EXERCISE || out.kind == ReplyKind.PATCH)
        val g = out.proposal!!.graphic
        assertSound(g, prompt)
        return out to g
    }

    /** Everything inside the pitch lines, players at least 2 yd apart, the file valid and round-trippable. */
    private fun assertSound(g: Graphic, what: String) {
        val l = PitchLayout.of(g)
        val eps = 0.01f
        fun on(x: Float, y: Float, item: String) =
            assertTrue("$what: $item at ($x, $y) is off the pitch ${l.left}..${l.right} x ${l.top}..${l.bottom}", x >= l.left - eps && x <= l.right + eps && y >= l.top - eps && y <= l.bottom + eps)
        g.players.forEach { on(it.x, it.y, "player ${it.team} ${it.label}") }
        g.equipment.forEach { on(it.x, it.y, "${it.type}") }
        g.lines.forEach { on(it.startX, it.startY, "line start"); on(it.endX, it.endY, "line end") }
        g.zones.forEach { on(it.x, it.y, "zone"); on(it.x + it.width, it.y + it.height, "zone corner") }
        g.labels.forEach { on(it.x, it.y, "label '${it.text}'") }
        for (i in g.players.indices) for (j in i + 1 until g.players.size) {
            val a = g.players[i]; val b = g.players[j]
            val yd = hypot(a.x - b.x, a.y - b.y) / l.upy
            assertTrue("$what: players ${a.team}${a.label} and ${b.team}${b.label} only ${"%.2f".format(yd)} yd apart", yd >= 1.9f)
        }
        assertEquals("$what validates", emptyList<String>(), Codec.validate(OpenPitchFile.of(Exercise(graphic = g))))
        val ex = Exercise(id = "t", graphic = g)
        assertEquals(ex, Codec.decodeExercise(Codec.encode(ex)))
    }

    private fun yd(g: Graphic, world: Float) = world / PitchLayout.of(g).upy
    private fun count(g: Graphic, t: Team) = g.players.count { it.team == t }
    private fun cones(g: Graphic) = g.equipment.filter { it.type == EquipmentType.CONE }

    @Test
    fun rondo5v2InA15YardSquare() {
        val (out, g) = build("5v2 rondo in a 15x15 yard square")
        assertEquals(PitchPreset.BLANK_GRASS, g.pitch)
        assertEquals(25f, PitchLayout.of(g).upy, 0.001f)
        assertEquals(5, count(g, Team.HOME)); assertEquals(2, count(g, Team.AWAY))
        val c = cones(g)
        assertEquals(4, c.size)
        assertEquals(15f, yd(g, c.maxOf { it.x } - c.minOf { it.x }), 0.01f)
        assertEquals(15f, yd(g, c.maxOf { it.y } - c.minOf { it.y }), 0.01f)
        assertEquals(375f, g.zones.single().width, 0.01f)      // 15 yd * 25 units
        // Attackers stand on the box lines, defenders inside it.
        val minX = c.minOf { it.x }; val maxX = c.maxOf { it.x }; val minY = c.minOf { it.y }; val maxY = c.maxOf { it.y }
        g.players.filter { it.team == Team.HOME }.forEach { p ->
            val edge = listOf(abs(p.x - minX), abs(p.x - maxX), abs(p.y - minY), abs(p.y - maxY)).min()
            assertTrue("attacker on the line", edge < 0.5f)
        }
        g.players.filter { it.team == Team.AWAY }.forEach { assertTrue(it.x in minX..maxX && it.y in minY..maxY) }
        val ball = g.equipment.single { it.type == EquipmentType.BALL }
        assertNotNull(ball.attachedToPlayerId)
        assertTrue(out.proposal!!.title!!.startsWith("5v2 Rondo"))
        assertEquals("15 x 15 yd", out.proposal!!.fieldDimensions)
    }

    @Test
    fun passingLadder10x30WithConesEvery10Yards() {
        val (out, g) = build("10x30 passing ladder with cones every 10 yards")
        val c = cones(g)
        assertEquals(8, c.size)                                    // 4 gates, a cone each side
        val xs = c.map { it.x }.distinct().sorted()
        assertEquals(2, xs.size)
        assertEquals(10f, yd(g, xs[1] - xs[0]), 0.01f)
        val ys = c.map { it.y }.distinct().sorted()
        assertEquals(4, ys.size)
        ys.zipWithNext { a, b -> assertEquals(10f, yd(g, b - a), 0.01f) }
        assertEquals(30f, yd(g, ys.last() - ys.first()), 0.01f)
        val passes = g.lines.filter { it.style == LineStyle.SOLID_PASS }
        assertEquals(listOf(1, 2, 3), passes.mapNotNull { it.sequenceNumber })
        assertEquals(6, g.players.size)                          // a player per gate + two queuing
        assertTrue(out.proposal!!.fieldDimensions!!.contains("10 x 30 yd"))
    }

    @Test
    fun buildOut8v6WithTwoMiniGoalsAtMidfield() {
        val (out, g) = build("8v6 half-pitch build-out with two mini-goals at midfield")
        assertEquals(PitchPreset.HALF_PITCH, g.pitch)
        assertEquals(8, count(g, Team.HOME) + count(g, Team.GOALKEEPER))
        assertEquals(1, count(g, Team.GOALKEEPER))
        assertEquals(6, count(g, Team.AWAY))
        val l = PitchLayout.of(g)
        val minis = g.equipment.filter { it.type == EquipmentType.GOAL_MINI }
        assertEquals(2, minis.size)
        // On the halfway line (the far end of a vertical half pitch), facing back towards the big goal.
        minis.forEach { assertEquals(55f, yd(g, it.y - l.top), 1f); assertEquals(180f, it.rotation, 0.01f) }
        val gk = g.players.single { it.team == Team.GOALKEEPER }
        assertTrue("keeper near his goal line", yd(g, gk.y - l.top) < 4f)
        assertEquals(gk.id, g.equipment.single { it.type == EquipmentType.BALL }.attachedToPlayerId)
        assertTrue(out.message.contains("8v6"))
    }

    @Test
    fun metresAreConvertedAndShownInMetres() {
        val (out, g) = build("4v4 small-sided game on a 20x30 metre pitch")
        val c = cones(g)
        assertEquals(20f / 0.9144f, yd(g, c.maxOf { it.x } - c.minOf { it.x }), 0.05f)
        assertEquals(30f / 0.9144f, yd(g, c.maxOf { it.y } - c.minOf { it.y }), 0.05f)
        assertEquals(MeasurementUnit.METERS, g.displayUnit)
        assertEquals("20 x 30 m", out.proposal!!.fieldDimensions)
        assertEquals(4, count(g, Team.HOME)); assertEquals(4, count(g, Team.AWAY))
        assertEquals(2, g.equipment.count { it.type == EquipmentType.GOAL_MINI })
    }

    @Test
    fun smallSidedGameIsSizedByDensityWhenNoSizeIsGiven() {
        val (_, g) = build("6v6 with goalkeepers")
        assertEquals(2, count(g, Team.GOALKEEPER))
        assertEquals(2, g.equipment.count { it.type == EquipmentType.GOAL_FULL })
        val c = cones(g)
        val area = yd(g, c.maxOf { it.x } - c.minOf { it.x }) * yd(g, c.maxOf { it.y } - c.minOf { it.y })
        assertTrue("about 100 sq yd per outfield player, got ${area / 12}", area / 12 in 70f..140f)
    }

    @Test
    fun possessionWithNeutrals() {
        val (_, g) = build("4v4+3 possession in a 30x25 yard grid")
        assertEquals(3, count(g, Team.NEUTRAL))
        assertEquals(4, count(g, Team.HOME)); assertEquals(4, count(g, Team.AWAY))
    }

    @Test
    fun finishingAndCrossingDrillsUseTheBoxAndShotLines() {
        val (_, f) = build("finishing drill with 5 attackers")
        assertEquals(PitchPreset.PENALTY_BOX, f.pitch)
        assertEquals(5, count(f, Team.HOME))
        assertEquals(1, f.lines.count { it.style == LineStyle.SHOT })
        assertEquals(1, count(f, Team.GOALKEEPER))
        val (_, x) = build("crossing and finishing with 2 defenders")
        assertEquals(2, count(x, Team.AWAY))
        assertTrue(x.lines.any { it.style == LineStyle.SHOT })
    }

    @Test
    fun everyDrillFitsInBothOrientations() {
        val prompts = listOf(
            "5v2 rondo in a 15x15 yard square", "10x30 passing ladder with cones every 10 yards",
            "8v6 half-pitch build-out with two mini-goals at midfield", "3v1 rondo", "6v3 rondo",
            "7v7 game with end zones", "11v11 scrimmage", "20x20 grid with 8 players dribbling", "u8 4v4",
            "passing ladder 12x36 with gates every 6 yards and 10 players", "2v2 in a 40x60 metre area"
        )
        for (p in prompts) for (h in listOf(false, true)) {
            val (_, g) = build(p, horizontal = h)
            assertEquals(h, g.isHorizontalPitch)
        }
    }

    @Test
    fun editsOfTheDrillOnThePitchArePatches() {
        val rondo = Exercise(id = "keep-me", title = "Mine", graphic = build("5v2 rondo in a 15x15 yard square").second)
        val (out, g) = build("add 2 defenders and narrow the grid by 5 yards", current = rondo)
        assertEquals(ReplyKind.PATCH, out.kind)
        assertEquals("keep-me", out.proposal!!.id)
        assertEquals("Mine", out.proposal!!.title)
        assertEquals(4, count(g, Team.AWAY))
        assertEquals(10f, yd(g, g.zones.single().width), 0.01f)
        assertEquals(15f, yd(g, g.zones.single().height), 0.01f)
        // Kept players keep their ids, so the Ghost Diff shows them as moved, not replaced.
        assertTrue(rondo.graphic.players.all { p -> g.players.any { it.id == p.id } })

        val eightAside = Exercise(graphic = build("8v8 small-sided game").second)
        val (r, g2) = build("rebalance for 14 players", current = eightAside)
        assertEquals(ReplyKind.PATCH, r.kind)
        assertEquals(7, count(g2, Team.HOME)); assertEquals(7, count(g2, Team.AWAY))

        val (t, _) = build("tidy", current = rondo)
        assertEquals(ReplyKind.PATCH, t.kind)
    }

    @Test
    fun questionsGetAnswersAndNonsenseGetsHelp() {
        val q = DrillParser.respond("What is Salida Lavolpiana?")
        assertEquals(ReplyKind.CHAT_ONLY, q.kind)
        assertTrue(q.message.contains("defensive midfielder"))
        val sizes = DrillParser.respond("How big should a U10 pitch be?")
        assertTrue(sizes.message.contains("U9-U10"))
        val club = DrillParser.respond("How do we press?", clubNotes = "We press high when the keeper plays short.\nWe defend in a 4-4-2.")
        assertTrue(club.message.contains("press high"))
        val help = DrillParser.respond("bananas")
        assertEquals(ReplyKind.CHAT_ONLY, help.kind)
        assertTrue(help.message.contains("5v2 rondo"))
    }

    /** The owner's own prompts that the engine misread (Dec 2026). */
    @Test
    fun ownersPromptsAreReadTheWayACoachMeansThem() {
        // A bare "build" is not a build-out.
        val (o1, g1) = build("Build a 1v1 drill centrally")
        assertTrue(o1.message, !o1.message.contains("build-out"))
        assertEquals(1, count(g1, Team.HOME)); assertEquals(1, count(g1, Team.AWAY))

        // Attacker against a centre-back with a keeper: the penalty box, a big goal, one of each.
        for (p in listOf("Attacker 1v1 going against a center back with a goal keeper",
                         "Tactical 1v1 with an attacker attacking the 18 and a center back who has a goalkeeper")) {
            val (o, g) = build(p)
            assertEquals(p, PitchPreset.PENALTY_BOX, g.pitch)
            assertEquals(p, 1, count(g, Team.HOME)); assertEquals(p, 1, count(g, Team.AWAY)); assertEquals(p, 1, count(g, Team.GOALKEEPER))
            assertTrue(p, g.lines.any { it.style == LineStyle.SHOT })
            assertTrue(p, o.message.startsWith("1v1"))
            val l = PitchLayout.of(g)
            val att = g.players.single { it.team == Team.HOME }; val cb = g.players.single { it.team == Team.AWAY }
            assertTrue("$p: the centre-back stands between the attacker and the goal", cb.y - l.top < att.y - l.top)
        }

        // A typo'd "goalkepers" still means goals with keepers.
        val (o4, g4) = build("4v4 ssg with goalkepers")
        assertEquals(2, count(g4, Team.GOALKEEPER)); assertTrue(o4.message, o4.message.contains("keepers"))

        // 10 attack the big goal; 8 defend with a keeper and counter into mini-goals on the halfway line.
        val (o5, g5) = build("10v8 attacking the goal with mini goals on the half line")
        assertEquals(PitchPreset.HALF_PITCH, g5.pitch)
        assertEquals(10, count(g5, Team.HOME)); assertEquals(8, count(g5, Team.AWAY)); assertEquals(1, count(g5, Team.GOALKEEPER))
        val l5 = PitchLayout.of(g5)
        val minis = g5.equipment.filter { it.type == EquipmentType.GOAL_MINI }
        assertEquals(2, minis.size)
        minis.forEach { assertEquals(55f, yd(g5, it.y - l5.top), 1f) }
        assertTrue(o5.message, o5.message.contains("halfway"))

        // Still a build-out when the coach says so.
        assertTrue(build("8v6 building out from the back").first.message.contains("build-out"))
    }
}
