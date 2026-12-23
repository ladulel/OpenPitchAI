package com.openpitchai.app

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * On-screen sizes of every canvas item, in pixels. Icons keep a constant dp size at zoom 1 and grow
 * a little slower than the pitch when zooming in; real-world objects (goals, ladders) follow the
 * pitch scale but never shrink below a legible minimum. Used by both the renderer and hit testing.
 */
/** Art scale for a preset whose reference fit is [refPpy] dp per yard (see [DesignTokens.Item.PITCH_REF_PPY]); 1 when unknown. */
fun pitchArtScale(refPpy: Float): Float =
    if (refPpy <= 0f) 1f else kotlin.math.sqrt(refPpy / DesignTokens.Item.PITCH_REF_PPY).coerceIn(DesignTokens.Item.PITCH_SHRINK_MIN, 1f)

/** [itemScale]: the app's Item size setting (Small / Medium / Large); art only, never the hit-area floor. */
class Sizing(val tr: ViewTransform, val density: Float, val upy: Float, val itemScale: Float = DesignTokens.Item.SIZE_MEDIUM) {
    val dp = density
    /**
     * When the fitted pitch is drawn smaller than on the reference phone (landscape with a portrait-shaped pitch,
     * split panes, thumbnails), item art shrinks with it, down to [DesignTokens.Item.FIT_SHRINK_MIN], so markers
     * keep the same share of the grass the spacing rules assume instead of piling up.
     */
    val fitShrink = if (tr.refPpy <= 0f || density <= 0f) 1f
        else ((upy * tr.k / tr.zoom / density) / tr.refPpy).coerceIn(DesignTokens.Item.FIT_SHRINK_MIN, 1f)
    val pitchShrink = pitchArtScale(tr.refPpy)
    val iconScale = tr.zoom.toDouble().pow(DesignTokens.Item.ICON_ZOOM_EXP.toDouble()).toFloat() * fitShrink * pitchShrink * itemScale
    val minTouch = DesignTokens.Item.MIN_TOUCH * dp

    fun playerR(scale: Float) = DesignTokens.Item.PLAYER_R * dp * iconScale * scale
    fun ballR(scale: Float) = DesignTokens.Item.BALL_R * dp * iconScale * scale
    fun coneHalf(scale: Float) = DesignTokens.Item.CONE_HALF * dp * iconScale * scale
    fun discR(scale: Float) = DesignTokens.Item.DISC_R * dp * iconScale * scale
    fun smallR(scale: Float) = DesignTokens.Item.SMALL_R * dp * iconScale * scale

    /** Real size in yards converted to px, floored at [minDp]. */
    fun realPx(yards: Float, minDp: Float, scale: Float) = max(yards * upy * tr.k, minDp * dp * iconScale) * scale

    fun goalWidth(type: EquipmentType, scale: Float) =
        if (type == EquipmentType.GOAL_FULL) realPx(DesignTokens.Item.GOAL_FULL_YD, DesignTokens.Item.GOAL_FULL_MIN, scale)
        else realPx(DesignTokens.Item.GOAL_MINI_YD, DesignTokens.Item.GOAL_MINI_MIN, scale)

    fun hurdleWidth(scale: Float) = realPx(DesignTokens.Item.HURDLE_YD, DesignTokens.Item.HURDLE_MIN, scale)
    fun ladderW(scale: Float) = realPx(DesignTokens.Item.LADDER_W_YD, DesignTokens.Item.LADDER_W_MIN, scale)
    fun ladderL(scale: Float) = realPx(DesignTokens.Item.LADDER_L_YD, DesignTokens.Item.LADDER_L_MIN, scale)
    fun reboundW(scale: Float) = realPx(DesignTokens.Item.REBOUNDER_YD, DesignTokens.Item.REBOUNDER_MIN, scale)

    /** Visual radius (px) of any equipment item, used for hit testing and selection halos. */
    fun equipmentR(e: Equipment): Float = when (e.type) {
        EquipmentType.BALL -> ballR(e.scale)
        EquipmentType.CONE -> coneHalf(e.scale)
        EquipmentType.DISC_MARKER -> discR(e.scale)
        EquipmentType.GOAL_FULL, EquipmentType.GOAL_MINI -> goalWidth(e.type, e.scale) / 2f
        EquipmentType.HURDLE -> hurdleWidth(e.scale) / 2f
        EquipmentType.AGILITY_LADDER -> ladderL(e.scale) / 2f
        EquipmentType.REBOUNDER -> reboundW(e.scale) / 2f
        EquipmentType.MANNEQUIN, EquipmentType.COACH -> smallR(e.scale)
        EquipmentType.POLE -> DesignTokens.Item.POLE_R * dp * iconScale * e.scale
    }

    fun labelTextSize() = DesignTokens.Item.LABEL_TEXT * dp * iconScale
    /** Sequence badge radius: follows item size and fit, but not far, so the number stays legible. */
    fun seqBadgeR() = DesignTokens.Lines.SEQ_BADGE_R * dp * iconScale.coerceIn(0.75f, 1.3f)
    fun labelHalfWidth(text: String) = text.length * labelTextSize() * 0.3f + 6f * dp
}

sealed interface Hit
data class ItemHit(val id: String, val kind: ElementKind) : Hit
data class LineHandleHit(val lineId: String, val handle: LineHandle) : Hit
data class ZoneCornerHit(val zoneId: String, val corner: Int) : Hit

object HitTester {
    /**
     * Finds what is under the screen point. Priority: handles of the selected line/zone, then
     * ball, player, equipment, label, line, zone (labels sit above zones so text inside a zone stays
     * reachable). [strict] uses the visual size only (no 24dp minimum), which tools use to decide
     * whether a tap landed on an existing item or on empty pitch.
     */
    fun hit(
        g: Graphic, selection: Set<String>, s: Sizing, sx: Float, sy: Float,
        strict: Boolean = false, includeLockedZones: Boolean = false
    ): Hit? {
        val tr = s.tr
        fun reach(visual: Float) = if (strict) max(visual, 10f * s.dp) else max(visual, s.minTouch)

        if (!strict && selection.size == 1) {
            val id = selection.first()
            g.lines.firstOrNull { it.id == id }?.let { l ->
                val mid = GraphicOps.curveMid(l)
                val handles = listOf(
                    LineHandle.CONTROL to mid, LineHandle.START to Pt(l.startX, l.startY), LineHandle.END to Pt(l.endX, l.endY)
                )
                handles.minByOrNull { (_, p) -> hypot(tr.sx(p.x) - sx, tr.sy(p.y) - sy) }?.let { (h, p) ->
                    if (hypot(tr.sx(p.x) - sx, tr.sy(p.y) - sy) <= s.minTouch) return LineHandleHit(id, h)
                }
            }
            g.zones.firstOrNull { it.id == id && !it.isLocked }?.let { z ->
                val corners = listOf(Pt(z.x, z.y), Pt(z.x + z.width, z.y), Pt(z.x + z.width, z.y + z.height), Pt(z.x, z.y + z.height))
                corners.withIndex().minByOrNull { (_, p) -> hypot(tr.sx(p.x) - sx, tr.sy(p.y) - sy) }?.let { (i, p) ->
                    if (hypot(tr.sx(p.x) - sx, tr.sy(p.y) - sy) <= s.minTouch) return ZoneCornerHit(id, i)
                }
            }
        }

        // Balls and labels are hit where they are drawn (see [Declutter]), not only at their stored spot.
        val dc = Declutter().compute(g, tr, s, selection)
        fun nearest(items: List<Equipment>): Equipment? =
            items.map { e -> e to (dc.ball[e.id]?.let { hypot(it.x - sx, it.y - sy) } ?: hypot(tr.sx(e.x) - sx, tr.sy(e.y) - sy)) }
                .filter { (e, d) -> d <= reach(s.equipmentR(e)) }
                .minByOrNull { it.second }?.first

        nearest(g.equipment.filter { GraphicOps.isBall(it) })?.let { return ItemHit(it.id, ElementKind.EQUIPMENT) }

        g.players.map { it to hypot(tr.sx(it.x) - sx, tr.sy(it.y) - sy) }
            .filter { (p, d) -> d <= reach(s.playerR(p.scale)) }
            .minByOrNull { it.second }?.let { return ItemHit(it.first.id, ElementKind.PLAYER) }

        nearest(g.equipment.filter { !GraphicOps.isBall(it) })?.let { return ItemHit(it.id, ElementKind.EQUIPMENT) }

        g.labels.asReversed().firstOrNull {
            val lx = dc.label[it.id]?.x ?: tr.sx(it.x); val ly = dc.label[it.id]?.y ?: tr.sy(it.y)
            abs(lx - sx) <= reach(s.labelHalfWidth(it.text)) && abs(ly - sy) <= reach(s.labelTextSize() * 0.7f)
        }?.let { return ItemHit(it.id, ElementKind.LABEL) }

        val lineReach = if (strict) 10f * s.dp else 20f * s.dp
        g.lines.asReversed().firstOrNull { distanceToLinePx(it, tr, sx, sy) <= max(lineReach, it.strokeWidth * s.dp) }
            ?.let { return ItemHit(it.id, ElementKind.LINE) }

        val wx = tr.wx(sx); val wy = tr.wy(sy)
        g.zones.withIndex().sortedWith(compareBy({ it.value.zIndex }, { it.index })).asReversed()
            .map { it.value }
            .firstOrNull { (includeLockedZones || !it.isLocked) && zoneContains(it, wx, wy) }
            ?.let { return ItemHit(it.id, ElementKind.ZONE) }
        return null
    }

    fun zoneContains(z: Zone, wx: Float, wy: Float): Boolean {
        if (wx < z.x || wx > z.x + z.width || wy < z.y || wy > z.y + z.height) return false
        if (z.shape == ZoneShape.RECTANGLE) return true
        val nx = (wx - (z.x + z.width / 2f)) / (z.width / 2f)
        val ny = (wy - (z.y + z.height / 2f)) / (z.height / 2f)
        return nx * nx + ny * ny <= 1f
    }

    /** Distance in px from the screen point to the line's (possibly curved) path. */
    fun distanceToLinePx(l: Line, tr: ViewTransform, px: Float, py: Float): Float {
        val x0 = tr.sx(l.startX); val y0 = tr.sy(l.startY)
        val x2 = tr.sx(l.endX); val y2 = tr.sy(l.endY)
        if (l.controlX == null || l.controlY == null) return segDist(px, py, x0, y0, x2, y2)
        val x1 = tr.sx(l.controlX); val y1 = tr.sy(l.controlY)
        var best = Float.MAX_VALUE
        var ax = x0; var ay = y0
        val n = 16
        for (i in 1..n) {
            val t = i / n.toFloat(); val u = 1f - t
            val bx = u * u * x0 + 2f * u * t * x1 + t * t * x2
            val by = u * u * y0 + 2f * u * t * y1 + t * t * y2
            best = min(best, segDist(px, py, ax, ay, bx, by))
            ax = bx; ay = by
        }
        return best
    }

    private fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        val qx = ax + t * dx; val qy = ay + t * dy
        return sqrt((px - qx) * (px - qx) + (py - qy) * (py - qy))
    }
}
