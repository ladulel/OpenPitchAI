package com.openpitchai.app

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Haptic { TICK, CONFIRM, HEAVY }

class GestureHooks(
    val onRequestLabel: (worldX: Float, worldY: Float) -> Unit,
    val haptic: (Haptic) -> Unit,
    val onTouch: () -> Unit,
    val onDeleted: (count: Int) -> Unit
)

private class TapMemory { var time = 0L; var x = 0f; var y = 0f }

private enum class Mode {
    PENDING, DRAG_ITEMS, DRAG_LINE_HANDLE, DRAG_ZONE_CORNER, DRAW_LINE, DRAW_ZONE, LASSO, PLACE_DRAG, CONE_BOX, ERASE, TRANSFORM, SPENT
}

private enum class PinchLock { NONE, VIEW, ROTATE }

/** Long-press delay for the radial wheel (spec: 300 ms on grass). */
const val LONG_PRESS_MS = 300L

/**
 * The canvas' single gesture system. One pointerInput arbitrates tap / double-tap / long-press /
 * drag (item, handle, line, zone, cone box, lasso, eraser) / two-finger pinch-pan-twist, so detectors
 * never compete. Every drag is one undo step (see [EditorController.beginGesture]).
 */
fun Modifier.pitchGestures(ctrl: EditorController, hooks: GestureHooks): Modifier = pointerInput(ctrl) {
    val memory = TapMemory()
    val cfg = viewConfiguration
    awaitEachGesture {
        try {
            runGesture(ctrl, hooks, memory, cfg.touchSlop, LONG_PRESS_MS, cfg.doubleTapTimeoutMillis)
        } finally {
            ctrl.resetTransients()
            ctrl.dragging = false
        }
    }
}

private suspend fun AwaitPointerEventScope.runGesture(
    ctrl: EditorController, hooks: GestureHooks, memory: TapMemory,
    slop: Float, longPressMs: Long, doubleTapMs: Long
) {
    val down = awaitFirstDown(requireUnconsumed = false)
    hooks.onTouch()
    if (ctrl.radial != null) {           // a tap outside the long-press menu just dismisses it
        ctrl.radial = null
        drainUntilUp()
        return
    }

    val tr = ctrl.transform()
    val sizing = ctrl.sizing(tr)
    val start = down.position
    val startWx = tr.wx(start.x); val startWy = tr.wy(start.y)
    val lift = 26f * ctrl.density / tr.k       // finger-offset: dragged items ride above the fingertip
    val tool = ctrl.tool

    var mode = Mode.PENDING
    var lastUptime = down.uptimeMillis
    var pointerId = down.id
    var dragIds: Set<String> = emptySet()
    var primaryId: String? = null
    var handleHit: Hit? = null
    var wasOutside = false

    // Pinch/twist state.
    var prevC = Offset.Zero; var prevSpan = 0f; var prevAng = 0f; var havePrev = false
    var rotAccum = 0f; var zoomAccum = 0f; var panAccum = 0f
    var lock = PinchLock.NONE

    fun outside(p: Offset) = p.x < 0f || p.y < 0f || p.x > ctrl.viewW || p.y > ctrl.viewH ||
        (ctrl.trashRight > ctrl.trashLeft && p.x in ctrl.trashLeft..ctrl.trashRight && p.y in ctrl.trashTop..ctrl.trashBottom)

    fun cancelCurrent() {
        if (mode == Mode.DRAG_ITEMS || mode == Mode.DRAG_LINE_HANDLE || mode == Mode.DRAG_ZONE_CORNER ||
            (mode == Mode.TRANSFORM && lock == PinchLock.ROTATE)
        ) ctrl.cancelGesture()
        ctrl.resetTransients()
        ctrl.dragging = false
    }

    fun beginDrag() {
        val g = ctrl.graphic
        if (tool == Tool.Eraser) { mode = Mode.ERASE; return }
        val hit = HitTester.hit(g, ctrl.selection, sizing, start.x, start.y)
        // With a line tool, an endpoint usually sits on a player: dragging from it chains the next pass
        // (1 -> 2, then 2 -> 3) instead of moving the old line. The bend dot still bends.
        val chainFromEndpoint = tool is Tool.DrawLine && hit is LineHandleHit && hit.handle != LineHandle.CONTROL
        if (hit is LineHandleHit && !chainFromEndpoint) {
            handleHit = hit; ctrl.beginGesture(); ctrl.dragging = true; mode = Mode.DRAG_LINE_HANDLE; return
        }
        if (hit is ZoneCornerHit) {
            handleHit = hit; ctrl.beginGesture(); ctrl.dragging = true; mode = Mode.DRAG_ZONE_CORNER; return
        }
        when (tool) {
            is Tool.DrawLine -> mode = Mode.DRAW_LINE
            is Tool.DrawZone -> mode = Mode.DRAW_ZONE
            else -> if (hit is ItemHit) {
                if (hit.id !in ctrl.selection) ctrl.select(if (ctrl.multiSelect) ctrl.selection + hit.id else setOf(hit.id))
                // Dragging any member of a linked unit moves the whole unit.
                dragIds = GraphicOps.expandUnits(g, ctrl.selection); primaryId = hit.id
                ctrl.beginGesture(); ctrl.dragging = true; mode = Mode.DRAG_ITEMS
            } else mode = when (tool) {
                Tool.Select -> Mode.LASSO
                is Tool.PlaceEquipment -> if (tool.type == EquipmentType.CONE) Mode.CONE_BOX else Mode.PLACE_DRAG
                is Tool.PlacePlayer -> Mode.PLACE_DRAG
                else -> Mode.SPENT
            }
        }
    }

    // Angle snap for every line tool (see [LineSnap]). Never when either end is on a player or piece of kit:
    // a pass has to land on its team-mate and a gate line on its cones, so a deliberate aim always wins.
    var lineSnapped = false
    fun lineEnd(wx: Float, wy: Float): LineSnap.Result? {
        val g = ctrl.graphic
        val reach = (sizing.playerR(1f) + 8f * ctrl.density) / tr.k
        fun onSomething(x: Float, y: Float) = GraphicOps.nearestPlayer(g, x, y, reach) != null ||
            g.equipment.any { hypot(it.x - x, it.y - y) <= reach }
        if (onSomething(startWx, startWy) || onSomething(wx, wy)) return null
        return LineSnap.snap(startWx, startWy, wx, wy)
    }

    fun updateDrag(p: Offset) {
        val wx = tr.wx(p.x); val wy = tr.wy(p.y)
        when (mode) {
            Mode.DRAG_ITEMS -> {
                val base = ctrl.gestureBase()
                val g = GraphicOps.move(base, dragIds, (p.x - start.x) / tr.k, (p.y - start.y) / tr.k - lift)
                ctrl.preview(g)
                ctrl.dropPoint = primaryId?.let { GraphicOps.anchorOf(g, it) }
                val out = outside(p)
                if (out && !wasOutside) hooks.haptic(Haptic.TICK)
                wasOutside = out
                ctrl.overDelete = out
                ctrl.snapTarget = null
                val ball = g.equipment.firstOrNull { it.id in dragIds && GraphicOps.isBall(it) }
                if (ball != null && dragIds.size == 1) {
                    val r = (sizing.playerR(1f) + sizing.ballR(1f) + 8f * ctrl.density) / tr.k
                    ctrl.snapTarget = GraphicOps.nearestPlayer(g, ball.x, ball.y, r)?.id
                }
            }
            Mode.DRAG_LINE_HANDLE -> (handleHit as? LineHandleHit)?.let { h ->
                ctrl.preview(GraphicOps.moveLineHandle(ctrl.gestureBase(), h.lineId, h.handle, wx, wy - lift))
                ctrl.dropPoint = pt(wx, wy - lift)
            }
            Mode.DRAG_ZONE_CORNER -> (handleHit as? ZoneCornerHit)?.let { h ->
                ctrl.preview(GraphicOps.resizeZone(ctrl.gestureBase(), h.zoneId, h.corner, wx, wy - lift))
                ctrl.dropPoint = pt(wx, wy - lift)
            }
            Mode.DRAW_LINE -> (tool as? Tool.DrawLine)?.let {
                val snap = lineEnd(wx, wy)
                if (snap != null && !lineSnapped) hooks.haptic(Haptic.TICK)
                lineSnapped = snap != null
                ctrl.linePreview = LinePreview(
                    it.style, startWx, startWy, snap?.x ?: wx, snap?.y ?: wy, ctrl.lineColorFor(it.style, it.plain),
                    plain = it.plain, guideDeg = snap?.axisDeg
                )
            }
            Mode.DRAW_ZONE -> (tool as? Tool.DrawZone)?.let { ctrl.zonePreview = ZonePreview(it.shape, startWx, startWy, wx, wy) }
            Mode.CONE_BOX -> ctrl.coneBox = ConeBoxPreview(startWx, startWy, wx, wy, ctrl.equipColorFor(EquipmentType.CONE))
            Mode.LASSO -> ctrl.lasso = Bounds(min(startWx, wx), min(startWy, wy), max(startWx, wx), max(startWy, wy))
            Mode.PLACE_DRAG -> {
                val gx = wx; val gy = wy - lift
                ctrl.ghost = when (tool) {
                    is Tool.PlaceEquipment -> GhostPreview(tool, gx, gy, ctrl.equipColorFor(tool.type), ctrl.placementRotation(tool.type, gx, gy))
                    else -> GhostPreview(tool, gx, gy)
                }
                ctrl.dropPoint = pt(gx, gy)
            }
            Mode.ERASE -> {
                val hit = HitTester.hit(ctrl.graphic, emptySet(), sizing, p.x, p.y, includeLockedZones = true)
                if (hit is ItemHit && hit.id !in ctrl.eraseMarks) {
                    ctrl.eraseMarks = ctrl.eraseMarks + hit.id
                    hooks.haptic(Haptic.TICK)
                }
            }
            else -> Unit
        }
    }

    fun finishDrag(p: Offset) {
        val wx = tr.wx(p.x); val wy = tr.wy(p.y)
        when (mode) {
            Mode.DRAG_ITEMS -> if (outside(p)) {
                ctrl.cancelGesture(); ctrl.deleteIds(dragIds); hooks.haptic(Haptic.HEAVY); hooks.onDeleted(dragIds.size)
            } else {
                var g = ctrl.graphic
                g.equipment.filter { it.id in dragIds && GraphicOps.isBall(it) }.forEach { g = ctrl.settleBall(g, it.id) }
                ctrl.preview(g); ctrl.endGesture()
            }
            Mode.DRAG_LINE_HANDLE, Mode.DRAG_ZONE_CORNER -> ctrl.endGesture()
            Mode.ERASE -> {
                val n = ctrl.eraseMarks.size
                ctrl.commitErase()
                if (n > 0) { hooks.haptic(Haptic.CONFIRM); hooks.onDeleted(n) }
            }
            Mode.DRAW_LINE -> (tool as? Tool.DrawLine)?.let {
                if (hypot(p.x - start.x, p.y - start.y) > 20f * ctrl.density) {
                    val end = lineEnd(wx, wy)
                    ctrl.addLine(it.style, startWx, startWy, end?.x ?: wx, end?.y ?: wy, it.plain); hooks.haptic(Haptic.TICK)
                }
            }
            Mode.DRAW_ZONE -> (tool as? Tool.DrawZone)?.let {
                if (abs(p.x - start.x) > 16f * ctrl.density && abs(p.y - start.y) > 16f * ctrl.density) { ctrl.addZone(it.shape, startWx, startWy, wx, wy); hooks.haptic(Haptic.TICK) }
            }
            Mode.CONE_BOX -> {
                if (abs(p.x - start.x) > 20f * ctrl.density || abs(p.y - start.y) > 20f * ctrl.density) {
                    // A thin drag still makes a box of two rows; a near-zero side collapses to a line of two cones.
                    if (abs(p.x - start.x) < 12f * ctrl.density || abs(p.y - start.y) < 12f * ctrl.density) {
                        ctrl.placeAt(tool, startWx, startWy); ctrl.placeAt(tool, wx, wy)
                    } else ctrl.addConeBox(startWx, startWy, wx, wy)
                    hooks.haptic(Haptic.CONFIRM)
                }
            }
            Mode.LASSO -> {
                val ids = GraphicOps.lassoSelect(ctrl.graphic, startWx, startWy, wx, wy)
                ctrl.select(if (ctrl.multiSelect) ctrl.selection + ids else ids)
                if (ids.isNotEmpty()) hooks.haptic(Haptic.TICK)
            }
            Mode.PLACE_DRAG -> if (!outside(p)) { ctrl.placeAt(tool, wx, wy - lift); hooks.haptic(Haptic.TICK) }
            else -> Unit
        }
    }

    fun handleTap(p: Offset, upTime: Long) {
        val g = ctrl.graphic
        val double = memory.time != 0L && upTime - memory.time <= doubleTapMs && hypot(p.x - memory.x, p.y - memory.y) < slop * 4f
        memory.time = if (double) 0L else upTime; memory.x = p.x; memory.y = p.y
        val wx = tr.wx(p.x); val wy = tr.wy(p.y)
        when (tool) {
            Tool.Eraser -> (HitTester.hit(g, emptySet(), sizing, p.x, p.y, includeLockedZones = true) as? ItemHit)
                ?.let { ctrl.deleteIds(setOf(it.id)); hooks.haptic(Haptic.CONFIRM); hooks.onDeleted(1) }
            Tool.Select -> {
                val hit = HitTester.hit(g, ctrl.selection, sizing, p.x, p.y, includeLockedZones = true)
                if (double) {
                    when {
                        hit is ItemHit && hit.kind == ElementKind.ZONE -> { ctrl.select(setOf(hit.id)); ctrl.toggleLock(); hooks.haptic(Haptic.CONFIRM) }
                        hit is ItemHit && hit.kind == ElementKind.LINE -> { ctrl.select(setOf(hit.id)); ctrl.cycleLineStyle(); hooks.haptic(Haptic.TICK) }
                        hit is LineHandleHit -> { ctrl.select(setOf(hit.lineId)); ctrl.cycleLineStyle(); hooks.haptic(Haptic.TICK) }
                        hit == null -> ctrl.resetCamera()
                    }
                } else when (hit) {
                    is ItemHit -> {
                        if (ctrl.multiSelect) ctrl.toggleInSelection(hit.id) else ctrl.select(setOf(hit.id))
                        hooks.haptic(Haptic.TICK)
                    }
                    null -> { ctrl.clearSelection(); ctrl.emptyTaps++ }
                    else -> Unit
                }
            }
            is Tool.PlacePlayer, is Tool.PlaceEquipment -> {
                val hit = HitTester.hit(g, ctrl.selection, sizing, p.x, p.y, strict = true)
                if (hit is ItemHit && hit.kind != ElementKind.ZONE && hit.kind != ElementKind.LINE) {
                    ctrl.select(setOf(hit.id)); hooks.haptic(Haptic.TICK)
                } else {
                    ctrl.clearSelection(); ctrl.placeAt(tool, wx, wy); hooks.haptic(Haptic.TICK)
                }
            }
            is Tool.DrawLine, is Tool.DrawZone -> {
                val hit = HitTester.hit(g, ctrl.selection, sizing, p.x, p.y, strict = true)
                if (hit is ItemHit) ctrl.select(setOf(hit.id)) else ctrl.clearSelection()
            }
            Tool.AddLabel -> {
                val hit = HitTester.hit(g, ctrl.selection, sizing, p.x, p.y, strict = true)
                if (hit is ItemHit && hit.kind == ElementKind.LABEL) ctrl.select(setOf(hit.id)) else hooks.onRequestLabel(wx, wy)
            }
        }
    }

    fun longPress() {
        if (tool == Tool.Eraser) return
        val hit = HitTester.hit(ctrl.graphic, ctrl.selection, sizing, start.x, start.y)
        if (hit is ItemHit) { ctrl.toggleInSelection(hit.id); hooks.haptic(Haptic.CONFIRM) }
        else if (hit == null) { ctrl.radial = RadialMenu(start.x, start.y, startWx, startWy); hooks.haptic(Haptic.CONFIRM) }
    }

    while (true) {
        val event = if (mode == Mode.PENDING) {
            val remaining = longPressMs - (lastUptime - down.uptimeMillis)
            withTimeoutOrNull(max(remaining, 1L)) { awaitPointerEvent() }
        } else awaitPointerEvent()

        if (event == null) {              // held still long enough
            mode = Mode.SPENT
            longPress()
            continue
        }
        val changes = event.changes
        lastUptime = changes.first().uptimeMillis
        val pressed = changes.filter { it.pressed }

        if (pressed.isEmpty()) {          // all fingers up
            val up = changes.firstOrNull { it.id == pointerId } ?: changes.first()
            when (mode) {
                Mode.PENDING -> handleTap(up.position, up.uptimeMillis)
                Mode.TRANSFORM -> if (lock == PinchLock.ROTATE) ctrl.endGesture()
                Mode.SPENT -> Unit
                else -> finishDrag(up.position)
            }
            changes.forEach { it.consume() }
            return
        }

        if (pressed.size >= 2 && mode != Mode.TRANSFORM) {
            cancelCurrent()
            mode = Mode.TRANSFORM
            havePrev = false
        }

        if (mode == Mode.TRANSFORM) {
            changes.forEach { it.consume() }
            if (pressed.size < 2) { havePrev = false; continue }
            val a = pressed[0].position; val b = pressed[1].position
            val c = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
            val span = max(hypot(b.x - a.x, b.y - a.y), 1f)
            val ang = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
            if (!havePrev) {
                prevC = c; prevSpan = span; prevAng = ang; havePrev = true
                continue
            }
            var dAng = ang - prevAng
            while (dAng > 180f) dAng -= 360f
            while (dAng < -180f) dAng += 360f
            rotAccum += dAng
            zoomAccum += ln(span / prevSpan)
            panAccum += hypot(c.x - prevC.x, c.y - prevC.y)

            if (lock == PinchLock.NONE) {
                if (abs(rotAccum) > DesignTokens.Gestures.TWIST_DEAD_ZONE_DEG && ctrl.selection.isNotEmpty() && abs(zoomAccum) < DesignTokens.Gestures.TWIST_MAX_SCALE_CHANGE) {
                    lock = PinchLock.ROTATE
                    dragIds = GraphicOps.expandUnits(ctrl.graphic, ctrl.selection); ctrl.beginGesture(); ctrl.dragging = true
                    hooks.haptic(Haptic.TICK)
                } else if (abs(zoomAccum) > 0.05f || panAccum > slop * 1.5f) {
                    lock = PinchLock.VIEW
                }
            }
            when (lock) {
                PinchLock.ROTATE -> {
                    // The 12° dead-zone only decides that this is a twist; once it is, the item follows the fingers
                    // exactly, measured from the start of the gesture (no lag), with a gentle pull onto 45° steps.
                    ctrl.preview(GraphicOps.rotate(ctrl.gestureBase(), dragIds, twistAngle(rotAccum)))
                }
                PinchLock.VIEW -> {
                    val cur = ctrl.transform()
                    val fitK = cur.k / cur.zoom
                    val worldX = cur.wx(prevC.x); val worldY = cur.wy(prevC.y)
                    val newZoom = (cur.zoom * span / prevSpan).coerceIn(ViewTransform.MIN_ZOOM, ViewTransform.MAX_ZOOM)
                    val kNew = fitK * newZoom
                    ctrl.setCamera(newZoom, worldX - (c.x - ctrl.viewW / 2f) / kNew, worldY - (c.y - ctrl.viewH / 2f) / kNew)
                }
                PinchLock.NONE -> Unit
            }
            prevC = c; prevSpan = span; prevAng = ang
            continue
        }

        val change: PointerInputChange = pressed.firstOrNull { it.id == pointerId } ?: pressed.first().also { pointerId = it.id }
        val p = change.position
        if (mode == Mode.PENDING && hypot(p.x - start.x, p.y - start.y) > slop) {
            beginDrag()
            if (mode != Mode.PENDING) change.consume()
        }
        if (mode != Mode.PENDING && mode != Mode.SPENT) {
            change.consume()
            updateDrag(p)
        }
    }
}

/** Finger twist to item rotation: exact, except within 2° of a 45° step, where it settles on the step. */
internal fun twistAngle(fingerDegrees: Float): Float {
    val unit = DesignTokens.Gestures.TWIST_SETTLE_STEP_DEG
    val step = (fingerDegrees / unit).roundToInt() * unit
    return if (abs(fingerDegrees - step) <= DesignTokens.Gestures.TWIST_SETTLE_WITHIN_DEG) step else fingerDegrees
}

private fun pt(x: Float, y: Float) = Pt(x.coerceIn(0f, 1000f), y.coerceIn(0f, 1000f))

private suspend fun AwaitPointerEventScope.drainUntilUp() {
    while (true) {
        val e = awaitPointerEvent()
        e.changes.forEach { it.consume() }
        if (e.changes.none { it.pressed }) return
    }
}
