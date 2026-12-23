package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorControllerTest {

    private fun controller() = EditorController(Graphic.blank(PitchPreset.BLANK_GRASS)).also { it.setViewport(1000f, 1000f, 2f) }

    @Test
    fun placementSelectsNothingAndIsOneUndoStep() {
        val c = controller()
        c.placeAt(Tool.PlacePlayer(Team.HOME), 400f, 400f)
        c.placeAt(Tool.PlacePlayer(Team.HOME), 500f, 400f)
        assertEquals(2, c.graphic.players.size)
        assertTrue(c.selection.isEmpty())
        assertEquals(2, c.undoDepth)
        c.undo()
        assertEquals(1, c.graphic.players.size)
        c.redo()
        assertEquals(2, c.graphic.players.size)
    }

    @Test
    fun aWholeDragIsASingleUndoStep() {
        val c = controller()
        c.placeAt(Tool.PlacePlayer(Team.HOME), 400f, 400f)
        val id = c.graphic.players.single().id
        val before = c.undoDepth
        c.beginGesture()
        for (i in 1..30) c.preview(GraphicOps.move(c.gestureBase(), setOf(id), i * 5f, 0f))
        c.endGesture()
        assertEquals(before + 1, c.undoDepth)
        assertEquals(550f, c.graphic.players.single().x, 0.001f)
        c.undo()
        assertEquals(400f, c.graphic.players.single().x, 0.001f)
    }

    @Test
    fun cancelledGestureLeavesNoTrace() {
        val c = controller()
        c.placeAt(Tool.PlacePlayer(Team.AWAY), 100f, 100f)
        val depth = c.undoDepth
        c.beginGesture()
        c.preview(GraphicOps.move(c.gestureBase(), setOf(c.graphic.players.single().id), 300f, 300f))
        c.cancelGesture()
        assertEquals(100f, c.graphic.players.single().x, 0.001f)
        assertEquals(depth, c.undoDepth)
    }

    @Test
    fun clearPitchIsUndoable_andDeleteSelectionRemovesEverythingSelected() {
        val c = controller()
        c.placeAt(Tool.PlacePlayer(Team.HOME), 200f, 200f)
        c.placeAt(Tool.PlaceEquipment(EquipmentType.CONE), 300f, 300f)
        c.addLine(LineStyle.DASHED_RUN, 100f, 100f, 400f, 100f)
        c.addZone(ZoneShape.ELLIPSE, 500f, 500f, 700f, 650f)
        c.clearSelection()
        c.select(c.graphic.players.map { it.id }.toSet() + c.graphic.lines.map { it.id })
        c.deleteSelection()
        assertTrue(c.graphic.players.isEmpty() && c.graphic.lines.isEmpty())
        assertEquals(1, c.graphic.equipment.size)
        c.undo()
        assertEquals(1, c.graphic.players.size)
        c.clearPitch()
        assertTrue(c.graphic.isEmpty)
        c.undo()
        assertFalse(c.graphic.isEmpty)
    }

    @Test
    fun placingABallNextToAPlayerAttachesIt() {
        val c = controller()
        c.placeAt(Tool.PlacePlayer(Team.HOME), 500f, 500f)
        c.placeAt(Tool.PlaceEquipment(EquipmentType.BALL), 515f, 505f)
        assertEquals(c.graphic.players.single().id, c.graphic.equipment.single().attachedToPlayerId)
        c.placeAt(Tool.PlaceEquipment(EquipmentType.BALL), 900f, 900f)
        assertEquals(null, c.graphic.equipment.last().attachedToPlayerId)
    }

    @Test
    fun historyKeepsAtLeast50AndAtMost100Steps() {
        val c = controller()
        repeat(150) { c.placeAt(Tool.PlaceEquipment(EquipmentType.DISC_MARKER), (it % 90) * 10f, 100f) }
        assertEquals(EditorController.MAX_HISTORY, c.undoDepth)
        assertTrue(c.undoDepth >= 50)
        repeat(60) { c.undo() }
        assertEquals(90, c.graphic.equipment.size)
    }

    @Test
    fun newLinesGetAutoNumberedWhenEnabled() {
        val c = controller()
        c.autoNumberLines = true
        c.addLine(LineStyle.SOLID_PASS, 0f, 0f, 100f, 0f)
        c.addLine(LineStyle.SOLID_PASS, 0f, 50f, 100f, 50f)
        assertEquals(listOf(1, 2), c.graphic.lines.map { it.sequenceNumber })
    }

    @Test
    fun offlineParserBuildsValidGeometryInBothOrientations() {
        for (horizontal in listOf(false, true)) {
            val base = Graphic.blank(PitchPreset.HALF_PITCH, horizontal)
            val rondo = ExerciseLibrary.parseOfflineSpatialPrompt("4v2 rondo in a 15x15 yard square", base)
            assertEquals(4, rondo.players.count { it.team == Team.HOME })
            assertEquals(2, rondo.players.count { it.team == Team.AWAY })
            assertEquals(4, rondo.equipment.count { it.type == EquipmentType.CONE })
            assertEquals(horizontal, rondo.isHorizontalPitch)
            assertTrue(rondo.zones.single().isLocked)
            val build = ExerciseLibrary.parseOfflineSpatialPrompt("8v6 half-pitch build-out", base)
            assertEquals(8, build.players.count { it.team == Team.HOME || it.team == Team.GOALKEEPER })
            assertEquals(6, build.players.count { it.team == Team.AWAY })
            for (g in listOf(rondo, build)) {
                assertTrue(g.players.all { it.x in 0f..1000f && it.y in 0f..1000f })
                assertEquals(emptyList<String>(), Codec.validate(OpenPitchFile.of(Exercise(graphic = g))))
                val ex = Exercise(id = "x", graphic = g)
                assertEquals(ex, Codec.decodeExercise(Codec.encode(ex)))
            }
        }
    }

    @Test
    fun tidyKeepsAttachedBallsWithTheirPlayers() {
        var g = Graphic.blank(PitchPreset.BLANK_GRASS)
        val (g1, pid) = GraphicOps.addPlayer(g, Team.HOME, 413f, 207f)
        val (g2, bid) = GraphicOps.addEquipment(g1, EquipmentType.BALL, 430f, 220f)
        g = GraphicOps.settleBall(g2, bid, 60f, 17f, 13f)
        val tidy = LayoutTidier.tidyGraphic(g)
        val p = tidy.players.single(); val b = tidy.equipment.single()
        assertEquals(p.id, b.attachedToPlayerId)
        assertEquals(17f, b.x - p.x, 0.001f); assertEquals(13f, b.y - p.y, 0.001f)
        assertEquals(pid, p.id)
    }
}
