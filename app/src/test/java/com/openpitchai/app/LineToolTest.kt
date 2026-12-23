package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** The plain Line tool (no arrowhead), angle snapping for every line tool, and the offline engine's lines. */
class LineToolTest {

    private fun controller() = EditorController(Graphic.blank(PitchPreset.BLANK_GRASS)).also { it.setViewport(1000f, 1000f, 2f) }

    // ---- snapping math ----

    @Test
    fun snapsLevelUprightAndDiagonalWithinFourDegrees() {
        // 3 degrees below level -> exactly level, same length.
        val level = LineSnap.snap(100f, 100f, 100f + 200f * 0.99863f, 100f + 200f * 0.05234f)!!
        assertEquals(100f, level.y, 0.0001f)
        assertEquals(300f, level.x, 0.01f)
        assertEquals(0f, level.axisDeg, 0f)
        // 2 degrees off upright, drawn upwards.
        val up = LineSnap.snap(500f, 500f, 500f + 100f * 0.0349f, 500f - 100f * 0.99939f)!!
        assertEquals(500f, up.x, 0.0001f)
        assertEquals(400f, up.y, 0.01f)
        assertEquals(90f, up.axisDeg, 0f)
        // 44 degrees -> 45, with the length kept.
        val d = LineSnap.snap(0f, 0f, 100f, 96.5688f)!!
        assertEquals(d.x, d.y, 0.001f)
        assertEquals(hypot(100f, 96.5688f), hypot(d.x, d.y), 0.01f)
        assertEquals(45f, d.axisDeg, 0f)
        // The other diagonal (down-left, 135 degrees).
        val e = LineSnap.snap(0f, 0f, -100f, 97f)!!
        assertEquals(-e.x, e.y, 0.001f)
        assertEquals(135f, e.axisDeg, 0f)
    }

    @Test
    fun aDeliberateDiagonalIsLeftAlone() {
        for (deg in listOf(10f, 20f, 30f, 40f, 50f, 60f, 70f, 80f, 100f, 125f, 170f, -35f, -100f)) {
            val r = Math.toRadians(deg.toDouble())
            assertNull("$deg degrees must stay as drawn", LineSnap.snap(0f, 0f, (150 * Math.cos(r)).toFloat(), (150 * Math.sin(r)).toFloat()))
        }
        // Just outside the window on either side of level and 45.
        for (deg in listOf(4.5f, -4.5f, 40.4f, 49.6f)) {
            val r = Math.toRadians(deg.toDouble())
            assertNull(LineSnap.snap(0f, 0f, (150 * Math.cos(r)).toFloat(), (150 * Math.sin(r)).toFloat()))
        }
        assertNull("no length, nothing to snap", LineSnap.snap(5f, 5f, 5f, 5f))
    }

    @Test
    fun snapIsSymmetricAcrossEveryDirection() {
        for (target in 0 until 360 step 45) for (off in listOf(-3.9f, 0f, 3.9f)) {
            val r = Math.toRadians((target + off).toDouble())
            val s = LineSnap.snap(10f, 10f, 10f + (80 * Math.cos(r)).toFloat(), 10f + (80 * Math.sin(r)).toFloat())
            assertNotNull("$target + $off", s)
            assertEquals(80f, hypot(s!!.x - 10f, s.y - 10f), 0.01f)
            assertEquals((target % 180).toFloat(), s.axisDeg, 0f)
        }
    }

    // ---- the tool ----

    @Test
    fun plainLineIsStoredAsAnOrdinaryLineWithoutAnArrowhead() {
        val c = controller()
        c.addLine(LineStyle.SOLID_PASS, 300f, 400f, 700f, 400f, plain = true)
        c.addLine(LineStyle.DASHED_RUN, 300f, 500f, 700f, 500f, plain = true)
        c.addLine(LineStyle.SOLID_PASS, 300f, 600f, 700f, 600f)   // a pass keeps its arrowhead
        val (solid, dashed, pass) = c.graphic.lines
        assertFalse(solid.hasArrow); assertFalse(dashed.hasArrow); assertTrue(pass.hasArrow)
        assertTrue(solid.isPlain()); assertTrue(dashed.isPlain()); assertFalse(pass.isPlain())
        assertEquals(LineStyle.SOLID_PASS, solid.style); assertEquals(LineStyle.DASHED_RUN, dashed.style)
        assertEquals(Palette.PLAIN_LINE, solid.colorHex)
        assertEquals(DesignTokens.Lines.defaultStroke(LineStyle.SOLID_PASS), solid.strokeWidth, 0f)   // matches a pass
        assertNull("no badge unless 1-2-3 is on", solid.sequenceNumber)
        assertFalse("not the white of the pitch markings", Palette.PLAIN_LINE.equals(Palette.lineDefault(LineStyle.SOLID_PASS), true))
        assertEquals(Palette.lineDefault(LineStyle.SOLID_PASS), pass.colorHex)
    }

    @Test
    fun plainLinesGetBadgesOnlyWhenNumberingIsOn() {
        val c = controller()
        c.autoNumberLines = true
        c.addLine(LineStyle.SOLID_PASS, 300f, 400f, 700f, 400f, plain = true)
        assertEquals(1, c.graphic.lines.single().sequenceNumber)
    }

    @Test
    fun theArrowToggleStillWorksOnBothKinds() {
        val c = controller()
        c.addLine(LineStyle.SOLID_PASS, 300f, 400f, 700f, 400f, plain = true)
        val id = c.graphic.lines.single().id
        c.select(setOf(id))
        c.toggleArrow()
        assertTrue(c.graphic.lines.single().hasArrow)
        assertFalse(c.graphic.lines.single().isPlain())
        c.toggleArrow()
        assertFalse(c.graphic.lines.single().hasArrow)
        assertTrue(c.graphic.lines.single().isPlain())
        c.undo(); c.undo()
        assertFalse(c.graphic.lines.single().hasArrow)
    }

    @Test
    fun plainLineColourIsStickyAndSeparateFromPass() {
        val c = controller()
        assertEquals(Palette.PLAIN_LINE, c.lineColorFor(LineStyle.SOLID_PASS, plain = true))
        c.addLine(LineStyle.SOLID_PASS, 300f, 400f, 700f, 400f, plain = true)
        c.select(setOf(c.graphic.lines.single().id))
        c.recolorSelection("#DC2626")
        assertEquals("#DC2626", c.lineColorFor(LineStyle.SOLID_PASS, plain = true))
        assertEquals("#DC2626", c.lineColorFor(LineStyle.DASHED_RUN, plain = true))
        assertEquals("the pass colour is untouched", Palette.lineDefault(LineStyle.SOLID_PASS), c.lineColorFor(LineStyle.SOLID_PASS))
        c.addLine(LineStyle.DASHED_RUN, 300f, 500f, 700f, 500f, plain = true)
        assertEquals("#DC2626", c.graphic.lines.last().colorHex)
    }

    @Test
    fun toolMemoryAndSlots() {
        val line = Tool.DrawLine(LineStyle.DASHED_RUN, plain = true)
        assertEquals(DockSlot.PASS, line.slot())
        assertEquals(DockSlot.RUN, Tool.DrawLine(LineStyle.DASHED_RUN).slot())
        val mem = DockMemory()
        mem.note(line)
        assertEquals(line, mem.toolFor(DockSlot.PASS))
        mem.note(Tool.DrawLine(LineStyle.TRANSITION_COUNTER))
        assertEquals(Tool.DrawLine(LineStyle.TRANSITION_COUNTER), mem.toolFor(DockSlot.PASS))
        mem.note(Tool.DrawLine(LineStyle.DASHED_RUN))   // the Run cell does not overwrite the Pass cell
        assertEquals(Tool.DrawLine(LineStyle.TRANSITION_COUNTER), mem.toolFor(DockSlot.PASS))
        assertEquals(listOf("Line", "Dashed", "Pass", "Run", "Dribble", "Shot", "Counter"), LINE_CHOICES.map { it.second })
    }

    @Test
    fun codecRoundTripKeepsAPlainLine() {
        val c = controller()
        c.addLine(LineStyle.SOLID_PASS, 300f, 400f, 700f, 400f, plain = true)
        c.addLine(LineStyle.DASHED_RUN, 300f, 500f, 700f, 500f, plain = true)
        val ex = Exercise(title = "Lines", graphic = c.graphic)
        val back = Codec.decodeExercise(Codec.encode(ex))
        assertEquals(ex.graphic.lines, back.graphic.lines)
        assertTrue(back.graphic.lines.all { !it.hasArrow && it.isPlain() })
        assertTrue("hasArrow false is written, not dropped", Codec.encode(ex).contains("\"hasArrow\":false"))
    }

    @Test
    fun tidyDoesNotReattachAPlainLineToAPlayer() {
        var g = Graphic.blank(PitchPreset.BLANK_GRASS)
        g = GraphicOps.addPlayer(g, Team.HOME, 500f, 500f).first
        val (g2, _) = GraphicOps.addLine(g, LineStyle.SOLID_PASS, 520f, 400f, 520f, 600f, Palette.PLAIN_LINE, false, hasArrow = false)
        val out = LayoutTidier.tidy(g2).graphic.lines.single()
        assertEquals(520f, out.startX, 0.01f); assertEquals(520f, out.endX, 0.01f)
    }

    // ---- offline engine ----

    private fun withPlayers(): Exercise {
        val out = DrillParser.respond("5v3 possession game in a 30x40 yard area")
        return out.proposal!!
    }

    @Test
    fun offlineEngineDrawsOffsideAndDefensiveLinesWithoutArrowheads() {
        val ex = withPlayers()
        for ((prompt, dashed) in listOf("add an offside line" to true, "draw a defensive line" to true, "add a line" to false, "draw a dashed line" to true)) {
            val out = DrillParser.respond(prompt, ex)
            assertEquals(prompt, ReplyKind.PATCH, out.kind)
            val added = out.proposal!!.graphic.lines.filter { l -> ex.graphic.lines.none { it.id == l.id } }
            assertEquals(prompt, 1, added.size)
            val l = added.single()
            assertFalse(prompt, l.hasArrow)
            assertEquals(prompt, if (dashed) LineStyle.DASHED_RUN else LineStyle.SOLID_PASS, l.style)
            assertEquals(Palette.PLAIN_LINE, l.colorHex)
            val lay = PitchLayout.of(out.proposal!!.graphic)
            assertTrue(l.startX in lay.left..lay.right && l.endX in lay.left..lay.right && l.startY in lay.top..lay.bottom && l.endY in lay.top..lay.bottom)
        }
        // A line of cones or a pass is not a plain line.
        val cones = DrillParser.respond("add a line of 4 cones", ex)
        assertTrue(cones.proposal?.graphic?.lines?.none { !it.hasArrow } ?: true)
    }

    @Test
    fun manualAndKnowledgeBaseExplainTheLineTool() {
        val manual = TacticalKnowledgeBase.getAppManual()
        assertTrue(manual.contains("hasArrow false") && manual.contains("#22D3EE"))
        val answer = TacticalKnowledgeBase.answer("how do I draw an offside line?")
        assertNotNull(answer)
        assertTrue(answer!!.contains("Line tool"))
    }
}
