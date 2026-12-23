package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Render-time placement: badges beside lines, balls at the feet, labels off players. Stored coordinates never change. */
class DeclutterTest {
    private val base = Graphic.blank(PitchPreset.BLANK_GRASS)
    private val layout = PitchLayout.of(base)
    private val u = layout.upy
    private val tr = ViewTransform.build(layout, 360f, 640f, 1f, 500f, 500f)
    private val s = Sizing(tr, 1f, u)

    private val a = Player(id = "a", x = 500f - 8f * u, y = 500f, team = Team.HOME, label = "1")
    private val b = Player(id = "b", x = 500f + 8f * u, y = 500f, team = Team.HOME, label = "2")
    private val c = Player(id = "c", x = 500f, y = 500f + 1.2f * u, team = Team.AWAY, label = "1")

    private fun d(p: Player, q: Pt) = hypot(tr.sx(p.x) - q.x, tr.sy(p.y) - q.y)

    @Test
    fun sequenceBadgeSitsBesideTheLineNeverOnAPlayer() {
        val pass = Line(id = "l", style = LineStyle.SOLID_PASS, startX = a.x, startY = a.y, endX = b.x, endY = b.y, sequenceNumber = 1)
        val g = base.copy(players = listOf(a, b, c), lines = listOf(pass))
        val spot = Declutter().compute(g, tr, s).badge["l"]
        assertNotNull(spot)
        val R = DesignTokens.Lines.SEQ_BADGE_R
        for (p in g.players) assertTrue("badge clear of ${p.id}", d(p, spot!!) >= s.playerR(1f) + R)
        // Beside the line (offset off the stroke), and near its middle rather than at the passer.
        val midX = (tr.sx(a.x) + tr.sx(b.x)) / 2f
        assertTrue(abs(spot!!.y - tr.sy(a.y)) >= R)
        assertTrue(abs(spot.x - midX) < (tr.sx(b.x) - tr.sx(a.x)) * 0.3f)
        // The badge goes on the side away from the defender below the line.
        assertTrue(spot.y < tr.sy(a.y))
    }

    @Test
    fun attachedBallSitsAtTheFeetClearOfTheNumber() {
        val ball = Equipment(id = "ball", type = EquipmentType.BALL, x = a.x, y = a.y, attachedToPlayerId = "a")
        val g = base.copy(players = listOf(a, b), equipment = listOf(ball))
        val spot = Declutter().compute(g, tr, s).ball["ball"]!!
        val r = s.playerR(1f); val br = s.ballR(1f)
        val dist = d(a, spot)
        assertTrue("outside the number ($dist)", dist - br >= r * 0.6f)
        assertTrue("still touching the player ($dist)", dist <= r + br * 1.2f)
        assertTrue("below the player by default", spot.y > tr.sy(a.y))
        // Stored data is untouched.
        assertEquals(a.x, g.equipment.single().x, 0f)
    }

    @Test
    fun ballTurnsAwayFromATeamMateStandingWhereItWouldGo() {
        val mate = Player(id = "m", x = a.x + 0.9f * u, y = a.y + 1.4f * u, team = Team.HOME, label = "3")
        val ball = Equipment(id = "ball", type = EquipmentType.BALL, x = a.x + 0.3f * u, y = a.y + 0.45f * u, attachedToPlayerId = "a")
        val g = base.copy(players = listOf(a, mate), equipment = listOf(ball))
        val spot = Declutter().compute(g, tr, s).ball["ball"]!!
        assertTrue(d(mate, spot) >= s.playerR(1f) + s.ballR(1f))
    }

    @Test
    fun labelNudgesOffAPlayerItWouldCover() {
        val note = Label(id = "t", x = c.x, y = c.y, text = "2-touch finish")
        val g = base.copy(players = listOf(c), labels = listOf(note))
        val spot = Declutter().compute(g, tr, s).label["t"]
        assertNotNull(spot)
        val hw = s.labelHalfWidth(note.text); val hh = s.labelTextSize() * 0.78f
        val px = tr.sx(c.x); val py = tr.sy(c.y)
        val dx = max(max(spot!!.x - hw - px, 0f), px - (spot.x + hw)); val dy = max(max(spot.y - hh - py, 0f), py - (spot.y + hh))
        assertTrue("label rect clear of the player", hypot(dx, dy) >= s.playerR(1f))
        assertTrue("nudged, not thrown across the pitch", hypot(spot.x - px, spot.y - py) < hh * 5f + hw)
    }

    @Test
    fun clearLabelsAndSelectedItemsStayPut() {
        val free = Label(id = "free", x = 200f, y = 200f, text = "Start")
        val onPlayer = Label(id = "sel", x = c.x, y = c.y, text = "Press")
        val g = base.copy(players = listOf(c), labels = listOf(free, onPlayer))
        val dc = Declutter().compute(g, tr, s, pinned = setOf("sel"))
        assertNull(dc.label["free"])
        assertNull(dc.label["sel"])
        assertFalse(dc.ball.isNotEmpty())
    }

    @Test
    fun itemArtShrinksWhenThePitchIsDrawnSmallerThanTheReferenceFit() {
        val half = PitchLayout.of(Graphic.blank(PitchPreset.HALF_PITCH))
        fun shrink(w: Float, h: Float, zoom: Float = 1f) = Sizing(ViewTransform.build(half, w, h, zoom, 500f, 500f), 1f, half.upy).fitShrink
        assertEquals(1f, shrink(DesignTokens.Density.REF_W, DesignTokens.Density.REF_H), 0.001f)
        assertEquals(1f, shrink(800f, 1200f), 0.001f)                       // tablets and exports never grow art
        val small = shrink(DesignTokens.Density.REF_W * 0.85f, DesignTokens.Density.REF_H * 0.85f)
        assertEquals(0.85f, small, 0.01f)                                     // in proportion...
        assertEquals(DesignTokens.Item.FIT_SHRINK_MIN, shrink(120f, 120f), 0.001f)   // ...down to a readable floor
        assertEquals(small, shrink(DesignTokens.Density.REF_W * 0.85f, DesignTokens.Density.REF_H * 0.85f, zoom = 2f), 0.01f)  // zoom keeps its own growth
    }

    @Test
    fun bigPitchesGetSmallerArtAndWiderGaps() {
        fun ref(p: PitchPreset): Float {
            val l = PitchLayout.of(Graphic.blank(p))
            return ViewTransform.build(l, DesignTokens.Density.REF_W, DesignTokens.Density.REF_H, 1f, 500f, 500f).refPpy
        }
        val half = pitchArtScale(ref(PitchPreset.HALF_PITCH))
        val seven = pitchArtScale(ref(PitchPreset.SEVEN_V_SEVEN))
        val nine = pitchArtScale(ref(PitchPreset.NINE_V_NINE))
        val full = pitchArtScale(ref(PitchPreset.FULL_11V11))
        assertEquals(1f, pitchArtScale(ref(PitchPreset.BLANK_GRASS)), 0.001f)
        assertTrue("half $half", half > 0.95f)
        assertTrue("7v7 $seven, 9v9 $nine, 11v11 $full", seven >= nine && nine > full)
        assertTrue("11v11 $full", full in DesignTokens.Item.PITCH_SHRINK_MIN..0.9f)
        // Gaps follow the art: on a full pitch two pawns' widths never overlap.
        val g11 = Graphic.blank(PitchPreset.FULL_11V11)
        val l11 = PitchLayout.of(g11)
        val s11 = Sizing(ViewTransform.build(l11, DesignTokens.Density.REF_W, DesignTokens.Density.REF_H, 1f, 500f, 500f), 1f, l11.upy)
        val pawnYd = 2f * s11.playerR(1f) * DesignTokens.Item.PAWN_SHOULDER_W / (l11.upy * s11.tr.k)
        assertTrue(Spacing.rules(g11).playerGapYd > pawnYd)
    }

    @Test
    fun touchTargetsKeepTheirFloorAtEveryItemSize() {
        val lone = base.copy(players = listOf(a))
        val radii = ItemSize.entries.map { size ->
            val sz = Sizing(tr, 1f, u, size.scale)
            assertEquals(DesignTokens.Item.MIN_TOUCH, sz.minTouch, 0.001f)
            // A tap 23dp from the centre still lands on the player, though the art is far smaller than that.
            val hit = HitTester.hit(lone, emptySet(), sz, tr.sx(a.x) + 23f, tr.sy(a.y))
            assertTrue("$size", hit is ItemHit && hit.id == "a")
            sz.playerR(1f)
        }
        assertTrue(radii[0] < radii[1] && radii[1] < radii[2])
        assertTrue(radii[2] < DesignTokens.Item.MIN_TOUCH)
    }

    @Test
    fun hitTestFindsTheBallWhereItIsDrawn() {
        val ball = Equipment(id = "ball", type = EquipmentType.BALL, x = a.x, y = a.y, attachedToPlayerId = "a")
        val g = base.copy(players = listOf(a), equipment = listOf(ball))
        val spot = Declutter().compute(g, tr, s).ball["ball"]!!
        val hit = HitTester.hit(g, emptySet(), s, spot.x + (spot.x - tr.sx(a.x)) * 0.15f, spot.y + (spot.y - tr.sy(a.y)) * 0.15f, strict = true)
        assertEquals(ItemHit("ball", ElementKind.EQUIPMENT), hit)
    }
}
