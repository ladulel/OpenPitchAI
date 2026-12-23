package com.openpitchai.app

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.asin
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Draws turf, real-proportion markings, thirds/channels overlays and unit rulers. All paints are hoisted. */
class PitchMarkings(private val dp: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = WHITE; strokeCap = Paint.Cap.BUTT
    }
    private val dashed = Paint(line).apply { pathEffect = DashPathEffect(floatArrayOf(9f * dp, 7f * dp), 0f) }
    /** Thirds and channels: thinner and fainter than the real markings, so they guide without competing. */
    private val overlay = Paint(line).apply {
        val m = DesignTokens.Markings
        color = (m.OVERLAY_ALPHA shl 24) or 0xFFFFFF; strokeCap = Paint.Cap.BUTT
        pathEffect = DashPathEffect(floatArrayOf(m.OVERLAY_DASH[0] * dp, m.OVERLAY_DASH[1] * dp), 0f)
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE; textSize = 11.5f * dp; textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
    }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x800F172A.toInt() }
    private val oval = RectF()

    // Per-draw mapping state (kept in fields to avoid allocating closures every frame).
    private lateinit var lay: PitchLayout
    private lateinit var tr: ViewTransform
    private var ppy = 1f

    private fun sx(u: Float, v: Float) = tr.sx(lay.worldX(u, v))
    private fun sy(u: Float, v: Float) = tr.sy(lay.worldY(u, v))

    fun draw(canvas: Canvas, layout: PitchLayout, transform: ViewTransform, g: Graphic, night: Boolean, rulers: Boolean = true, insets: FitInsets = FitInsets.NONE) {
        lay = layout; tr = transform; ppy = layout.upy * transform.k
        val spec = layout.spec

        canvas.drawColor(if (night) Turf.SURROUND_NIGHT else Turf.SURROUND_DAY)
        fill.color = if (night) Turf.NIGHT else Turf.DAY
        canvas.drawRect(tr.sx(lay.left), tr.sy(lay.top), tr.sx(lay.right), tr.sy(lay.bottom), fill)
        // With thirds or channels on, the mowing stripes fade back so the overlay lines carry the structure.
        drawBands(canvas, spec, night, calm = g.showFieldThirds || g.showVerticalChannels)

        val lw = min(1.6f * dp + 0.035f * ppy, 3.2f * dp)
        line.strokeWidth = lw; dashed.strokeWidth = lw
        overlay.strokeWidth = max(DesignTokens.Markings.OVERLAY_MIN_WIDTH * dp, lw * DesignTokens.Markings.OVERLAY_WIDTH_FACTOR)

        if (spec.showsLines) drawMarkings(canvas, spec, lw)
        if (g.showFieldThirds) {
            for (i in 1..2) uvLine(canvas, 0f, spec.lengthYd * i / 3f, spec.widthYd, spec.lengthYd * i / 3f, overlay)
        }
        if (g.showVerticalChannels) {
            for (i in 1..4) uvLine(canvas, spec.widthYd * i / 5f, 0f, spec.widthYd * i / 5f, spec.lengthYd, overlay)
        }
        if (rulers) drawScaleBar(canvas, g.displayUnit, insets)
    }

    /** Subtle mowing bands across the length, roughly every 5 yards. */
    private fun drawBands(c: Canvas, spec: PitchSpec, night: Boolean, calm: Boolean = false) {
        val n = max(4, (spec.lengthYd / 5.5f).roundToInt())
        val step = spec.lengthYd / n
        val band = if (night) Turf.BAND_NIGHT else Turf.BAND_DAY
        fill.color = if (calm) mix(if (night) Turf.NIGHT else Turf.DAY, band, DesignTokens.Markings.BAND_CALM) else band
        var i = 1
        while (i < n) {
            uvFill(c, 0f, step * i, spec.widthYd, step * (i + 1))
            i += 2
        }
    }

    /** [a] moved [t] of the way towards [b], per channel (opaque). */
    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = (((a shr sh) and 0xFF) + (((b shr sh) and 0xFF) - ((a shr sh) and 0xFF)) * t).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun uvFill(c: Canvas, u0: Float, v0: Float, u1: Float, v1: Float) {
        val xa = sx(u0, v0); val ya = sy(u0, v0); val xb = sx(u1, v1); val yb = sy(u1, v1)
        c.drawRect(min(xa, xb), min(ya, yb), max(xa, xb), max(ya, yb), fill)
    }

    private fun uvLine(c: Canvas, u0: Float, v0: Float, u1: Float, v1: Float, p: Paint) =
        c.drawLine(sx(u0, v0), sy(u0, v0), sx(u1, v1), sy(u1, v1), p)

    private fun uvRect(c: Canvas, u0: Float, v0: Float, u1: Float, v1: Float, p: Paint = line) {
        val xa = sx(u0, v0); val ya = sy(u0, v0); val xb = sx(u1, v1); val yb = sy(u1, v1)
        c.drawRect(min(xa, xb), min(ya, yb), max(xa, xb), max(ya, yb), p)
    }

    /** Arc in pitch space; angles run from +u towards +v. Horizontal pitches swap the axes, which mirrors the angle. */
    private fun uvArc(c: Canvas, cu: Float, cv: Float, rYd: Float, start: Float, sweep: Float) {
        val cx = sx(cu, cv); val cy = sy(cu, cv); val r = rYd * ppy
        oval.set(cx - r, cy - r, cx + r, cy + r)
        if (lay.horizontal) c.drawArc(oval, 90f - start, -sweep, false, line) else c.drawArc(oval, start, sweep, false, line)
    }

    private fun spot(c: Canvas, u: Float, v: Float) {
        fill.color = WHITE
        c.drawCircle(sx(u, v), sy(u, v), max(2.2f * dp, 0.45f * ppy), fill)
    }

    private fun drawMarkings(c: Canvas, spec: PitchSpec, lw: Float) {
        val w = spec.widthYd; val l = spec.lengthYd
        // Outline: the end that is only a cut-off of a bigger pitch is dashed.
        if (spec.openFarEnd) {
            val farTop = !spec.goalAtTop
            val solidV = if (farTop) l else 0f
            val farV = if (farTop) 0f else l
            uvLine(c, 0f, 0f, 0f, l, line); uvLine(c, w, 0f, w, l, line)
            uvLine(c, 0f, solidV, w, solidV, line)
            uvLine(c, 0f, farV, w, farV, dashed)
        } else {
            uvRect(c, 0f, 0f, w, l)
        }

        if (spec.goalAtTop) goalEnd(c, spec, top = true)
        if (spec.goalAtBottom) goalEnd(c, spec, top = false)

        if (spec.goalAtTop && spec.goalAtBottom) {
            uvLine(c, 0f, l / 2f, w, l / 2f, line)
            uvArc(c, w / 2f, l / 2f, spec.centreCircleR, 0f, 360f)
            spot(c, w / 2f, l / 2f)
        } else if (spec.halfwayLineAtFarEnd) {
            uvArc(c, w / 2f, l, spec.centreCircleR, 180f, 180f)
            spot(c, w / 2f, l)
        }

        // Corner arcs on the corners that sit on a real touchline/goal line.
        val farEndCut = spec.openFarEnd || spec.halfwayLineAtFarEnd
        val topCorners = !(farEndCut && !spec.goalAtTop)
        val bottomCorners = !(farEndCut && spec.goalAtTop)
        if (topCorners) { uvArc(c, 0f, 0f, 1f, 0f, 90f); uvArc(c, w, 0f, 1f, 90f, 90f) }
        if (bottomCorners) { uvArc(c, 0f, l, 1f, 270f, 90f); uvArc(c, w, l, 1f, 180f, 90f) }
    }

    private fun goalEnd(c: Canvas, spec: PitchSpec, top: Boolean) {
        val w = spec.widthYd; val l = spec.lengthYd
        val v0 = if (top) 0f else l
        val dir = if (top) 1f else -1f
        val cu = w / 2f
        if (spec.penaltyW > 0f) uvRect(c, cu - spec.penaltyW / 2f, v0, cu + spec.penaltyW / 2f, v0 + dir * spec.penaltyD)
        if (spec.goalAreaW > 0f) uvRect(c, cu - spec.goalAreaW / 2f, v0, cu + spec.goalAreaW / 2f, v0 + dir * spec.goalAreaD)
        if (spec.spotYd > 0f) {
            spot(c, cu, v0 + dir * spec.spotYd)
            val a = Math.toDegrees(asin(((spec.penaltyD - spec.spotYd) / spec.arcR).toDouble().coerceIn(-1.0, 1.0))).toFloat()
            uvArc(c, cu, v0 + dir * spec.spotYd, spec.arcR, if (top) a else 180f + a, 180f - 2f * a)
        }
        if (spec.goalW > 0f) uvRect(c, cu - spec.goalW / 2f, v0, cu + spec.goalW / 2f, v0 - dir * 2f)
    }

    /** Scale bar chip in the bottom-left corner of the view, in the graphic's display unit. */
    private fun drawScaleBar(c: Canvas, unit: MeasurementUnit, insets: FitInsets) {
        val unitWorld = lay.upy / unit.perYard
        var steps = 5f
        for (s in SCALE_STEPS) if (s * unitWorld * tr.k <= 64f * dp) steps = s
        val barPx = steps * unitWorld * tr.k
        val label = "${steps.roundToInt()} ${unit.short}"
        val tw = text.measureText(label)
        val w = barPx + tw + 26f * dp
        val h = 22f * dp
        val (x0, y) = scaleBarSpot(w, h, insets)
        c.drawRoundRect(x0, y - 22f * dp, x0 + w, y, 11f * dp, 11f * dp, pill)
        val by = y - 11f * dp
        val bx = x0 + 9f * dp
        line.strokeWidth = 1.6f * dp
        c.drawLine(bx, by, bx + barPx, by, line)
        c.drawLine(bx, by - 4f * dp, bx, by + 4f * dp, line)
        c.drawLine(bx + barPx, by - 4f * dp, bx + barPx, by + 4f * dp, line)
        text.textAlign = Paint.Align.LEFT
        c.drawText(label, bx + barPx + 7f * dp, by - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.CENTER
    }

    /**
     * Picks a corner of the fitted area (the view minus chrome and option-pill reserves, so no tray can cover it)
     * whose chip does not touch the pitch: bottom-left, top-left, bottom-right, top-right. If every corner touches
     * the pitch, the one with the least overlap wins. Returns the chip's left x and bottom y.
     */
    private fun scaleBarSpot(w: Float, h: Float, insets: FitInsets): Pair<Float, Float> {
        val m = 12f * dp
        val l = insets.left + m; val r = tr.vw - insets.right - m - w
        val b = tr.vh - insets.bottom - m; val t = insets.top + m + h
        val px0 = tr.sx(lay.left); val px1 = tr.sx(lay.right); val py0 = tr.sy(lay.top); val py1 = tr.sy(lay.bottom)
        fun overlap(x: Float, yb: Float): Float {
            val ox = (min(x + w, px1) - max(x, px0)).coerceAtLeast(0f)
            val oy = (min(yb, py1) - max(yb - h, py0)).coerceAtLeast(0f)
            return ox * oy
        }
        val spots = listOf(l to b, l to t, r to b, r to t)
        return spots.firstOrNull { (x, yb) -> overlap(x, yb) == 0f } ?: spots.minBy { (x, yb) -> overlap(x, yb) }
    }

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        private val SCALE_STEPS = floatArrayOf(1f, 2f, 5f, 10f, 20f, 50f)
    }
}
