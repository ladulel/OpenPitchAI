package com.openpitchai.app

import android.graphics.Canvas
import kotlin.math.hypot
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws a [Graphic] onto an Android canvas using one uniform [ViewTransform]. Pass the live
 * [EditorController] to include selection halos, handles and in-progress gesture previews; pass null
 * for clean output (thumbnails, exports).
 */
class PitchRenderer(private val dp: Float) {
    private val markings = PitchMarkings(dp)
    private val art = ItemArt(dp)
    private val declutter = Declutter()
    private val diffDeclutter = Declutter()

    /** Scale bar; switched off for thumbnails. */
    var showRulers = true
    /** Floating chrome over the view; the scale bar keeps clear of it. */
    var chromeInsets = FitInsets.NONE
    var iconStyle = PlayerIconStyle.TACTICAL_PAWN
    /** App "Item size" multiplier; exports and thumbnails use Medium. */
    var itemScale = DesignTokens.Item.SIZE_MEDIUM

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dashedSel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = SELECT; strokeWidth = 2f * dp
        pathEffect = DashPathEffect(floatArrayOf(7f * dp, 5f * dp), 0f)
    }
    private val dashedWhite = Paint(dashedSel).apply { color = Color.WHITE }
    private val chipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 12f * dp; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val rect = RectF()
    private val path = android.graphics.Path()
    private val haloRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = DesignTokens.GhostDiff.HALO_WIDTH * dp }
    private val diffRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f * dp
        pathEffect = DashPathEffect(floatArrayOf(5f * dp, 4f * dp), 0f)
    }
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.4f * dp; strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(DesignTokens.GhostDiff.TRAIL_DASH[0] * dp, DesignTokens.GhostDiff.TRAIL_DASH[1] * dp), 0f)
    }

    // Reused per-frame scratch for unit chains.
    private val unitX = FloatArray(MAX_UNIT)
    private val unitY = FloatArray(MAX_UNIT)
    private val seenUnits = ArrayList<String>()

    /** Screen distance to stop a line short of a player it is anchored on (0 when nothing is there). */
    private fun anchorTrim(g: Graphic, wx: Float, wy: Float, tr: ViewTransform, s: Sizing): Float {
        val sx = tr.sx(wx); val sy = tr.sy(wy)
        for (p in g.players) {
            val r = s.playerR(p.scale) * (if (iconStyle == PlayerIconStyle.TACTICAL_PAWN) 1.05f else 1f)
            val d = hypot(tr.sx(p.x) - sx, tr.sy(p.y) - sy)
            if (d < r * 0.9f) return (r - d + 3f * dp).coerceAtLeast(0f)
        }
        return 0f
    }

    fun draw(canvas: Canvas, g: Graphic, layout: PitchLayout, tr: ViewTransform, night: Boolean, ctrl: EditorController?) {
        val diff = ctrl?.ghostDiff
        if (diff != null) { drawDiff(canvas, diff, layout, tr, night); return }
        markings.draw(canvas, layout, tr, g, night, showRulers, chromeInsets)
        val s = Sizing(tr, dp, layout.upy, itemScale)
        val sel = ctrl?.selection ?: emptySet()
        val erase = ctrl?.eraseMarks ?: emptySet()
        val single = sel.singleOrNull()
        drawItems(canvas, g, tr, s, sel, erase, single, interactive = ctrl != null)
        if (ctrl != null) drawInteraction(canvas, g, tr, s, ctrl, single)
    }

    private fun drawItems(canvas: Canvas, g: Graphic, tr: ViewTransform, s: Sizing, sel: Set<String>, erase: Set<String>, single: String?, glow: Map<String, Int> = emptyMap(), interactive: Boolean = false) {
        // Render-time spots for attached balls, labels and sequence badges (stored coordinates are untouched).
        val dc = declutter.compute(g, tr, s, sel)
        drawZones(canvas, g, tr, sel, erase, single, interactive)
        drawUnitLinks(canvas, g, tr)
        drawWedges(canvas, g, tr, s)

        for (l in g.lines) {
            val hl = when { l.id in erase -> ERASE_GLOW; l.id in sel -> GLOW; else -> glow[l.id] }
            // A plain line is a marking, not a pass: it never stops short of a player it happens to cross.
            val plain = l.isPlain()
            art.line(
                canvas, l, tr, s, art.colorOf(l.colorHex ?: Palette.lineDefault(l.style), Color.WHITE), hl,
                if (plain) 0f else anchorTrim(g, l.startX, l.startY, tr, s), if (plain) 0f else anchorTrim(g, l.endX, l.endY, tr, s), dc.badge[l.id]
            )
        }
        for (e in g.equipment) if (!GraphicOps.isBall(e)) drawEquipment(canvas, e, tr, s, e.id in sel, e.id in erase)
        for (p in g.players) {
            val x = tr.sx(p.x); val y = tr.sy(p.y); val r = s.playerR(p.scale)
            if (p.id in erase) eraseRing(canvas, x, y, r * 1.3f + 6f * dp)
            else if (p.id in sel) selectionRing(canvas, x, y, r * (if (iconStyle == PlayerIconStyle.TACTICAL_PAWN) 1.3f else 1f) + 6f * dp)
            val primary = teamColor(g, p.team)
            art.player(canvas, p, x, y, r, primary, secondaryColor(g, p.team, primary), iconStyle)
        }
        for (e in g.equipment) if (GraphicOps.isBall(e)) drawEquipment(canvas, e, tr, s, e.id in sel, e.id in erase, dc.ball[e.id])
        for (t in g.labels) {
            val at = dc.label[t.id]
            val x = at?.x ?: tr.sx(t.x); val y = at?.y ?: tr.sy(t.y)
            if (t.id in sel || t.id in erase) {
                val hw = s.labelHalfWidth(t.text) + 4f * dp; val hh = s.labelTextSize() * 0.78f + 5f * dp
                rect.set(x - hw, y - hh, x + hw, y + hh)
                if (t.id in erase) { fill.color = ERASE_GLOW; canvas.drawRoundRect(rect, hh, hh, fill) }
                else canvas.drawRoundRect(rect, hh, hh, dashedSel)
            }
            art.label(canvas, t, x, y, s)
        }
    }

    /**
     * Ghost Diff: the proposal in full, removed items faded with a red dashed ring, moved items faint at
     * their old spot with an amber trail to the new one, and halos on what is new (green) or moved (amber).
     */
    private fun drawDiff(c: Canvas, d: GhostDiff, layout: PitchLayout, tr: ViewTransform, night: Boolean) {
        val g = d.graphic
        markings.draw(c, layout, tr, g, night, showRulers, chromeInsets)
        val s = Sizing(tr, dp, layout.upy, itemScale)
        val D = DesignTokens.GhostDiff
        val none = emptySet<String>()

        // Removed: faded, then a red dashed ring so they read as "going".
        if (d.removedCount > 0) {
            c.saveLayerAlpha(null, (D.REMOVED_ALPHA * 255).toInt())
            drawItems(c, d.removed, tr, s, none, none, null)
            c.restore()
            diffRing.color = D.REMOVED
            for (p in d.removed.players) c.drawCircle(tr.sx(p.x), tr.sy(p.y), s.playerR(p.scale) * 1.25f + 4f * dp, diffRing)
            for (e in d.removed.equipment) if (e.attachedToPlayerId == null) c.drawCircle(tr.sx(e.x), tr.sy(e.y), s.equipmentR(e) + 5f * dp, diffRing)
            for (t in d.removed.labels) {
                val hw = s.labelHalfWidth(t.text) + 6f * dp; val hh = s.labelTextSize() * 0.78f + 6f * dp
                rect.set(tr.sx(t.x) - hw, tr.sy(t.y) - hh, tr.sx(t.x) + hw, tr.sy(t.y) + hh); c.drawRoundRect(rect, hh, hh, diffRing)
            }
        }
        // Moved: where they were, faintly, with a trail to where they go.
        if (d.movedFrom.isNotEmpty()) {
            c.saveLayerAlpha(null, (D.FROM_ALPHA * 255).toInt())
            drawItems(c, d.before, tr, s, none, none, null)
            c.restore()
            val now = HashMap<String, Pt>()
            g.players.forEach { now[it.id] = Pt(it.x, it.y) }
            g.equipment.forEach { now[it.id] = Pt(it.x, it.y) }
            g.labels.forEach { now[it.id] = Pt(it.x, it.y) }
            for ((id, from) in d.movedFrom) {
                val to = now[id] ?: continue
                val x0 = tr.sx(from.x); val y0 = tr.sy(from.y); val x1 = tr.sx(to.x); val y1 = tr.sy(to.y)
                val len = hypot(x1 - x0, y1 - y0)
                if (len < 10f * dp) continue
                val ux = (x1 - x0) / len; val uy = (y1 - y0) / len
                val stop = s.playerR(1f) + 4f * dp
                trail.color = D.MOVED
                c.drawLine(x0, y0, x1 - ux * stop, y1 - uy * stop, trail)
                fill.color = D.MOVED
                val hx = x1 - ux * stop; val hy = y1 - uy * stop; val a = 7f * dp
                path.reset(); path.moveTo(hx, hy)
                path.lineTo(hx - ux * a - uy * a * 0.6f, hy - uy * a + ux * a * 0.6f)
                path.lineTo(hx - ux * a + uy * a * 0.6f, hy - uy * a - ux * a * 0.6f); path.close()
                c.drawPath(path, fill)
            }
        }
        // Halos go under the proposal's items so the art stays crisp on top.
        fun halo(id: String): Int? = when { id in d.added -> D.ADDED; id in d.movedFrom -> D.MOVED; else -> null }
        for (z in g.zones) halo(z.id)?.let { col ->
            rect.set(tr.sx(z.x), tr.sy(z.y), tr.sx(z.x + z.width), tr.sy(z.y + z.height))
            haloRing.color = col
            if (z.shape == ZoneShape.ELLIPSE) c.drawOval(rect, haloRing) else c.drawRect(rect, haloRing)
        }
        val glow = HashMap<String, Int>()
        for (l in g.lines) halo(l.id)?.let { glow[l.id] = (it and 0x00FFFFFF) or (D.HALO_FILL_ALPHA shl 24) }
        for (p in g.players) halo(p.id)?.let { col -> haloDisc(c, tr.sx(p.x), tr.sy(p.y), s.playerR(p.scale) * 1.2f + 4f * dp, col) }
        for (e in g.equipment) halo(e.id)?.let { col -> haloDisc(c, tr.sx(e.x), tr.sy(e.y), s.equipmentR(e) + 6f * dp, col) }
        val dc = diffDeclutter.compute(g, tr, s)
        for (t in g.labels) halo(t.id)?.let { col ->
            val hw = s.labelHalfWidth(t.text) + 7f * dp; val hh = s.labelTextSize() * 0.78f + 7f * dp
            val x = dc.label[t.id]?.x ?: tr.sx(t.x); val y = dc.label[t.id]?.y ?: tr.sy(t.y)
            rect.set(x - hw, y - hh, x + hw, y + hh)
            fill.color = (col and 0x00FFFFFF) or (DesignTokens.GhostDiff.HALO_FILL_ALPHA shl 24); c.drawRoundRect(rect, hh, hh, fill)
            haloRing.color = col; c.drawRoundRect(rect, hh, hh, haloRing)
        }
        drawItems(c, g, tr, s, none, none, null, glow)
    }

    private fun haloDisc(c: Canvas, x: Float, y: Float, r: Float, col: Int) {
        fill.color = (col and 0x00FFFFFF) or (DesignTokens.GhostDiff.HALO_FILL_ALPHA shl 24); c.drawCircle(x, y, r, fill)
        haloRing.color = col; c.drawCircle(x, y, r, haloRing)
    }

    /** Clean render of a graphic fitted to w x h (no selection chrome). */
    fun drawStatic(canvas: Canvas, g: Graphic, w: Float, h: Float, night: Boolean = false) {
        val layout = PitchLayout.of(g)
        draw(canvas, g, layout, ViewTransform.build(layout, w, h, 1f, 500f, 500f), night, null)
    }

    private fun teamColor(g: Graphic, team: Team): Int = when (team) {
        Team.HOME -> art.colorOf(g.homeKit?.primaryColorHex, HOME)
        Team.AWAY -> art.colorOf(g.awayKit?.primaryColorHex, AWAY)
        Team.NEUTRAL -> art.colorOf(g.neutralKit?.primaryColorHex, NEUTRAL)
        Team.GOALKEEPER -> art.colorOf(g.homeKit?.gkColorHex, GOALKEEPER)
    }

    private fun secondaryColor(g: Graphic, team: Team, primary: Int): Int = when (team) {
        Team.HOME -> art.secondaryFor(primary, g.homeKit?.secondaryColorHex)
        Team.AWAY -> art.secondaryFor(primary, g.awayKit?.secondaryColorHex)
        Team.NEUTRAL -> art.secondaryFor(primary, g.neutralKit?.secondaryColorHex)
        Team.GOALKEEPER -> art.secondaryFor(primary, null)
    }

    private fun drawEquipment(c: Canvas, e: Equipment, tr: ViewTransform, s: Sizing, selected: Boolean, erasing: Boolean, at: Pt? = null) {
        val x = at?.x ?: tr.sx(e.x); val y = at?.y ?: tr.sy(e.y)
        if (erasing) eraseRing(c, x, y, s.equipmentR(e) + 7f * dp)
        else if (selected) selectionRing(c, x, y, s.equipmentR(e) + 6f * dp)
        art.equipment(c, e, x, y, s)
    }

    private fun selectionRing(c: Canvas, x: Float, y: Float, r: Float) {
        fill.color = GLOW; c.drawCircle(x, y, r + 3f * dp, fill)
        ring.color = 0x59000000; ring.strokeWidth = 4.6f * dp; c.drawCircle(x, y, r, ring)
        ring.color = SELECT; ring.strokeWidth = 2.6f * dp; c.drawCircle(x, y, r, ring)
    }

    private fun eraseRing(c: Canvas, x: Float, y: Float, r: Float) {
        fill.color = ERASE_GLOW; c.drawCircle(x, y, r, fill)
        ring.color = DANGER; ring.strokeWidth = 2.4f * dp; c.drawCircle(x, y, r, ring)
    }

    /** [interactive]: the lock badge on locked zones is an editing hint, so thumbnails, exports and previews skip it. */
    private fun drawZones(c: Canvas, g: Graphic, tr: ViewTransform, sel: Set<String>, erase: Set<String>, single: String?, interactive: Boolean) {
        if (g.zones.isEmpty()) return
        var unsorted = false
        for (i in 1 until g.zones.size) if (g.zones[i].zIndex < g.zones[i - 1].zIndex) { unsorted = true; break }
        val order = if (unsorted) g.zones.sortedBy { it.zIndex } else g.zones
        for (z in order) {
            val color = if (z.id in erase) DANGER else art.colorOf(z.colorHex, Color.WHITE)
            rect.set(tr.sx(z.x), tr.sy(z.y), tr.sx(z.x + z.width), tr.sy(z.y + z.height))
            val alpha = if (z.id in erase) 0.35f else z.alpha.coerceIn(0f, 1f)
            fill.color = (color and 0x00FFFFFF) or ((alpha * 255).toInt() shl 24)
            ring.color = (color and 0x00FFFFFF) or 0xD9000000.toInt(); ring.strokeWidth = 1.6f * dp
            if (z.shape == ZoneShape.ELLIPSE) { c.drawOval(rect, fill); c.drawOval(rect, ring) }
            else { c.drawRect(rect, fill); c.drawRect(rect, ring) }
            if (z.isLocked && interactive) lockGlyph(c, rect.left + 13f * dp, rect.top + 13f * dp)
            if (z.id in sel) {
                if (z.shape == ZoneShape.ELLIPSE) c.drawOval(rect, dashedSel) else c.drawRect(rect, dashedSel)
                if (z.id == single && !z.isLocked) {
                    handleDot(c, rect.left, rect.top); handleDot(c, rect.right, rect.top)
                    handleDot(c, rect.right, rect.bottom); handleDot(c, rect.left, rect.bottom)
                }
            }
        }
    }

    private fun lockGlyph(c: Canvas, x: Float, y: Float) {
        fill.color = 0xCC0F172A.toInt(); c.drawCircle(x, y, 9.5f * dp, fill)
        ring.color = Color.WHITE; ring.strokeWidth = 1.5f * dp
        rect.set(x - 3f * dp, y - 6.5f * dp, x + 3f * dp, y - 0.5f * dp)
        c.drawArc(rect, 180f, 180f, false, ring)
        fill.color = Color.WHITE; c.drawRoundRect(x - 4.5f * dp, y - 2f * dp, x + 4.5f * dp, y + 4.5f * dp, 1.5f * dp, 1.5f * dp, fill)
    }

    private fun handleDot(c: Canvas, x: Float, y: Float, r: Float = 7.5f * dp) {
        fill.color = 0x40000000; c.drawCircle(x, y + 1f * dp, r + 1.6f * dp, fill)
        fill.color = Color.WHITE; c.drawCircle(x, y, r, fill)
        ring.color = SELECT_DEEP; ring.strokeWidth = 2.6f * dp; c.drawCircle(x, y, r - 1.3f * dp, ring)
    }

    /** Dashed chain through players that share a linkedUnitId, ordered across the pitch. */
    private fun drawUnitLinks(c: Canvas, g: Graphic, tr: ViewTransform) {
        seenUnits.clear()
        for (p in g.players) {
            val u = p.linkedUnitId ?: continue
            if (u in seenUnits) continue
            seenUnits += u
            var n = 0
            for (q in g.players) {
                if (q.linkedUnitId != u || n >= MAX_UNIT) continue
                val qx = tr.sx(q.x); val qy = tr.sy(q.y)
                // Insertion sort along the axis that runs across the pitch.
                var i = n++
                while (i > 0 && (if (g.isHorizontalPitch) unitY[i - 1] > qy else unitX[i - 1] > qx)) {
                    unitX[i] = unitX[i - 1]; unitY[i] = unitY[i - 1]; i--
                }
                unitX[i] = qx; unitY[i] = qy
            }
            art.unitLink(c, unitX, unitY, n)
        }
    }

    private fun drawWedges(c: Canvas, g: Graphic, tr: ViewTransform, s: Sizing) {
        for (p in g.players) {
            if (!p.showCoverShadow && !p.showGkAngleArc) continue
            val x = tr.sx(p.x); val y = tr.sy(p.y); val facing = p.facingAngle ?: 0f
            if (p.showCoverShadow) art.coverShadow(c, x, y, facing, max(9f * s.upy * tr.k, 60f * dp))
            if (p.showGkAngleArc) art.gkArc(c, x, y, facing, max(7f * s.upy * tr.k, 52f * dp), teamColor(g, p.team))
        }
    }

    private fun drawInteraction(c: Canvas, g: Graphic, tr: ViewTransform, s: Sizing, ctrl: EditorController, single: String?) {
        // Handles of the selected line: endpoints and the on-curve midpoint (drag to bend).
        if (single != null && !ctrl.dragging) {
            g.lines.firstOrNull { it.id == single }?.let { l ->
                val mid = GraphicOps.curveMid(l)
                handleDot(c, tr.sx(l.startX), tr.sy(l.startY), 6.5f * dp)
                handleDot(c, tr.sx(l.endX), tr.sy(l.endY), 6.5f * dp)
                // The bend handle is bigger and filled so it reads as "pull me".
                val mx = tr.sx(mid.x); val my = tr.sy(mid.y)
                fill.color = 0x40000000; c.drawCircle(mx, my + 1f * dp, 11.5f * dp, fill)
                fill.color = SELECT_DEEP; c.drawCircle(mx, my, 10f * dp, fill)
                ring.color = Color.WHITE; ring.strokeWidth = 2.4f * dp; c.drawCircle(mx, my, 10f * dp, ring)
                fill.color = Color.WHITE; c.drawCircle(mx, my, 3f * dp, fill)
            }
        }
        ctrl.snapTarget?.let { id ->
            g.players.firstOrNull { it.id == id }?.let { selectionRing(c, tr.sx(it.x), tr.sy(it.y), s.playerR(it.scale) * 1.3f + 6f * dp) }
        }
        ctrl.lasso?.let { b ->
            rect.set(tr.sx(b.minX), tr.sy(b.minY), tr.sx(b.maxX), tr.sy(b.maxY))
            fill.color = 0x2638BDF8; c.drawRect(rect, fill); c.drawRect(rect, dashedSel)
        }
        ctrl.zonePreview?.let { zp ->
            rect.set(tr.sx(min(zp.x0, zp.x1)), tr.sy(min(zp.y0, zp.y1)), tr.sx(max(zp.x0, zp.x1)), tr.sy(max(zp.y0, zp.y1)))
            fill.color = 0x33FFFFFF; ring.color = Color.WHITE; ring.strokeWidth = 1.6f * dp
            if (zp.shape == ZoneShape.ELLIPSE) { c.drawOval(rect, fill); c.drawOval(rect, ring) }
            else { c.drawRect(rect, fill); c.drawRect(rect, ring) }
            dimensionChip(c, rect.centerX(), rect.top - 16f * dp, abs(zp.x1 - zp.x0), abs(zp.y1 - zp.y0), s, g.displayUnit)
        }
        ctrl.coneBox?.let { cb ->
            rect.set(tr.sx(min(cb.x0, cb.x1)), tr.sy(min(cb.y0, cb.y1)), tr.sx(max(cb.x0, cb.x1)), tr.sy(max(cb.y0, cb.y1)))
            fill.color = 0x1FFFFFFF; c.drawRect(rect, fill)
            c.drawRect(rect, dashedWhite)
            val col = art.colorOf(cb.colorHex, ItemArt.CONE)
            val h = s.coneHalf(1f)
            art.cone(c, rect.left, rect.top, h, col); art.cone(c, rect.right, rect.top, h, col)
            art.cone(c, rect.right, rect.bottom, h, col); art.cone(c, rect.left, rect.bottom, h, col)
            dimensionChip(c, rect.centerX(), rect.centerY(), abs(cb.x1 - cb.x0), abs(cb.y1 - cb.y0), s, g.displayUnit)
        }
        ctrl.linePreview?.let { lp ->
            val l = Line(id = "preview", style = lp.style, startX = lp.sx, startY = lp.sy, endX = lp.ex, endY = lp.ey,
                hasArrow = !lp.plain,
                strokeWidth = if (lp.plain) DesignTokens.Lines.PLAIN_STROKE else DesignTokens.Lines.defaultStroke(lp.style))
            lp.guideDeg?.let { drawSnapGuide(c, tr, lp) }
            art.line(c, l, tr, s, art.colorOf(lp.colorHex, Color.WHITE), null)
        }
        ctrl.ghost?.let { gh -> drawGhost(c, g, tr, s, gh) }
        ctrl.dropPoint?.let { d ->
            val x = tr.sx(d.x); val y = tr.sy(d.y)
            val col = if (ctrl.overDelete) DANGER else Color.WHITE
            val inner = 4f * dp; val outer = 13f * dp
            ring.strokeWidth = 3.2f * dp; ring.color = 0x66000000
            c.drawLine(x - outer, y, x - inner, y, ring); c.drawLine(x + inner, y, x + outer, y, ring)
            c.drawLine(x, y - outer, x, y - inner, ring); c.drawLine(x, y + inner, x, y + outer, ring)
            ring.strokeWidth = 1.6f * dp; ring.color = col
            c.drawLine(x - outer, y, x - inner, y, ring); c.drawLine(x + inner, y, x + outer, y, ring)
            c.drawLine(x, y - outer, x, y - inner, ring); c.drawLine(x, y + inner, x, y + outer, ring)
        }
    }

    /** Faint dashed guide along the axis a line has snapped to, running a little past both ends. */
    private fun drawSnapGuide(c: Canvas, tr: ViewTransform, lp: LinePreview) {
        val x0 = tr.sx(lp.sx); val y0 = tr.sy(lp.sy); val x1 = tr.sx(lp.ex); val y1 = tr.sy(lp.ey)
        val len = hypot(x1 - x0, y1 - y0).coerceAtLeast(0.001f)
        val ux = (x1 - x0) / len; val uy = (y1 - y0) / len
        val ext = DesignTokens.Lines.SNAP_GUIDE_EXTEND * dp
        val T = DesignTokens.Lines
        guide.strokeWidth = T.SNAP_GUIDE_WIDTH * dp
        guide.color = (T.SNAP_GUIDE_ALPHA shl 24) or 0x00FFFFFF
        guide.pathEffect = android.graphics.DashPathEffect(floatArrayOf(T.SNAP_GUIDE_DASH[0] * dp, T.SNAP_GUIDE_DASH[1] * dp), 0f)
        c.drawLine(x0 - ux * ext, y0 - uy * ext, x1 + ux * ext, y1 + uy * ext, guide)
    }

    /** "15 x 20 yd" chip shown while dragging out a box. */
    private fun dimensionChip(c: Canvas, cx: Float, cy: Float, wWorld: Float, hWorld: Float, s: Sizing, unit: MeasurementUnit) {
        fun fmt(world: Float) = (world / s.upy * unit.perYard).roundToInt()
        val label = "${fmt(wWorld)} × ${fmt(hWorld)} ${unit.short}"
        val tw = chipText.measureText(label)
        rect.set(cx - tw / 2f - 9f * dp, cy - 11f * dp, cx + tw / 2f + 9f * dp, cy + 11f * dp)
        fill.color = 0xE60F172A.toInt(); c.drawRoundRect(rect, 11f * dp, 11f * dp, fill)
        c.drawText(label, cx, cy - (chipText.ascent() + chipText.descent()) / 2f, chipText)
    }

    private fun drawGhost(c: Canvas, g: Graphic, tr: ViewTransform, s: Sizing, gh: GhostPreview) {
        val x = tr.sx(gh.x); val y = tr.sy(gh.y)
        when (val t = gh.tool) {
            is Tool.PlacePlayer -> {
                val primary = teamColor(g, t.team)
                val p = Player(id = "ghost", x = gh.x, y = gh.y, team = t.team, label = GraphicOps.nextPlayerLabel(g, t.team))
                art.player(c, p, x, y, s.playerR(1f), primary, secondaryColor(g, t.team, primary), iconStyle, ghost = true)
            }
            is Tool.PlaceEquipment -> {
                c.saveLayerAlpha(x - 80f * dp, y - 80f * dp, x + 80f * dp, y + 80f * dp, 160)
                art.equipment(c, Equipment(id = "ghost", type = t.type, x = gh.x, y = gh.y, colorHex = gh.colorHex, rotation = gh.rotation), x, y, s)
                c.restore()
            }
            else -> Unit
        }
    }

    companion object {
        const val SELECT = 0xFF38BDF8.toInt()
        const val SELECT_DEEP = 0xFF0284C7.toInt()
        const val GLOW = 0x4D38BDF8
        const val ERASE_GLOW = 0x66EF4444
        const val DANGER = 0xFFEF4444.toInt()
        private const val MAX_UNIT = 32
        private val HOME = 0xFF2563EB.toInt()
        private val AWAY = 0xFFFACC15.toInt()
        private val NEUTRAL = 0xFFFFFFFF.toInt()
        private val GOALKEEPER = 0xFF7C3AED.toInt()
    }
}
