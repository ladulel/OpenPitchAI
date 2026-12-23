package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** Switching presets keeps real-world size; off-pitch items are reported and can be fitted back. */
class PresetSwitchTest {
    private fun drill(preset: PitchPreset = PitchPreset.HALF_PITCH): Graphic {
        val g = Graphic.blank(preset)
        val u = PitchLayout.of(g).upy
        val c = 500f
        return g.copy(
            players = listOf(
                Player(id = "a", x = c - 7.5f * u, y = c - 7.5f * u, team = Team.HOME, label = "1"),
                Player(id = "b", x = c + 7.5f * u, y = c + 7.5f * u, team = Team.AWAY, label = "1")
            ),
            equipment = listOf(Equipment(id = "e", type = EquipmentType.CONE, x = c + 7.5f * u, y = c - 7.5f * u)),
            lines = listOf(Line(id = "l", style = LineStyle.SOLID_PASS, startX = c - 7.5f * u, startY = c - 7.5f * u,
                endX = c + 7.5f * u, endY = c + 7.5f * u, controlX = c + 3f * u, controlY = c - 4f * u)),
            zones = listOf(Zone(id = "z", x = c - 7.5f * u, y = c - 7.5f * u, width = 15f * u, height = 15f * u)),
            labels = listOf(Label(id = "t", x = c, y = c - 9f * u, text = "15 x 15 yd"))
        )
    }

    private fun yd(g: Graphic, x0: Float, y0: Float, x1: Float, y1: Float) = hypot(x1 - x0, y1 - y0) / PitchLayout.of(g).upy

    @Test
    fun aSquareKeepsItsYardsOnABiggerPitch() {
        val half = drill()
        val full = GraphicOps.switchPreset(half, PitchPreset.FULL_11V11)
        assertEquals(PitchPreset.FULL_11V11, full.pitch)
        val z = full.zones.single()
        val u = PitchLayout.of(full).upy
        assertEquals(15f, z.width / u, 0.01f)
        assertEquals(15f, z.height / u, 0.01f)
        val a = full.players[0]; val b = full.players[1]
        assertEquals(yd(half, half.players[0].x, half.players[0].y, half.players[1].x, half.players[1].y), yd(full, a.x, a.y, b.x, b.y), 0.01f)
        // The pass bend moves with the line.
        val l0 = half.lines.single(); val l1 = full.lines.single()
        assertEquals(yd(half, 500f, 500f, l0.controlX!!, l0.controlY!!), yd(full, 500f, 500f, l1.controlX!!, l1.controlY!!), 0.01f)
    }

    @Test
    fun roundTripRestoresCoordinates() {
        val half = drill()
        val back = GraphicOps.switchPreset(GraphicOps.switchPreset(half, PitchPreset.FULL_11V11), PitchPreset.HALF_PITCH)
        fun close(a: Float, b: Float) = assertEquals(a, b, 0.01f)
        half.players.zip(back.players).forEach { (p, q) -> close(p.x, q.x); close(p.y, q.y) }
        half.equipment.zip(back.equipment).forEach { (p, q) -> close(p.x, q.x); close(p.y, q.y) }
        half.labels.zip(back.labels).forEach { (p, q) -> close(p.x, q.x); close(p.y, q.y) }
        half.lines.zip(back.lines).forEach { (p, q) ->
            close(p.startX, q.startX); close(p.startY, q.startY); close(p.endX, q.endX); close(p.endY, q.endY)
            close(p.controlX!!, q.controlX!!); close(p.controlY!!, q.controlY!!)
        }
        half.zones.zip(back.zones).forEach { (p, q) -> close(p.x, q.x); close(p.y, q.y); close(p.width, q.width); close(p.height, q.height) }
    }

    @Test
    fun offPitchItemsAreCountedAndCanBeFitted() {
        // A drill spread over most of a full pitch does not fit on a penalty box at real size.
        val g = Graphic.blank(PitchPreset.FULL_11V11)
        val l = PitchLayout.of(g)
        val wide = g.copy(players = listOf(
            Player(id = "a", x = l.left + 5f * l.upy, y = 500f, team = Team.HOME, label = "1"),
            Player(id = "b", x = l.right - 5f * l.upy, y = 500f, team = Team.HOME, label = "2"),
            Player(id = "c", x = 500f, y = 500f, team = Team.AWAY, label = "1")
        ))
        assertEquals(0, GraphicOps.offPitchCount(wide))
        val box = GraphicOps.switchPreset(wide, PitchPreset.PENALTY_BOX)
        assertEquals(2, GraphicOps.offPitchCount(box))
        val fitted = GraphicOps.fitIntoPitch(box)
        assertEquals(0, GraphicOps.offPitchCount(fitted))
        // Proportions are kept: the centre player stays in the middle, the two wings stay symmetric.
        val p = fitted.players
        assertEquals(500f, p[2].x, 0.01f)
        assertEquals(abs(p[0].x - 500f), abs(p[1].x - 500f), 0.5f)
    }

    @Test
    fun anAiPatchThatChangesPresetKeepsRealSizeAndStaysOnThePitch() {
        val half = drill()
        val out = AgentProtocol.applyPatch(half, AgentPatch(pitch = PitchPreset.FULL_11V11))
        val z = out.zones.single()
        assertEquals(15f, z.width / PitchLayout.of(out).upy, 0.05f)
        val box = AgentProtocol.applyPatch(GraphicOps.switchPreset(half, PitchPreset.FULL_11V11), AgentPatch(pitch = PitchPreset.PENALTY_BOX))
        assertEquals(0, GraphicOps.offPitchCount(box))
    }

    @Test
    fun turnToFitOnlyWhenTheGainIsWorthIt() {
        val drawn = drill()
        // A half pitch drawn the tall way round, seen on a landscape view: turning it shows it far larger.
        val a = drawn.copy(isHorizontalPitch = false); val b = drawn.copy(isHorizontalPitch = true)
        val aIsTall = PitchLayout.of(a).let { it.bottom - it.top > it.right - it.left }
        val tall = if (aIsTall) a else b
        val wide = if (aIsTall) b else a
        val gain = TurnToFit.gain(tall, 2000f, 900f)
        assertTrue("gain $gain", gain >= DesignTokens.Gestures.TURN_TO_FIT_MIN_AREA_GAIN)
        assertTrue(TurnToFit.shouldOffer(tall, 2000f, 900f, FitInsets.NONE, dismissed = false, previewing = false))
        // Already the better way round: nothing to offer.
        assertTrue(TurnToFit.gain(wide, 2000f, 900f) < 1f)
        assertTrue(!TurnToFit.shouldOffer(wide, 2000f, 900f, FitInsets.NONE, false, false))
        // Dismissed, previewing a suggestion, or an empty pitch: never.
        assertTrue(!TurnToFit.shouldOffer(tall, 2000f, 900f, FitInsets.NONE, dismissed = true, previewing = false))
        assertTrue(!TurnToFit.shouldOffer(tall, 2000f, 900f, FitInsets.NONE, dismissed = false, previewing = true))
        assertTrue(!TurnToFit.shouldOffer(Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false), 2000f, 900f, FitInsets.NONE, false, false))
        // A near-square view: the small gain stays under the threshold.
        val sq = TurnToFit.gain(tall, 1000f, 980f)
        assertTrue("square gain $sq", sq < DesignTokens.Gestures.TURN_TO_FIT_MIN_AREA_GAIN)
        assertTrue(!TurnToFit.shouldOffer(tall, 1000f, 980f, FitInsets.NONE, false, false))
    }
}
