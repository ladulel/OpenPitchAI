package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryAndHitTest {

    @Test
    fun fullPitchAtFitScaleFillsTheWorldWithRealProportions() {
        val spec = PitchSpecs.of(PitchPreset.FULL_11V11)
        val v = PitchLayout(spec, horizontal = false, unitsPerYard = 9.09f)
        assertEquals(1000f, v.bottom - v.top, 1f)
        assertEquals(70f / 110f, (v.right - v.left) / (v.bottom - v.top), 0.002f)
        assertEquals(500f, (v.left + v.right) / 2f, 0.01f)
        val h = PitchLayout(spec, horizontal = true, unitsPerYard = 9.09f)
        assertEquals((v.right - v.left), (h.bottom - h.top), 0.01f)
    }

    @Test
    fun oversizedUnitsPerYardNeverPushesThePitchOffTheWorld() {
        for (p in PitchPreset.entries) {
            val l = PitchLayout(PitchSpecs.of(p), horizontal = true, unitsPerYard = 100f)
            assertTrue("$p left", l.left >= -0.01f); assertTrue("$p right", l.right <= 1000.01f)
            assertTrue("$p top", l.top >= -0.01f); assertTrue("$p bottom", l.bottom <= 1000.01f)
        }
    }

    @Test
    fun viewTransformIsUniformAndInvertible() {
        val layout = PitchLayout(PitchSpecs.of(PitchPreset.FULL_11V11), false, 9.09f)
        val tr = ViewTransform.build(layout, 1080f, 1800f, 1f, 500f, 500f)
        // One scale for both axes: 100 world units cover the same number of px horizontally and vertically.
        assertEquals(tr.sx(600f) - tr.sx(500f), tr.sy(600f) - tr.sy(500f), 0.001f)
        assertEquals(321f, tr.wx(tr.sx(321f)), 0.01f)
        assertEquals(77f, tr.wy(tr.sy(77f)), 0.01f)
        // The pitch plus margin fits inside the viewport on both axes.
        assertTrue(tr.sx(layout.left) >= 0f && tr.sx(layout.right) <= 1080f)
        assertTrue(tr.sy(layout.top) >= 0f && tr.sy(layout.bottom) <= 1800f)
        // And is centred.
        assertEquals(540f, (tr.sx(layout.left) + tr.sx(layout.right)) / 2f, 0.5f)
    }

    @Test
    fun zoomIsClampedAndPanStaysInsideTheWorld() {
        val layout = PitchLayout(PitchSpecs.of(PitchPreset.HALF_PITCH), true, 14f)
        val max = ViewTransform.build(layout, 1000f, 1000f, 99f, 500f, 500f)
        assertEquals(4f, max.zoom, 0f)
        val panned = ViewTransform.build(layout, 1000f, 1000f, 4f, -9999f, 9999f)
        assertTrue(panned.cx > 0f && panned.cy < 1100f)
        val unzoomed = ViewTransform.build(layout, 1000f, 1000f, 1f, 123f, 321f)
        assertEquals(500f, unzoomed.cx, 0.001f)
    }

    private fun sizing(graphic: Graphic = Graphic.blank(PitchPreset.BLANK_GRASS)): Sizing {
        val layout = PitchLayout.of(graphic)
        return Sizing(ViewTransform.build(layout, 1000f, 1000f, 1f, 500f, 500f), 2f, layout.upy)
    }

    @Test
    fun ballsBeatPlayersAndPlayersBeatEquipmentAndZones() {
        var g = Graphic.blank(PitchPreset.BLANK_GRASS)
        g = GraphicOps.addZone(g, ZoneShape.RECTANGLE, 400f, 400f, 600f, 600f).first
        g = GraphicOps.addEquipment(g, EquipmentType.CONE, 500f, 500f).first
        val (g2, pid) = GraphicOps.addPlayer(g, Team.HOME, 505f, 500f)
        val (g3, bid) = GraphicOps.addEquipment(g2, EquipmentType.BALL, 510f, 502f)
        val s = sizing(g3)
        val sx = s.tr.sx(505f); val sy = s.tr.sy(500f)
        assertEquals(bid, (HitTester.hit(g3, emptySet(), s, sx, sy) as ItemHit).id)
        assertEquals(pid, (HitTester.hit(g2, emptySet(), s, sx, sy) as ItemHit).id)
        val coneOnly = g.copy(zones = g.zones)
        assertEquals(ElementKind.EQUIPMENT, (HitTester.hit(coneOnly, emptySet(), s, s.tr.sx(500f), s.tr.sy(500f)) as ItemHit).kind)
        val zoneOnly = GraphicOps.clear(g).copy(zones = g.zones)
        assertEquals(ElementKind.ZONE, (HitTester.hit(zoneOnly, emptySet(), s, s.tr.sx(450f), s.tr.sy(450f)) as ItemHit).kind)
    }

    @Test
    fun touchTargetIsAtLeast24dpAndStrictModeUsesVisualSize() {
        val (g, _) = GraphicOps.addEquipment(Graphic.blank(PitchPreset.BLANK_GRASS), EquipmentType.DISC_MARKER, 500f, 500f)
        val s = sizing(g)
        val dp = 2f
        assertNotNull(HitTester.hit(g, emptySet(), s, s.tr.sx(500f) + 23f * dp, s.tr.sy(500f)))
        assertNull(HitTester.hit(g, emptySet(), s, s.tr.sx(500f) + 26f * dp, s.tr.sy(500f)))
        assertNull(HitTester.hit(g, emptySet(), s, s.tr.sx(500f) + 15f * dp, s.tr.sy(500f), strict = true))
    }

    @Test
    fun lockedZonesAreIgnoredForDragsButNotForTaps() {
        var g = Graphic.blank(PitchPreset.BLANK_GRASS)
        g = GraphicOps.addZone(g, ZoneShape.RECTANGLE, 300f, 300f, 700f, 700f).first
        g = GraphicOps.toggleLock(g, g.zones.map { it.id }.toSet())
        val s = sizing(g)
        assertNull(HitTester.hit(g, emptySet(), s, s.tr.sx(500f), s.tr.sy(500f)))
        assertNotNull(HitTester.hit(g, emptySet(), s, s.tr.sx(500f), s.tr.sy(500f), includeLockedZones = true))
    }

    @Test
    fun selectedLineExposesHandlesThatWinOverPlayersUnderThem() {
        var g = Graphic.blank(PitchPreset.BLANK_GRASS)
        g = GraphicOps.addPlayer(g, Team.HOME, 300f, 500f).first
        val (g2, lid) = GraphicOps.addLine(g, LineStyle.SOLID_PASS, 300f, 500f, 700f, 500f)
        val s = sizing(g2)
        val atStart = HitTester.hit(g2, setOf(lid), s, s.tr.sx(300f), s.tr.sy(500f))
        assertEquals(LineHandleHit(lid, LineHandle.START), atStart)
        val mid = HitTester.hit(g2, setOf(lid), s, s.tr.sx(500f), s.tr.sy(500f))
        assertEquals(LineHandleHit(lid, LineHandle.CONTROL), mid)
        // Not selected: the player is what you grab.
        assertEquals(ElementKind.PLAYER, (HitTester.hit(g2, emptySet(), s, s.tr.sx(300f), s.tr.sy(500f)) as ItemHit).kind)
        // Along the line (away from handles) a tap selects the line.
        assertEquals(ElementKind.LINE, (HitTester.hit(g2, emptySet(), s, s.tr.sx(600f), s.tr.sy(504f)) as ItemHit).kind)
    }
}
