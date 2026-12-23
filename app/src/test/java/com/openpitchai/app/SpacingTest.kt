package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class SpacingTest {

    private fun grass() = Graphic.blank(PitchPreset.BLANK_GRASS)
    private fun upy(g: Graphic) = PitchLayout.of(g).upy

    @Test
    fun gapFollowsMarkerSizeAndStaysInRange() {
        for (p in PitchPreset.entries) {
            val r = Spacing.rules(Graphic.blank(p))
            println("spacing ${p.name}: players ${"%.1f".format(r.playerGapYd)} yd, cones ${"%.1f".format(r.coneGapYd)} yd")
            assertTrue(p.name, r.playerGapYd in Spacing.MIN_GAP_YD..Spacing.MAX_GAP_YD)
            assertTrue(p.name, r.coneGapYd <= r.playerGapYd)
        }
        // A bigger pitch shows markers bigger relative to the grass, so it needs more room between them.
        assertTrue(Spacing.rules(Graphic.blank(PitchPreset.HALF_PITCH)).playerGapYd > Spacing.rules(grass()).playerGapYd)
        // About 3 yd was the owner's starting point; a pawn on a 40 yd grid on a 360dp phone is ~3.6 yd wide.
        assertTrue(Spacing.rules(grass()).playerGapYd in 3f..4.5f)
    }

    @Test
    fun stackedPlayersSpreadAndStayInTheirArea() {
        val base = grass(); val u = upy(base)
        val zone = Zone(id = "z", x = 500f - 7.5f * u, y = 500f - 7.5f * u, width = 15f * u, height = 15f * u)
        val players = (0 until 6).map { Player(id = "p$it", x = 500f, y = 500f, team = if (it < 4) Team.HOME else Team.AWAY, label = "$it") }
        val (out, rep) = Spacing.enforce(base.copy(zones = listOf(zone), players = players))
        val gap = Spacing.rules(base).playerGapYd
        assertTrue("closest ${Spacing.closestPlayersYd(out)}", Spacing.closestPlayersYd(out)!! >= gap * 0.97f)
        assertEquals(6, rep.spread)
        assertNull(rep.note)
        out.players.forEach {
            assertTrue("inside the 15 x 15 (plus a yard)", it.x >= zone.x - u - 0.1f && it.x <= zone.x + zone.width + u + 0.1f && it.y >= zone.y - u - 0.1f && it.y <= zone.y + zone.height + u + 0.1f)
        }
    }

    @Test
    fun playersKeepClearOfCones() {
        val base = grass(); val u = upy(base)
        val cone = Equipment(id = "c", type = EquipmentType.CONE, x = 500f, y = 500f)
        val p = Player(id = "p", x = 500f + 0.5f * u, y = 500f, team = Team.HOME, label = "1")
        val (out, _) = Spacing.enforce(base.copy(equipment = listOf(cone), players = listOf(p)))
        val q = out.players.single()
        assertTrue(hypot(q.x - 500f, q.y - 500f) / u >= Spacing.rules(base).coneGapYd * 0.98f)
    }

    @Test
    fun ballAndArrowEndsFollowAMovedPlayer() {
        val base = grass(); val u = upy(base)
        val a = Player(id = "a", x = 500f, y = 500f, team = Team.HOME, label = "1")
        val b = Player(id = "b", x = 500f + 0.5f * u, y = 500f, team = Team.AWAY, label = "1")
        val ball = Equipment(id = "ball", type = EquipmentType.BALL, x = b.x + 10f, y = b.y + 10f, attachedToPlayerId = "b")
        val run = Line(id = "l", style = LineStyle.DASHED_RUN, startX = b.x, startY = b.y, endX = b.x + 10f * u, endY = b.y)
        val (out, _) = Spacing.enforce(base.copy(players = listOf(a, b), equipment = listOf(ball), lines = listOf(run)))
        val nb = out.players.first { it.id == "b" }
        val nBall = out.equipment.single()
        assertEquals(nb.x + 10f, nBall.x, 0.5f); assertEquals(nb.y + 10f, nBall.y, 0.5f)
        assertEquals(nb.x, out.lines.single().startX, 0.5f); assertEquals(nb.y, out.lines.single().startY, 0.5f)
    }

    @Test
    fun arrowsBendAroundAPlayerInTheWay() {
        val base = grass(); val u = upy(base)
        val a = Player(id = "a", x = 500f - 10f * u, y = 500f, team = Team.HOME, label = "1")
        val b = Player(id = "b", x = 500f + 10f * u, y = 500f, team = Team.HOME, label = "2")
        val c = Player(id = "c", x = 500f, y = 500f, team = Team.AWAY, label = "1")
        val pass = Line(id = "l", style = LineStyle.SOLID_PASS, startX = a.x, startY = a.y, endX = b.x, endY = b.y, sequenceNumber = 1)
        val g = base.copy(players = listOf(a, b, c), lines = listOf(pass))
        assertEquals(1, Spacing.linesThroughPlayers(g))
        val (out, rep) = Spacing.enforce(g)
        assertEquals(1, rep.rerouted)
        assertNotNull(out.lines.single().controlX)
        assertEquals(0, Spacing.linesThroughPlayers(out))
        // The pass still runs from passer to receiver.
        assertEquals(a.x, out.lines.single().startX, 0.5f); assertEquals(b.x, out.lines.single().endX, 0.5f)
    }

    @Test
    fun tooManyPlayersForTheSpaceIsSaidNotCrammed() {
        val base = grass(); val u = upy(base)
        val zone = Zone(id = "z", x = 500f - 4f * u, y = 500f - 4f * u, width = 8f * u, height = 8f * u)
        val players = (0 until 20).map { Player(id = "p$it", x = 500f + (it % 5) * 0.3f * u, y = 500f + (it / 5) * 0.3f * u, team = Team.HOME, label = "$it") }
        val (_, rep) = Spacing.enforce(base.copy(zones = listOf(zone), players = players))
        assertTrue(rep.crowded)
        assertTrue(rep.note!!, rep.note!!.startsWith("Tight for space: 20 players in 8 x 8 yd"))
    }

    @Test
    fun aPatchOnlyMovesWhatItAddedOrMoved() {
        val base = grass(); val u = upy(base)
        // The coach's own pair stands close on purpose (a 1v1); the patch adds a third player on top of them.
        val mine = listOf(Player(id = "a", x = 500f, y = 500f, team = Team.HOME, label = "1"), Player(id = "b", x = 500f + 1.5f * u, y = 500f, team = Team.AWAY, label = "1"))
        val before = base.copy(players = mine)
        val after = before.copy(players = mine + Player(id = "new", x = 500f + 0.7f * u, y = 500f, team = Team.NEUTRAL, label = "1"))
        val (out, _) = Spacing.settle(before, after)
        assertEquals(mine, out.players.filter { it.id != "new" })
        val n = out.players.first { it.id == "new" }
        val gap = Spacing.rules(base).playerGapYd * u
        mine.forEach { assertTrue(hypot(it.x - n.x, it.y - n.y) >= gap * 0.97f) }
    }

    @Test
    fun everyGeneratedDrillIsSpacedAndArrowsMissPlayers() {
        val prompts = listOf(
            "5v2 rondo in a 15x15 yard square",
            "10x30 passing ladder with cones every 10 yards",
            "8v6 half-pitch build-out with two mini-goals at midfield",
            "6v6 small-sided game on a 40x30 pitch with goals",
            "finishing drill with 4 attackers and 2 defenders",
            "crossing and finishing with 3 attackers",
            "4v4+2 possession in a 20x20 grid",
            "30x20 grid",
            "11v11 game",
            "9v9 game",
            "7v7 game",
            "11v11 build-out from the back"
        )
        for (prompt in prompts) for (horizontal in listOf(false, true)) {
            val out = DrillParser.respond(prompt, horizontal = horizontal)
            val g = out.proposal!!.graphic
            val gap = Spacing.rules(g).playerGapYd
            val closest = Spacing.closestPlayersYd(g) ?: Float.MAX_VALUE
            if (out.note == null) assertTrue("$prompt: closest players ${"%.1f".format(closest)} yd < $gap", closest >= gap * 0.85f)
            assertEquals("$prompt: arrows through players", 0, Spacing.linesThroughPlayers(g))
            val layout = PitchLayout.of(g)
            g.players.forEach { assertTrue("$prompt: on the pitch", it.x in layout.left..layout.right && it.y in layout.top..layout.bottom) }
        }
    }

    @Test
    fun generatedRondoStaysInItsSquare() {
        val g = DrillParser.respond("5v2 rondo in a 15x15 yard square").proposal!!.graphic
        val z = g.zones.single(); val u = upy(g)
        g.players.forEach { assertTrue(it.x >= z.x - u && it.x <= z.x + z.width + u && it.y >= z.y - u && it.y <= z.y + z.height + u) }
    }

    @Test
    fun crampedRequestGetsANoteInTheReply() {
        val out = DrillParser.respond("10v10 rondo in an 8x8 yard square")
        assertNotNull(out.note)
        assertTrue(out.note!!, out.note!!.contains("Tight for space"))
    }

    @Test
    fun tidyAppliesTheSameRules() {
        val base = grass(); val u = upy(base)
        val g = base.copy(players = listOf(
            Player(id = "a", x = 400f, y = 500f, team = Team.HOME, label = "1"),
            Player(id = "b", x = 400f + 0.4f * u, y = 500f + 0.3f * u, team = Team.AWAY, label = "1")
        ))
        val r = LayoutTidier.tidy(g)
        assertTrue(r.playersSpread >= 1)
        assertTrue(r.summary(), r.summary().contains("room"))
        assertTrue(Spacing.closestPlayersYd(r.graphic)!! >= Spacing.rules(base).playerGapYd * 0.97f)
    }

    @Test
    fun rebalancedPlayersAreSpaced() {
        val g = DrillParser.respond("8v8 small-sided game on a 40x30 pitch").proposal!!.graphic
        val out = LayoutTidier.rebalanceHeadcount(g, 20)
        assertEquals(20, out.players.size)
        assertTrue(Spacing.closestPlayersYd(out)!! >= Spacing.rules(out).playerGapYd * 0.85f)
    }
}
