package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ghost Diff classification and the accept / reject contract on the controller. */
class GhostDiffTest {

    private fun rondo() = DrillParser.respond("5v2 rondo in a 15x15 yard square").proposal!!

    @Test
    fun addedMovedAndRemovedAreTellable() {
        val base = rondo().graphic
        val out = DrillParser.respond("add 2 defenders and narrow the grid by 5 yards", Exercise(graphic = base))
        val d = GhostDiff.of(base, out.proposal!!, out)
        assertEquals(2, d.added.size)                                   // two new defenders
        assertTrue(d.movedFrom.isNotEmpty())                            // the box narrowed: cones and attackers moved
        assertEquals(0, d.removedCount)
        assertTrue(d.summary().startsWith("2 added"))

        val fewer = DrillParser.respond("remove 1 defender", Exercise(graphic = base))
        val d2 = GhostDiff.of(base, fewer.proposal!!, fewer)
        assertEquals(1, d2.removed.players.size)
        assertTrue(d2.changed)

        val same = GhostDiff.of(base, Exercise(graphic = base), out)
        assertFalse(same.changed)
        assertEquals("No changes", same.summary())
    }

    @Test
    fun acceptIsOneUndoStepAndRejectChangesNothing() {
        val ctrl = EditorController(Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false))
        ctrl.setViewport(1080f, 1600f, 2.75f)
        val out = DrillParser.respond("5v2 rondo in a 15x15 yard square")
        ctrl.showDiff(out.proposal!!, out)
        assertEquals(PitchPreset.BLANK_GRASS, ctrl.layout().spec.preset)   // the preview shows the proposal's pitch
        assertTrue(ctrl.graphic.isEmpty)                                    // ...without touching the drill
        ctrl.rejectDiff()
        assertNull(ctrl.ghostDiff)
        assertTrue(ctrl.graphic.isEmpty)
        assertFalse(ctrl.canUndo)

        ctrl.showDiff(out.proposal!!, out)
        ctrl.acceptDiff()
        assertEquals(7, ctrl.graphic.players.size)
        assertEquals(1, ctrl.undoDepth)
        ctrl.undo()
        assertTrue(ctrl.graphic.isEmpty)
    }

    @Test
    fun tidyReportsAndSkipsUndoWhenNothingChanged() {
        val ctrl = EditorController(LayoutTidier.tidyGraphic(rondo().graphic))
        val r = ctrl.tidy()
        assertFalse(r.changed)
        assertFalse(ctrl.canUndo)
    }

    @Test
    fun acceptedSuggestionsOnlyFillEmptyDetails() {
        val mine = Exercise(title = "Tuesday rondo", graphic = Graphic.blank())
        val merged = fillEmptyDetails(mine, rondo())
        assertEquals("Tuesday rondo", merged.title)
        assertEquals(12, merged.durationMinutes)
        assertTrue(merged.coachingPoints.isNotEmpty())
    }
}
