package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** One-tap Tidy and the headcount re-balancer. Blank grass: 1 yd = 25 units, pitch spans 0..1000. */
class LayoutTidierTest {
    private val yd = 25f
    private fun blank() = Graphic.blank(PitchPreset.BLANK_GRASS, horizontal = false)
    private fun cone(x: Float, y: Float) = Equipment(type = EquipmentType.CONE, x = x, y = y)
    private fun player(team: Team, x: Float, y: Float, label: String = "1", unit: String? = null) =
        Player(x = x, y = y, team = team, label = label, linkedUnitId = unit)

    @Test
    fun crookedConeGridBecomesSquare() {
        // A 15 x 15 yd box drawn by hand: every corner up to a yard out.
        val g = blank().copy(equipment = listOf(cone(312f, 318f), cone(690f, 305f), cone(680f, 694f), cone(320f, 682f)))
        val r = LayoutTidier.tidy(g)
        val c = r.graphic.equipment
        assertEquals(2, c.map { it.x }.distinct().size)
        assertEquals(2, c.map { it.y }.distinct().size)
        assertEquals(4, r.conesAligned)
        assertTrue(r.summary().contains("4 cones"))
    }

    @Test
    fun unevenConeRowIsEvenedButClearlyIntentionalGapsAreNot() {
        val row = blank().copy(equipment = listOf(0f, 9f, 21f, 30f).map { cone(125f + it * yd, 500f) })
        val xs = LayoutTidier.tidy(row).graphic.equipment.map { (it.x - 125f) / yd }
        assertEquals(listOf(0f, 10f, 20f, 30f), xs.map { Math.round(it * 100) / 100f })
        // 2 yd then 20 yd: a gate and a long gap on purpose; left alone.
        val gate = blank().copy(equipment = listOf(0f, 2f, 22f).map { cone(200f + it * yd, 500f) })
        assertEquals(gate.equipment.map { it.x }, LayoutTidier.tidy(gate).graphic.equipment.map { it.x })
    }

    @Test
    fun crookedBackLineIsStraightenedAndScatteredPlayersAreLeftAlone() {
        val back = listOf(200f, 400f, 600f, 800f).mapIndexed { i, x -> player(Team.HOME, x, 700f + listOf(0f, 20f, -15f, 25f)[i], "${i + 2}") }
        val far = player(Team.HOME, 500f, 300f, "9")
        val r = LayoutTidier.tidy(blank().copy(players = back + far))
        val ys = r.graphic.players.filter { it.label != "9" }.map { it.y }.distinct()
        assertEquals(1, ys.size)
        assertEquals(300f, r.graphic.players.single { it.label == "9" }.y, 0f)
        assertTrue(r.playersAligned >= 3)
    }

    @Test
    fun disconnectedPassArrowsAreReconnectedToPlayers() {
        val a = player(Team.HOME, 300f, 700f, "1"); val b = player(Team.HOME, 700f, 400f, "2")
        // Start 2 yd off player 1, end 2.5 yd off player 2.
        val pass = Line(style = LineStyle.SOLID_PASS, startX = 300f + 2 * yd, startY = 700f, endX = 700f, endY = 400f + 2.5f * yd)
        val r = LayoutTidier.tidy(blank().copy(players = listOf(a, b), lines = listOf(pass)))
        val l = r.graphic.lines.single()
        assertEquals(300f, l.startX, 0.01f); assertEquals(700f, l.startY, 0.01f)
        assertEquals(700f, l.endX, 0.01f); assertEquals(400f, l.endY, 0.01f)
        assertEquals(2, r.arrowsSnapped)
    }

    @Test
    fun arrowsFollowPlayersThatTidyMoves() {
        val a = player(Team.HOME, 200f, 700f, "2"); val b = player(Team.HOME, 400f, 720f, "3")
        val pass = Line(style = LineStyle.SOLID_PASS, startX = 200f, startY = 700f, endX = 400f, endY = 720f)
        val r = LayoutTidier.tidy(blank().copy(players = listOf(a, b), lines = listOf(pass)))
        val p = r.graphic.players; val l = r.graphic.lines.single()
        assertEquals(p[0].y, p[1].y, 0.001f)
        assertEquals(p[0].x, l.startX, 0.01f); assertEquals(p[0].y, l.startY, 0.01f)
        assertEquals(p[1].x, l.endX, 0.01f); assertEquals(p[1].y, l.endY, 0.01f)
        assertEquals(0, r.arrowsSnapped)            // it followed; it was never disconnected
    }

    @Test
    fun nearlySquareFreeLinesAreSquaredAndSlightBendsRemoved() {
        val run = Line(style = LineStyle.DASHED_RUN, startX = 200f, startY = 500f, endX = 600f, endY = 520f)   // ~2.9 degrees
        val bent = Line(style = LineStyle.SNAKED_DRIBBLE, startX = 200f, startY = 800f, endX = 800f, endY = 600f, controlX = 502f, controlY = 698f)
        val r = LayoutTidier.tidy(blank().copy(lines = listOf(run, bent)))
        assertEquals(500f, r.graphic.lines[0].endY, 0.01f)
        assertNull(r.graphic.lines[1].controlX)
        assertEquals(2, r.linesStraightened)
        // A clear diagonal stays a diagonal.
        val diag = Line(style = LineStyle.DASHED_RUN, startX = 200f, startY = 200f, endX = 500f, endY = 500f)
        assertEquals(diag, LayoutTidier.tidy(blank().copy(lines = listOf(diag))).graphic.lines.single())
    }

    @Test
    fun strayItemsComeBackOntoThePitch() {
        val half = Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false)
        val l = PitchLayout.of(half)
        val g = half.copy(equipment = listOf(cone(500f, l.top - 40f)), players = listOf(player(Team.HOME, 500f, l.bottom + 30f)))
        val r = LayoutTidier.tidy(g)
        assertTrue(r.graphic.equipment.single().y >= l.top)
        assertTrue(r.graphic.players.single().y <= l.bottom)
        assertEquals(2, r.pulledOnPitch)
    }

    @Test
    fun tidyIsIdempotentAndQuietWhenNothingIsWrong() {
        val once = LayoutTidier.tidy(DrillParser.respond("5v2 rondo in a 15x15 yard square").proposal!!.graphic).graphic
        val twice = LayoutTidier.tidy(once)
        assertFalse(twice.changed)
        assertEquals("Already tidy: nothing to change.", twice.summary())
    }

    // ---- re-balancer ----

    private fun eightAside(): Graphic {
        var g = DrillParser.respond("8v8 small-sided game with goalkeepers").proposal!!.graphic
        assertEquals(18, g.players.size)
        return g
    }

    private fun assertSpaced(g: Graphic) {
        val upy = PitchLayout.of(g).upy
        for (i in g.players.indices) for (j in i + 1 until g.players.size) {
            assertTrue(hypot(g.players[i].x - g.players[j].x, g.players[i].y - g.players[j].y) / upy >= 1.9f)
        }
    }

    @Test
    fun sixteenOutfieldToFourteenKeepsKeepersAndRatio() {
        val g = eightAside()
        val out = LayoutTidier.rebalanceHeadcount(g, 16)      // 2 keepers + 14 outfield
        assertEquals(16, out.players.size)
        assertEquals(2, out.players.count { it.team == Team.GOALKEEPER })
        assertEquals(7, out.players.count { it.team == Team.HOME })
        assertEquals(7, out.players.count { it.team == Team.AWAY })
        assertSpaced(out)
        // Lines that started at a removed player went with them.
        val upy = PitchLayout.of(out).upy
        out.lines.forEach { l -> assertTrue(out.players.any { hypot(it.x - l.startX, it.y - l.startY) < upy }) }
    }

    @Test
    fun growingAddsPlayersInOpenSpaceOnTheRightSide() {
        val rondo = DrillParser.respond("5v2 rondo in a 15x15 yard square").proposal!!.graphic
        val out = LayoutTidier.rebalanceHeadcount(rondo, 9)
        assertEquals(9, out.players.size)
        assertEquals(6, out.players.count { it.team == Team.HOME })
        assertEquals(3, out.players.count { it.team == Team.AWAY })
        assertSpaced(out)
        val z = rondo.zones.single()
        out.players.forEach { assertTrue(it.x in z.x..z.x + z.width && it.y in z.y..z.y + z.height) }
        assertEquals(rondo, LayoutTidier.rebalanceHeadcount(rondo, 7))
    }

    @Test
    fun newPlayersTakeTheirTeamsRole() {
        val rondo = DrillParser.respond("5v2 rondo in a 15x15 yard square").proposal!!.graphic
        val z = rondo.zones.single()
        fun edge(p: Player) = minOf(p.x - z.x, z.x + z.width - p.x, p.y - z.y, z.y + z.height - p.y) / yd
        val withDefenders = LayoutTidier.addPlayers(rondo, mapOf(Team.AWAY to 2))
        withDefenders.players.filter { it.team == Team.AWAY }.forEach { assertTrue("defenders inside, ${edge(it)} yd from the line", edge(it) >= 2.4f) }
        val withAttacker = LayoutTidier.addPlayers(rondo, mapOf(Team.HOME to 1))
        val added = withAttacker.players.last()
        assertEquals(Team.HOME, added.team)
        assertTrue("attackers on the line", edge(added) < 0.1f)
        assertSpaced(withAttacker)
    }

    @Test
    fun rebalanceFromEmptyAndDownToNothing() {
        val g = LayoutTidier.rebalanceHeadcount(blank(), 6)
        assertEquals(3, g.players.count { it.team == Team.HOME }); assertEquals(3, g.players.count { it.team == Team.AWAY })
        assertSpaced(g)
        assertEquals(0, LayoutTidier.rebalanceHeadcount(g, 0).players.size)
    }
}
