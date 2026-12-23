package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic added in the canvas rebuild: units, cone box, goal facing, eraser, labels, default orientation. */
class EditorFeaturesTest {

    private val blank = Graphic(pitch = PitchPreset.BLANK_GRASS)
    private fun controller() = EditorController(Graphic.blank(PitchPreset.BLANK_GRASS)).also { it.setViewport(1000f, 1000f, 2f) }

    @Test
    fun expandUnitsPullsInEveryLinkedTeammate_butNotOthers() {
        var g = blank
        val ids = (0 until 5).map { i -> GraphicOps.addPlayer(g, Team.HOME, 100f + i * 100f, 500f).also { g = it.first }.second }
        g = GraphicOps.linkUnit(g, ids.take(4).toSet())
        assertEquals(ids.take(4).toSet(), GraphicOps.expandUnits(g, setOf(ids[1])))
        assertEquals(setOf(ids[4]), GraphicOps.expandUnits(g, setOf(ids[4])))
        assertEquals(emptySet<String>(), GraphicOps.expandUnits(g, emptySet()))
    }

    @Test
    fun draggingOnePlayerOfALinkedUnitMovesTheWholeUnit() {
        var g = blank
        val ids = (0 until 4).map { i -> GraphicOps.addPlayer(g, Team.HOME, 200f + i * 100f, 600f).also { g = it.first }.second }
        g = GraphicOps.linkUnit(g, ids.toSet())
        val moved = GraphicOps.move(g, GraphicOps.expandUnits(g, setOf(ids[0])), 0f, -100f)
        assertTrue(moved.players.all { it.y == 500f })
        // Spacing inside the unit is untouched.
        assertEquals(listOf(200f, 300f, 400f, 500f), moved.players.map { it.x })
    }

    @Test
    fun coneBoxDropsFourCornerConesInTheStickyColour() {
        val (g, ids) = GraphicOps.addConeBox(blank, 300f, 200f, 700f, 450f, "#2563EB")
        assertEquals(4, ids.size)
        val cones = g.equipment.filter { it.id in ids }
        assertTrue(cones.all { it.type == EquipmentType.CONE && it.colorHex == "#2563EB" })
        assertEquals(setOf(300f to 200f, 700f to 200f, 700f to 450f, 300f to 450f), cones.map { it.x to it.y }.toSet())
    }

    @Test
    fun coneBoxIsOneUndoStep() {
        val c = controller()
        c.addConeBox(100f, 100f, 400f, 400f)
        assertEquals(4, c.graphic.equipment.size)
        c.undo()
        assertEquals(0, c.graphic.equipment.size)
    }

    @Test
    fun goalsOpenTowardsTheMiddleOfThePitch() {
        assertEquals(0f, GraphicOps.goalRotationFor(horizontal = false, x = 500f, y = 100f), 0f)
        assertEquals(180f, GraphicOps.goalRotationFor(horizontal = false, x = 500f, y = 900f), 0f)
        assertEquals(-90f, GraphicOps.goalRotationFor(horizontal = true, x = 100f, y = 500f), 0f)
        assertEquals(90f, GraphicOps.goalRotationFor(horizontal = true, x = 900f, y = 500f), 0f)
    }

    @Test
    fun placingAGoalUsesThePlacementRotation_otherGearStaysUnrotated() {
        val c = controller()
        val goal = c.placeAt(Tool.PlaceEquipment(EquipmentType.GOAL_MINI), 500f, 900f)!!
        val cone = c.placeAt(Tool.PlaceEquipment(EquipmentType.CONE), 500f, 900f)!!
        val expected = GraphicOps.goalRotationFor(c.graphic.isHorizontalPitch, 500f, 900f)
        assertEquals(expected, c.graphic.equipment.first { it.id == goal }.rotation, 0f)
        assertEquals(0f, c.graphic.equipment.first { it.id == cone }.rotation, 0f)
    }

    @Test
    fun stickyConeColourAppliesToNewCones() {
        val c = controller()
        c.setEquipColor(EquipmentType.CONE, "#DC2626")
        val id = c.placeAt(Tool.PlaceEquipment(EquipmentType.CONE), 300f, 300f)!!
        assertEquals("#DC2626", c.graphic.equipment.first { it.id == id }.colorHex)
    }

    @Test
    fun eraserSweepDeletesEverythingMarkedAsOneUndoStep() {
        val c = controller()
        c.placeAt(Tool.PlacePlayer(Team.HOME), 200f, 200f)
        c.placeAt(Tool.PlacePlayer(Team.AWAY), 300f, 200f)
        c.placeAt(Tool.PlaceEquipment(EquipmentType.CONE), 400f, 200f)
        val depth = c.undoDepth
        c.eraseMarks = c.graphic.players.map { it.id }.toSet()
        c.commitErase()
        assertEquals(0, c.graphic.players.size)
        assertEquals(1, c.graphic.equipment.size)
        assertTrue(c.eraseMarks.isEmpty())
        assertEquals(depth + 1, c.undoDepth)
        c.undo()
        assertEquals(2, c.graphic.players.size)
    }

    @Test
    fun emptyEraseIsNotAnUndoStep() {
        val c = controller()
        val depth = c.undoDepth
        c.commitErase()
        assertEquals(depth, c.undoDepth)
    }

    @Test
    fun playerLabelIsTrimmedAndCapped() {
        val (g0, id) = GraphicOps.addPlayer(blank, Team.HOME, 500f, 500f)
        assertEquals("CB", GraphicOps.setPlayerLabel(g0, id, "  CB ").players.single().label)
        assertEquals(12, GraphicOps.setPlayerLabel(g0, id, "a".repeat(40)).players.single().label.length)
    }

    @Test
    fun zoneShapeChangesOnlySelectedZones() {
        var g = GraphicOps.addZone(blank, ZoneShape.RECTANGLE, 100f, 100f, 300f, 300f).first
        g = GraphicOps.addZone(g, ZoneShape.RECTANGLE, 500f, 500f, 700f, 700f).first
        val first = g.zones[0].id
        val changed = GraphicOps.setZoneShape(g, setOf(first), ZoneShape.ELLIPSE)
        assertEquals(ZoneShape.ELLIPSE, changed.zones[0].shape)
        assertEquals(ZoneShape.RECTANGLE, changed.zones[1].shape)
    }

    @Test
    fun portraitPhonesDefaultToGoalAtTheTop() {
        PitchPreset.entries.forEach { p -> assertFalse(defaultHorizontal(portraitScreen = true, spec = PitchSpecs.of(p))) }
    }

    @Test
    fun landscapeLaysTheLongSideAcross() {
        assertTrue(defaultHorizontal(portraitScreen = false, spec = PitchSpecs.of(PitchPreset.FULL_11V11)))
        val half = PitchSpecs.of(PitchPreset.HALF_PITCH)
        assertEquals(half.lengthYd > half.widthYd, defaultHorizontal(portraitScreen = false, spec = half))
    }

    @Test
    fun lineStyleChangeAppliesToSelectedLines() {
        val c = controller()
        c.addLine(LineStyle.SOLID_PASS, 100f, 100f, 400f, 400f)
        val id = c.graphic.lines.single().id
        c.select(setOf(id))
        c.setLineStyle(LineStyle.SNAKED_DRIBBLE)
        assertEquals(LineStyle.SNAKED_DRIBBLE, c.graphic.lines.single().style)
    }

    @Test
    fun twistAngleFollowsFingersAndSettlesOnlyNear45() {
        assertEquals(60f, twistAngle(60f), 0f)
        assertEquals(-33f, twistAngle(-33f), 0f)
        assertEquals(90f, twistAngle(91.5f), 0f)
        assertEquals(45f, twistAngle(43.2f), 0f)
        assertEquals(47.5f, twistAngle(47.5f), 0f)
    }

    @Test
    fun playerCountsUseSingularForOne() {
        assertEquals("1 player", playersLabel(1))
        assertEquals("2 players", playersLabel(2))
        assertEquals("0 players", playersLabel(0))
    }
}
