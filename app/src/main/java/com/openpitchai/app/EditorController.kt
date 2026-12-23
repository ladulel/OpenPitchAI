package com.openpitchai.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

sealed interface Tool {
    data object Select : Tool
    data object Eraser : Tool
    data class PlacePlayer(val team: Team) : Tool
    data class PlaceEquipment(val type: EquipmentType) : Tool
    /** [plain] = the "Line" tool: a straight line with no arrowhead (stored as SOLID_PASS or DASHED_RUN with hasArrow = false). */
    data class DrawLine(val style: LineStyle, val plain: Boolean = false) : Tool
    data class DrawZone(val shape: ZoneShape) : Tool
    data object AddLabel : Tool
}

/** [guideDeg] is set while the end is snapped to the pitch's axes or a diagonal (0 until 180); the canvas draws a faint guide. */
data class LinePreview(
    val style: LineStyle, val sx: Float, val sy: Float, val ex: Float, val ey: Float, val colorHex: String,
    val plain: Boolean = false, val guideDeg: Float? = null
)
data class ZonePreview(val shape: ZoneShape, val x0: Float, val y0: Float, val x1: Float, val y1: Float)
data class GhostPreview(val tool: Tool, val x: Float, val y: Float, val colorHex: String? = null, val rotation: Float = 0f)
data class ConeBoxPreview(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val colorHex: String?)

/** Long-press menu anchor: screen position for the UI and the world point where a chosen item lands. */
data class RadialMenu(val screenX: Float, val screenY: Float, val worldX: Float, val worldY: Float)

/**
 * Owns everything the canvas edits: the graphic, selection, active tool, camera, and the undo/redo
 * history. Gestures call [beginGesture] / [preview] / [endGesture] so that a whole drag is a single
 * undo step; all other edits go through [commit].
 */
@Stable
class EditorController(initial: Graphic, night: Boolean = false, startTool: Tool = Tool.Select) {
    var graphic by mutableStateOf(initial); private set
    var selection by mutableStateOf<Set<String>>(emptySet()); private set
    var tool by mutableStateOf(startTool)
    var multiSelect by mutableStateOf(false)
    var autoNumberLines by mutableStateOf(false)
    var night by mutableStateOf(night)
    var iconStyle by mutableStateOf(PlayerIconStyle.TACTICAL_PAWN)
    /** App "Item size" multiplier (display only). Hit areas keep their 48dp floor whatever this is. */
    var itemScale by mutableStateOf(DesignTokens.Item.SIZE_MEDIUM)

    // Camera (zoom 1..4, centre in world units) and viewport (px).
    var zoom by mutableFloatStateOf(1f); private set
    var centerX by mutableFloatStateOf(500f); private set
    var centerY by mutableFloatStateOf(500f); private set
    var viewW by mutableFloatStateOf(0f); private set
    var viewH by mutableFloatStateOf(0f); private set
    var density = 1f; private set

    // Transient interaction visuals.
    var dragging by mutableStateOf(false)
    var overDelete by mutableStateOf(false)
    var dropPoint by mutableStateOf<Pt?>(null)
    var lasso by mutableStateOf<Bounds?>(null)
    var linePreview by mutableStateOf<LinePreview?>(null)
    var zonePreview by mutableStateOf<ZonePreview?>(null)
    var ghost by mutableStateOf<GhostPreview?>(null)
    /** A Co-Coach suggestion previewed over the pitch; while set, the pitch shows it and editing is paused. */
    var ghostDiff by mutableStateOf<GhostDiff?>(null); private set
    var snapTarget by mutableStateOf<String?>(null)
    var radial by mutableStateOf<RadialMenu?>(null)
    var coneBox by mutableStateOf<ConeBoxPreview?>(null)
    /** Items the eraser has swept over in the current gesture; deleted together on lift. */
    var eraseMarks by mutableStateOf<Set<String>>(emptySet())
    /** Bumped on every placement so the UI can fire a haptic tick. */
    var placeTick by mutableIntStateOf(0); private set

    /** Trash pill bounds in canvas px (set by the UI while it is visible). */
    var trashLeft = 0f; var trashTop = 0f; var trashRight = 0f; var trashBottom = 0f

    private val undoStack = ArrayDeque<Graphic>()
    private val redoStack = ArrayDeque<Graphic>()
    var undoDepth by mutableIntStateOf(0); private set
    var redoDepth by mutableIntStateOf(0); private set
    private var gestureBase: Graphic? = null

    /** Sticky line colours: one per style, plus one shared by the plain Line tool (key "plain"). */
    private val lineColors = HashMap<String, String>()
    private fun colorKey(l: Line) = if (l.isPlain()) PLAIN_KEY else l.style.name
    private val equipColors = HashMap<EquipmentType, String>()

    // ---- camera ----

    private var cachedLayout: PitchLayout? = null
    fun layout(): PitchLayout {
        val g = ghostDiff?.graphic ?: graphic
        val c = cachedLayout
        if (c != null && c.spec.preset == g.pitch && c.horizontal == g.isHorizontalPitch && c.upy == minOf(g.unitsPerYard, c.spec.fitUnitsPerYard)) return c
        return PitchLayout.of(g).also { cachedLayout = it }
    }

    /** Screen strips covered by bars or pills, kept clear of the pitch at zoom 1. */
    var fitInsets by mutableStateOf(FitInsets.NONE)

    /** Screen strips covered by floating chrome only (no tray reserve): where the scale bar, Fit chip and trash sit clear of. */
    var chromeInsets by mutableStateOf(FitInsets.NONE)

    /** Bumped on each tap on empty grass with the Move tool; the editor uses it to show the selection hint. */
    var emptyTaps by mutableIntStateOf(0)

    fun transform(): ViewTransform = ViewTransform.build(layout(), viewW, viewH, zoom, centerX, centerY, fitInsets)
    fun sizing(tr: ViewTransform = transform()) = Sizing(tr, density, layout().upy, itemScale)

    fun setViewport(w: Float, h: Float, density: Float) {
        viewW = w; viewH = h; this.density = density
    }

    fun setCamera(zoom: Float, cx: Float, cy: Float) {
        val tr = ViewTransform.build(layout(), viewW, viewH, zoom, cx, cy, fitInsets)
        this.zoom = tr.zoom; centerX = tr.cx; centerY = tr.cy
    }

    fun resetCamera() = setCamera(1f, 500f, 500f)

    // ---- selection ----

    fun select(ids: Set<String>) { selection = ids }
    fun clearSelection() { if (selection.isNotEmpty()) selection = emptySet() }
    fun toggleInSelection(id: String) { selection = if (id in selection) selection - id else selection + id }

    // ---- history ----

    val canUndo get() = undoDepth > 0
    val canRedo get() = redoDepth > 0

    private fun pushUndo(g: Graphic) {
        undoStack.addLast(g)
        while (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        redoStack.clear()
        syncDepths()
    }

    private fun syncDepths() { undoDepth = undoStack.size; redoDepth = redoStack.size }

    /** Applies a finished edit as one undo step. Selection defaults to the surviving part of the old one. */
    fun commit(new: Graphic, selectAfter: Set<String>? = null) {
        if (new == graphic) {
            if (selectAfter != null) selection = selectAfter
            return
        }
        pushUndo(graphic)
        graphic = new
        selection = GraphicOps.existingIds(new, selectAfter ?: selection)
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(graphic)
        graphic = prev
        selection = GraphicOps.existingIds(prev, selection)
        syncDepths()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(graphic)
        graphic = next
        selection = GraphicOps.existingIds(next, selection)
        syncDepths()
    }

    // ---- gesture-scoped edits (one undo step per gesture) ----

    fun beginGesture() { gestureBase = graphic }
    fun gestureBase(): Graphic = gestureBase ?: graphic
    fun preview(g: Graphic) { graphic = g }

    fun endGesture(selectAfter: Set<String>? = null) {
        val base = gestureBase
        gestureBase = null
        if (base != null && base != graphic) pushUndo(base)
        if (selectAfter != null) selection = GraphicOps.existingIds(graphic, selectAfter)
        else selection = GraphicOps.existingIds(graphic, selection)
    }

    fun cancelGesture() {
        gestureBase?.let { graphic = it }
        gestureBase = null
    }

    fun resetTransients() {
        dragging = false; overDelete = false; dropPoint = null; lasso = null
        linePreview = null; zonePreview = null; ghost = null; snapTarget = null; coneBox = null; eraseMarks = emptySet()
    }

    // ---- placement ----

    fun lineColorFor(style: LineStyle, plain: Boolean = false): String =
        lineColors[if (plain) PLAIN_KEY else style.name] ?: Palette.lineDefault(style, plain)
    fun equipColorFor(type: EquipmentType): String? = equipColors[type]
    fun setEquipColor(type: EquipmentType, hex: String) { equipColors[type] = hex }

    /** Rotation a newly placed item gets: goals open towards the middle of the pitch. */
    fun placementRotation(type: EquipmentType, wx: Float, wy: Float): Float =
        if (type == EquipmentType.GOAL_FULL || type == EquipmentType.GOAL_MINI) GraphicOps.goalRotationFor(graphic.isHorizontalPitch, wx, wy) else 0f

    /** Places the tool's item at a world point and selects it; returns its id or null if the tool does not place on tap. */
    fun placeAt(t: Tool, wx: Float, wy: Float): String? {
        val (g, id) = when (t) {
            is Tool.PlacePlayer -> GraphicOps.addPlayer(graphic, t.team, wx, wy)
            is Tool.PlaceEquipment -> GraphicOps.addEquipment(graphic, t.type, wx, wy, equipColors[t.type], placementRotation(t.type, wx, wy)).let { (g, id) ->
                if (t.type == EquipmentType.BALL) settleBall(g, id) to id else g to id
            }
            else -> return null
        }
        commit(g, emptySet())   // placing is a rapid-fire action; selecting each new item would pop the action bar over the pitch
        placeTick++
        return id
    }

    fun addConeBox(x0: Float, y0: Float, x1: Float, y1: Float) {
        commit(GraphicOps.addConeBox(graphic, x0, y0, x1, y1, equipColors[EquipmentType.CONE]).first, emptySet())
        placeTick++
    }

    /** Deletes everything the eraser swept over as one undo step. */
    fun commitErase() {
        val ids = eraseMarks
        eraseMarks = emptySet()
        if (ids.isNotEmpty()) commit(GraphicOps.delete(graphic, ids), emptySet())
    }

    fun placeLabel(wx: Float, wy: Float, text: String) {
        val (g, id) = GraphicOps.addLabel(graphic, wx, wy, text)
        commit(g, setOf(id))
    }

    fun addLine(style: LineStyle, sx: Float, sy: Float, ex: Float, ey: Float, plain: Boolean = false) {
        val (g, id) = GraphicOps.addLine(graphic, style, sx, sy, ex, ey, lineColorFor(style, plain), autoNumberLines, hasArrow = !plain)
        commit(g, setOf(id))
    }

    fun addZone(shape: ZoneShape, x0: Float, y0: Float, x1: Float, y1: Float) {
        val (g, id) = GraphicOps.addZone(graphic, shape, x0, y0, x1, y1, "#FFFFFF")
        commit(g, setOf(id))
    }

    /** Snaps a released ball onto a nearby player's feet (or detaches it if there is none). */
    fun settleBall(g: Graphic, ballId: String): Graphic {
        val s = sizing()
        val r = (s.playerR(1f) + s.ballR(1f) + 8f * density) / s.tr.k
        return GraphicOps.settleBall(g, ballId, r, s.playerR(1f) * 0.85f / s.tr.k, s.playerR(1f) * 0.6f / s.tr.k)
    }

    // ---- selection actions ----

    fun deleteSelection() { if (selection.isNotEmpty()) commit(GraphicOps.delete(graphic, selection), emptySet()) }

    fun deleteIds(ids: Set<String>) = commit(GraphicOps.delete(graphic, ids), emptySet())

    fun duplicateSelection() {
        val (g, ids) = GraphicOps.duplicate(graphic, selection)
        commit(g, ids)
    }

    fun rotateSelection(deg: Float) = commit(GraphicOps.rotate(graphic, selection, deg))
    fun scaleSelection(factor: Float) = commit(GraphicOps.scale(graphic, selection, factor))

    fun recolorSelection(hex: String) {
        graphic.lines.filter { it.id in selection }.forEach { lineColors[colorKey(it)] = hex }
        graphic.equipment.filter { it.id in selection }.forEach { equipColors[it.type] = hex }
        commit(GraphicOps.setColor(graphic, selection, hex))
    }

    fun cycleLineStyle() { selection.singleOrNull()?.let { commit(GraphicOps.cycleLineStyle(graphic, it)) } }
    fun toggleArrow() = commit(GraphicOps.toggleArrow(graphic, selection))
    fun toggleSequence() = commit(GraphicOps.toggleSequence(graphic, selection))
    fun toggleLock() = commit(GraphicOps.toggleLock(graphic, selection))
    fun zoneToFront() { selection.singleOrNull()?.let { commit(GraphicOps.zoneToFront(graphic, it)) } }
    fun zoneToBack() { selection.singleOrNull()?.let { commit(GraphicOps.zoneToBack(graphic, it)) } }
    fun linkSelection() = commit(GraphicOps.linkUnit(graphic, selection))
    fun unlinkSelection() = commit(GraphicOps.unlink(graphic, selection))
    fun toggleCoverShadow() = commit(GraphicOps.togglePlayerFlag(graphic, selection, coverShadow = true))
    fun toggleGkArc() = commit(GraphicOps.togglePlayerFlag(graphic, selection, coverShadow = false))
    fun setTeam(team: Team) = commit(GraphicOps.setTeam(graphic, selection, team))
    fun setLabelText(id: String, text: String) = commit(GraphicOps.setLabelText(graphic, id, text))
    fun setPlayerLabel(id: String, label: String) = commit(GraphicOps.setPlayerLabel(graphic, id, label))
    fun setZoneShape(shape: ZoneShape) = commit(GraphicOps.setZoneShape(graphic, selection, shape))
    fun setLineStyle(style: LineStyle) {
        graphic.lines.filter { it.id in selection }.forEach { lineColors.remove(colorKey(it)) }
        commit(GraphicOps.setLineStyle(graphic, selection, style))
    }
    fun flipSelection() = commit(GraphicOps.rotate(graphic, selection, 180f))

    // ---- whole-pitch actions ----

    fun clearPitch() {
        commit(GraphicOps.clear(graphic), emptySet())
    }

    fun mirrorX() = commit(GraphicOps.mirrorX(graphic))
    fun mirrorY() = commit(GraphicOps.mirrorY(graphic))
    fun rotatePitch() { commit(GraphicOps.togglePitchOrientation(graphic)); resetCamera() }
    /** Explicit orientation (true = goals left and right). Items turn with the pitch; no-op if already set. */
    fun setHorizontal(horizontal: Boolean) { orientationChosen = true; autoOrient = false; if (graphic.isHorizontalPitch != horizontal) rotatePitch() }

    /**
     * While true (a fresh, empty pitch the coach has not turned by hand) the pitch takes whichever orientation
     * shows it larger in the current view. An explicit Horizontal / Vertical choice switches this off for good.
     */
    var autoOrient by mutableStateOf(false)
    /** The coach picked Horizontal / Vertical by hand in this editor. */
    var orientationChosen = false; private set

    /** True when goals-left/right gives the bigger on-screen pitch for [g]'s preset in the current view. */
    fun bestHorizontal(g: Graphic = graphic): Boolean {
        if (viewW <= 0f || viewH <= 0f) return g.isHorizontalPitch
        fun scale(h: Boolean) = ViewTransform.build(PitchLayout.of(g.copy(isHorizontalPitch = h)), viewW, viewH, 1f, 500f, 500f, fitInsets).k
        val kh = scale(true); val kv = scale(false)
        // Keep the current orientation unless the other one is clearly (2 %) bigger, so it never flickers.
        val h = 1f + DesignTokens.Gestures.AUTO_ORIENT_HYSTERESIS
        return if (g.isHorizontalPitch) kh * h >= kv else kh > kv * h
    }

    /** Applies [bestHorizontal] to an empty, auto-oriented pitch without adding an undo step. */
    fun autoOrientNow() {
        if (!autoOrient || !graphic.isEmpty || viewW <= 0f) return
        val h = bestHorizontal()
        if (h != graphic.isHorizontalPitch) { graphic = graphic.copy(isHorizontalPitch = h); resetCamera() }
    }
    /**
     * Switches preset as one undo step, keeping real-world sizes ([GraphicOps.switchPreset]).
     * Returns how many items ended up off the new pitch (0 = all on it), for the "Fit them / Undo" notice.
     */
    fun setPreset(p: PitchPreset): Int {
        if (p == graphic.pitch) return 0
        var g = GraphicOps.switchPreset(graphic, p)
        // Nothing to disturb on an empty pitch, so turn it to best fill the screen.
        if (graphic.isEmpty && autoOrient && viewW > 0f) g = g.copy(isHorizontalPitch = bestHorizontal(g))
        commit(g)
        resetCamera()
        return GraphicOps.offPitchCount(g)
    }
    /** Scales the drill down into the pitch, keeping proportions (one undo step). */
    fun fitIntoPitch() { val g = GraphicOps.fitIntoPitch(graphic); if (g != graphic) commit(g) }

    /** Area gain of turning the pitch in the current view (see [TurnToFit]). */
    fun turnGain(): Float = TurnToFit.gain(graphic, viewW, viewH, fitInsets)
    /** "Turn to fit": the same as picking the other orientation in the Pitch sheet (one undo step, an explicit choice). */
    fun turnToFit() = setHorizontal(!graphic.isHorizontalPitch)
    fun toggleChannels() = commit(graphic.copy(showVerticalChannels = !graphic.showVerticalChannels))
    fun toggleThirds() = commit(graphic.copy(showFieldThirds = !graphic.showFieldThirds))
    fun setUnit(u: MeasurementUnit) = commit(graphic.copy(displayUnit = u))
    fun setKit(team: Team, hex: String) = commit(GraphicOps.setKit(graphic, team, hex))
    /** One-tap Tidy as one undo step; the report says what changed (or that nothing needed to). */
    fun tidy(): TidyReport = LayoutTidier.tidy(graphic).also { if (it.changed) commit(it.graphic) }

    // ---- Co-Coach suggestions ----

    fun showDiff(proposal: Exercise, outcome: AgentOutcome) {
        resetTransients(); clearSelection()
        ghostDiff = GhostDiff.of(graphic, proposal, outcome)
        resetCamera()
    }

    /** Applies the suggestion as a single undo step and returns it. */
    fun acceptDiff(): GhostDiff? {
        val d = ghostDiff ?: return null
        ghostDiff = null
        commit(d.graphic, d.added.filter { id -> d.graphic.players.any { it.id == id } }.toSet().takeIf { it.size in 1..6 } ?: emptySet())
        resetCamera()
        return d
    }

    fun rejectDiff(): GhostDiff? {
        val d = ghostDiff ?: return null
        ghostDiff = null
        resetCamera()
        return d
    }
    fun replaceGraphic(g: Graphic) { commit(g, emptySet()); resetCamera() }

    companion object {
        const val MAX_HISTORY = 100
        private const val PLAIN_KEY = "plain"
    }
}


/**
 * "Turn to fit": a drawn drill keeps the orientation the coach gave it, so in some views (a tall half pitch on a
 * landscape phone) the other orientation would show it much bigger. The chip is offered only then, never on an
 * empty pitch (those turn by themselves) and never once dismissed for that exercise.
 */
object TurnToFit {
    /** On-screen pitch area in the other orientation divided by the current one (1 = no gain). */
    fun gain(g: Graphic, viewW: Float, viewH: Float, insets: FitInsets = FitInsets.NONE): Float {
        if (viewW <= 0f || viewH <= 0f) return 1f
        fun k(h: Boolean) = ViewTransform.build(PitchLayout.of(g.copy(isHorizontalPitch = h)), viewW, viewH, 1f, 500f, 500f, insets).k
        val now = k(g.isHorizontalPitch); val other = k(!g.isHorizontalPitch)
        return if (now <= 0f) 1f else (other / now) * (other / now)
    }

    fun shouldOffer(g: Graphic, viewW: Float, viewH: Float, insets: FitInsets, dismissed: Boolean, previewing: Boolean): Boolean =
        !g.isEmpty && !dismissed && !previewing && gain(g, viewW, viewH, insets) >= DesignTokens.Gestures.TURN_TO_FIT_MIN_AREA_GAIN
}
