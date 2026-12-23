package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicOpsTest {
    private val blank = Graphic(pitch = PitchPreset.BLANK_GRASS)

    @Test
    fun playersAreNumberedPerTeamAndGapsAreRefilled() {
        var g = blank
        repeat(3) { g = GraphicOps.addPlayer(g, Team.HOME, 100f, 100f + it).first }
        repeat(2) { g = GraphicOps.addPlayer(g, Team.AWAY, 900f, 100f + it).first }
        g = GraphicOps.addPlayer(g, Team.GOALKEEPER, 500f, 950f).first
        assertEquals(listOf("1", "2", "3"), g.players.filter { it.team == Team.HOME }.map { it.label })
        assertEquals(listOf("1", "2"), g.players.filter { it.team == Team.AWAY }.map { it.label })
        assertEquals("1", g.players.first { it.team == Team.GOALKEEPER }.label)
        val two = g.players.first { it.team == Team.HOME && it.label == "2" }
        g = GraphicOps.delete(g, setOf(two.id))
        g = GraphicOps.addPlayer(g, Team.HOME, 300f, 300f).first
        assertEquals("2", g.players.last().label)
    }

    @Test
    fun moveIsClampedToTheWorldAndKeepsGroupShape() {
        var g = GraphicOps.addPlayer(blank, Team.HOME, 100f, 100f).first
        g = GraphicOps.addPlayer(g, Team.HOME, 200f, 100f).first
        val ids = g.players.map { it.id }.toSet()
        val moved = GraphicOps.move(g, ids, -500f, 0f)
        assertEquals(0f, moved.players[0].x, 0.001f)
        assertEquals(100f, moved.players[1].x, 0.001f)
    }

    @Test
    fun ballAttachedToAPlayerFollowsIt_andDeletingThePlayerDetaches() {
        var (g, pid) = GraphicOps.addPlayer(blank, Team.HOME, 400f, 400f)
        val (g2, bid) = GraphicOps.addEquipment(g, EquipmentType.BALL, 420f, 410f)
        g = GraphicOps.settleBall(g2, bid, radius = 60f, feetDx = 10f, feetDy = 8f)
        val ball = g.equipment.single()
        assertEquals(pid, ball.attachedToPlayerId)
        assertEquals(410f, ball.x, 0.001f); assertEquals(408f, ball.y, 0.001f)

        val moved = GraphicOps.move(g, setOf(pid), 100f, -50f)
        assertEquals(510f, moved.equipment.single().x, 0.001f)
        assertEquals(358f, moved.equipment.single().y, 0.001f)
        assertEquals(pid, moved.equipment.single().attachedToPlayerId)

        val away = GraphicOps.move(g, setOf(bid), 200f, 0f)               // dragging the ball itself detaches it
        assertNull(away.equipment.single().attachedToPlayerId)
        assertNull(GraphicOps.settleBall(away, bid, 60f, 10f, 8f).equipment.single().attachedToPlayerId)

        val deleted = GraphicOps.delete(g, setOf(pid))
        assertNull(deleted.equipment.single().attachedToPlayerId)
    }

    @Test
    fun duplicateRemapsBallAttachmentAndNumbersNewPlayers() {
        var (g, pid) = GraphicOps.addPlayer(blank, Team.HOME, 400f, 400f)
        val (g2, bid) = GraphicOps.addEquipment(g, EquipmentType.BALL, 410f, 405f)
        g = GraphicOps.settleBall(g2, bid, 60f, 10f, 8f)
        val (cloned, newIds) = GraphicOps.duplicate(g, setOf(pid, bid))
        assertEquals(2, newIds.size)
        val newPlayer = cloned.players.first { it.id in newIds }
        val newBall = cloned.equipment.first { it.id in newIds }
        assertEquals("2", newPlayer.label)
        assertEquals(newPlayer.id, newBall.attachedToPlayerId)
        assertEquals(2, cloned.players.size)
    }

    @Test
    fun mirrorTwiceIsIdentity() {
        var g = GraphicOps.addPlayer(blank, Team.HOME, 120f, 300f).first
        g = g.copy(players = g.players.map { it.copy(facingAngle = 30f) })
        g = GraphicOps.addLine(g, LineStyle.SOLID_PASS, 100f, 100f, 400f, 250f).first
        g = GraphicOps.addZone(g, ZoneShape.RECTANGLE, 50f, 60f, 250f, 160f).first
        assertEquals(g, GraphicOps.mirrorX(GraphicOps.mirrorX(g)))
        assertEquals(g, GraphicOps.mirrorY(GraphicOps.mirrorY(g)))
        assertEquals(880f, GraphicOps.mirrorX(g).players.single().x, 0.001f)
        assertEquals(-30f, GraphicOps.mirrorX(g).players.single().facingAngle!!, 0.001f)
        assertEquals(750f, GraphicOps.mirrorX(g).zones.single().x, 0.001f)
    }

    @Test
    fun rotatingThePitchBothWaysRestoresTheLayout() {
        var g = Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false)
        g = GraphicOps.addPlayer(g, Team.HOME, 200f, 700f).first
        g = GraphicOps.addLine(g, LineStyle.DASHED_RUN, 100f, 100f, 400f, 250f).first
        g = GraphicOps.addZone(g, ZoneShape.ELLIPSE, 50f, 60f, 250f, 160f).first
        val horizontal = GraphicOps.togglePitchOrientation(g)
        assertTrue(horizontal.isHorizontalPitch)
        val back = GraphicOps.togglePitchOrientation(horizontal)
        assertFalse(back.isHorizontalPitch)
        assertEquals(g.players.single().x, back.players.single().x, 0.01f)
        assertEquals(g.players.single().y, back.players.single().y, 0.01f)
        assertEquals(g.zones.single().width, back.zones.single().width, 0.01f)
        assertEquals(g.zones.single().x, back.zones.single().x, 0.01f)
        assertEquals(g.lines.single().endY, back.lines.single().endY, 0.01f)
        // The goal at the top of a vertical pitch ends up on the left of the horizontal one.
        assertEquals(700f, horizontal.players.single().x, 0.01f)
    }

    @Test
    fun rotateSelectionTurnsPlayersToFaceAndRotatesGroupsAroundCentre() {
        var g = GraphicOps.addPlayer(blank, Team.HOME, 400f, 500f).first
        g = GraphicOps.addPlayer(g, Team.HOME, 600f, 500f).first
        val single = GraphicOps.rotate(g, setOf(g.players[0].id), 90f)
        assertEquals(90f, single.players[0].facingAngle!!, 0.001f)
        assertEquals(400f, single.players[0].x, 0.001f)
        val both = GraphicOps.rotate(g, g.players.map { it.id }.toSet(), 90f)
        assertEquals(500f, both.players[0].x, 0.01f); assertEquals(400f, both.players[0].y, 0.01f)
        assertEquals(500f, both.players[1].x, 0.01f); assertEquals(600f, both.players[1].y, 0.01f)
    }

    @Test
    fun curveHandleSitsOnTheCurveAndStraightensBackOntoTheChord() {
        var (g, id) = GraphicOps.addLine(blank, LineStyle.SOLID_PASS, 0f, 0f, 400f, 0f)
        g = GraphicOps.moveLineHandle(g, id, LineHandle.CONTROL, 200f, 100f)
        val curved = g.lines.single()
        val mid = GraphicOps.curveMid(curved)
        assertEquals(200f, mid.x, 0.001f); assertEquals(100f, mid.y, 0.001f)
        assertEquals(200f, curved.controlY!!, 0.001f)
        val flat = GraphicOps.moveLineHandle(g, id, LineHandle.CONTROL, 200f, 2f).lines.single()
        assertNull(flat.controlX)
    }

    @Test
    fun linkingAndUnitCleanup() {
        var g = blank
        repeat(3) { g = GraphicOps.addPlayer(g, Team.HOME, 100f + it * 50, 500f).first }
        val ids = g.players.map { it.id }.toSet()
        g = GraphicOps.linkUnit(g, ids)
        assertEquals(1, g.players.mapNotNull { it.linkedUnitId }.distinct().size)
        g = GraphicOps.delete(g, setOf(g.players[0].id, g.players[1].id))   // one member left: link dissolves
        assertNull(g.players.single().linkedUnitId)
    }

    @Test
    fun clearEmptiesElementsButKeepsPitchSettings() {
        var g = Graphic.blank(PitchPreset.FULL_11V11, false).copy(showFieldThirds = true)
        g = GraphicOps.addPlayer(g, Team.HOME, 1f, 1f).first
        val cleared = GraphicOps.clear(g)
        assertTrue(cleared.isEmpty)
        assertEquals(PitchPreset.FULL_11V11, cleared.pitch)
        assertTrue(cleared.showFieldThirds)
    }

    @Test
    fun lassoSkipsLockedZones() {
        var g = GraphicOps.addPlayer(blank, Team.HOME, 100f, 100f).first
        g = GraphicOps.addZone(g, ZoneShape.RECTANGLE, 50f, 50f, 150f, 150f).first
        g = GraphicOps.toggleLock(g, g.zones.map { it.id }.toSet())
        val hit = GraphicOps.lassoSelect(g, 0f, 0f, 300f, 300f)
        assertEquals(setOf(g.players.single().id), hit)
        assertNotEquals(0, hit.size)
    }
}
