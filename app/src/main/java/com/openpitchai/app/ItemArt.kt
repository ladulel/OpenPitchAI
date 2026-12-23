package com.openpitchai.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Flat-vector artwork for players, equipment, lines and labels. Every piece gets the same
 * contrast treatment: a soft dark drop under a crisp white rim, so items read on turf for
 * colour-blind coaches and in sunlight. Paints and paths are hoisted and reused every frame.
 */
class ItemArt(private val dp: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.BUTT
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val path = Path()
    private val path2 = Path()
    private val rect = RectF()
    private val dashRun = DashPathEffect(DesignTokens.Lines.DASH_RUN.map { it * dp }.toFloatArray(), 0f)
    private val dashTransition = DashPathEffect(DesignTokens.Lines.DASH_COUNTER.map { it * dp }.toFloatArray(), 0f)
    private val clearP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.BUTT
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
    }
    private val dashLink = DashPathEffect(floatArrayOf(5f * dp, 5f * dp), 0f)
    private val colorCache = HashMap<String, Int>()

    fun colorOf(hex: String?, fallback: Int): Int {
        if (hex == null) return fallback
        return colorCache.getOrPut(hex) { try { Color.parseColor(hex) } catch (_: IllegalArgumentException) { fallback } }
    }

    private fun isLight(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) > 160f

    private fun shade(c: Int, f: Float): Int =
        Color.argb(Color.alpha(c), (Color.red(c) * f).toInt().coerceIn(0, 255), (Color.green(c) * f).toInt().coerceIn(0, 255), (Color.blue(c) * f).toInt().coerceIn(0, 255))

    private fun drawCentered(c: Canvas, label: String, x: Float, y: Float) =
        c.drawText(label, x, y - (text.ascent() + text.descent()) / 2f, text)

    /** Soft drop + white rim under a circle of radius r. */
    private fun discHalo(c: Canvas, x: Float, y: Float, r: Float) {
        fill.color = SHADOW; c.drawCircle(x, y + 1.2f * dp, r + 2.4f * dp, fill)
        fill.color = Color.WHITE; c.drawCircle(x, y, r + 1.6f * dp, fill)
    }

    // ---- players ----

    /** Kit secondary colour: the kit's own, else white on dark kits and ink on light ones. */
    fun secondaryFor(primary: Int, hex: String?): Int = colorOf(hex, if (isLight(primary)) INK else Color.WHITE)

    fun player(c: Canvas, p: Player, x: Float, y: Float, r: Float, primary: Int, secondary: Int, style: PlayerIconStyle, ghost: Boolean = false) {
        if (ghost) c.saveLayerAlpha(x - r * 3, y - r * 3, x + r * 3, y + r * 3, 150)
        if (style == PlayerIconStyle.TACTICAL_PAWN) pawn(c, p.facingAngle ?: 0f, x, y, r, primary, secondary)
        else badge(c, p.facingAngle, x, y, r, primary, secondary)
        if (p.label.isNotEmpty()) {
            val discR = if (style == PlayerIconStyle.TACTICAL_PAWN) r * DesignTokens.Item.PAWN_HEAD else r
            text.color = if (isLight(primary)) INK else Color.WHITE
            text.textSize = discR * (if (p.label.length >= 3) 0.82f else 1.08f)
            val w = text.measureText(p.label)
            if (w > discR * 1.62f) text.textSize *= (discR * 1.62f) / w
            drawCentered(c, p.label, x, y)
        }
        if (ghost) c.restore()
    }

    /**
     * Top-down tactical pawn: shoulders (a wide oval in a deeper shade of the kit) under a round
     * head/torso disc ringed in the kit's secondary colour; a small nose marks where they face.
     */
    private fun pawn(c: Canvas, facing: Float, x: Float, y: Float, r: Float, primary: Int, secondary: Int) {
        c.save()
        c.rotate(facing, x, y)
        // Slim shoulders: the pawn reads about as wide as its head disc plus a short shoulder each side.
        val sw = r * DesignTokens.Item.PAWN_SHOULDER_W; val sh = r * DesignTokens.Item.PAWN_SHOULDER_H; val sy = y + r * 0.06f
        val headR = r * DesignTokens.Item.PAWN_HEAD
        // Drop + rim around the combined silhouette.
        fill.color = SHADOW
        rect.set(x - sw - 2.2f * dp, sy - sh - 2.2f * dp + 1.2f * dp, x + sw + 2.2f * dp, sy + sh + 2.2f * dp + 1.2f * dp); c.drawOval(rect, fill)
        c.drawCircle(x, y + 1.2f * dp, headR + 2.2f * dp, fill)
        fill.color = Color.WHITE
        rect.set(x - sw - 1.5f * dp, sy - sh - 1.5f * dp, x + sw + 1.5f * dp, sy + sh + 1.5f * dp); c.drawOval(rect, fill)
        c.drawCircle(x, y, headR + 1.5f * dp, fill)
        // Shoulders.
        fill.color = shade(primary, 0.78f)
        rect.set(x - sw, sy - sh, x + sw, sy + sh); c.drawOval(rect, fill)
        // Nose: a small wedge in front of the head, in the secondary colour with a dark edge.
        path.reset()
        val nose = r / DesignTokens.Item.PLAYER_R / dp      // nose scales with the pawn
        val tip = y - headR - 4.2f * dp * nose
        path.moveTo(x, tip); path.lineTo(x - 3.2f * dp * nose, y - headR + 1.2f * dp); path.lineTo(x + 3.2f * dp * nose, y - headR + 1.2f * dp); path.close()
        fill.color = Color.WHITE; c.drawPath(path, fill)
        stroke.color = 0x99000000.toInt(); stroke.strokeWidth = 1f * dp; c.drawPath(path, stroke)
        // Head/torso disc.
        fill.color = primary; c.drawCircle(x, y, headR, fill)
        stroke.color = secondary; stroke.strokeWidth = max(1.4f * dp, r * 0.11f)
        c.drawCircle(x, y, headR - stroke.strokeWidth / 2f, stroke)
        c.restore()
    }

    /** Geometric badge: a ringed disc; when the player has a facing, a tick outside the rim points that way. */
    private fun badge(c: Canvas, facing: Float?, x: Float, y: Float, r: Float, primary: Int, secondary: Int) {
        if (facing != null) {
            c.save(); c.rotate(facing, x, y)
            path.reset()
            path.moveTo(x, y - r - 7.5f * dp); path.lineTo(x - 5f * dp, y - r + 1f * dp); path.lineTo(x + 5f * dp, y - r + 1f * dp); path.close()
            fill.color = Color.WHITE; c.drawPath(path, fill)
            stroke.color = 0x99000000.toInt(); stroke.strokeWidth = 1f * dp; c.drawPath(path, stroke)
            c.restore()
        }
        discHalo(c, x, y, r)
        fill.color = primary; c.drawCircle(x, y, r, fill)
        stroke.color = secondary; stroke.strokeWidth = max(1.5f * dp, r * 0.12f)
        c.drawCircle(x, y, r - stroke.strokeWidth / 2f, stroke)
    }

    /** Cover-shadow wedge: the lane a presser blocks, pointing away from where the player faces. */
    fun coverShadow(c: Canvas, x: Float, y: Float, facing: Float, radius: Float) {
        wedge(c, x, y, facing + 180f, radius, 44f, 0x47000000, 0x80FFFFFF.toInt())
    }

    /** Goalkeeper angle arc: the shot angle the keeper covers, in front of them. */
    fun gkArc(c: Canvas, x: Float, y: Float, facing: Float, radius: Float, color: Int) {
        wedge(c, x, y, facing, radius, 76f, (color and 0x00FFFFFF) or 0x40000000, color)
    }

    private fun wedge(c: Canvas, x: Float, y: Float, facing: Float, radius: Float, spread: Float, fillC: Int, edgeC: Int) {
        rect.set(x - radius, y - radius, x + radius, y + radius)
        val start = facing - 90f - spread / 2f
        fill.color = fillC; c.drawArc(rect, start, spread, true, fill)
        stroke.color = edgeC; stroke.strokeWidth = 1.4f * dp; c.drawArc(rect, start, spread, true, stroke)
    }

    /** Dashed tactical chain through a linked unit. */
    fun unitLink(c: Canvas, xs: FloatArray, ys: FloatArray, n: Int) {
        if (n < 2) return
        path.reset(); path.moveTo(xs[0], ys[0])
        for (i in 1 until n) path.lineTo(xs[i], ys[i])
        lineP.pathEffect = null; lineP.color = 0x55000000; lineP.strokeWidth = 4.4f * dp; lineP.strokeCap = Paint.Cap.ROUND
        lineP.pathEffect = dashLink; c.drawPath(path, lineP)
        lineP.color = 0xE6FFFFFF.toInt(); lineP.strokeWidth = 2.2f * dp; c.drawPath(path, lineP)
        lineP.pathEffect = null; lineP.strokeCap = Paint.Cap.BUTT
    }

    // ---- equipment ----

    fun equipment(c: Canvas, e: Equipment, x: Float, y: Float, s: Sizing) {
        val sc = e.scale
        // Side-view art (cone, pole, mannequin, coach, ball) always stands upright; only top-down gear turns.
        val upright = e.type == EquipmentType.CONE || e.type == EquipmentType.POLE || e.type == EquipmentType.MANNEQUIN ||
            e.type == EquipmentType.COACH || e.type == EquipmentType.BALL || e.type == EquipmentType.DISC_MARKER
        val rotated = e.rotation != 0f && !upright
        if (rotated) { c.save(); c.rotate(e.rotation, x, y) }
        when (e.type) {
            EquipmentType.BALL -> ball(c, x, y, s.ballR(sc))
            EquipmentType.CONE -> cone(c, x, y, s.coneHalf(sc), colorOf(e.colorHex, CONE))
            EquipmentType.DISC_MARKER -> disc(c, x, y, s.discR(sc), colorOf(e.colorHex, DISC))
            EquipmentType.GOAL_FULL, EquipmentType.GOAL_MINI ->
                goal(c, x, y, s.goalWidth(e.type, sc), colorOf(e.colorHex, Color.WHITE), e.type == EquipmentType.GOAL_MINI)
            EquipmentType.MANNEQUIN -> mannequin(c, x, y, s.smallR(sc), colorOf(e.colorHex, MANNEQUIN))
            EquipmentType.COACH -> coach(c, x, y, s.smallR(sc), colorOf(e.colorHex, INK))
            EquipmentType.POLE -> pole(c, x, y, 6.5f * dp * s.iconScale * sc, colorOf(e.colorHex, POLE))
            EquipmentType.HURDLE -> hurdle(c, x, y, s.hurdleWidth(sc), colorOf(e.colorHex, CONE))
            EquipmentType.AGILITY_LADDER -> ladder(c, x, y, s.ladderW(sc), s.ladderL(sc), colorOf(e.colorHex, DISC))
            EquipmentType.REBOUNDER -> rebounder(c, x, y, s.reboundW(sc), 8f * dp * s.iconScale * sc, colorOf(e.colorHex, 0xFF94A3B8.toInt()))
        }
        if (rotated) c.restore()
    }

    /** Training cone from above-and-in-front: a triangle with a darker base band, white rim, soft drop. */
    fun cone(c: Canvas, x: Float, y: Float, h: Float, color: Int) {
        val top = y - h * 1.05f; val base = y + h * 0.8f
        path.reset()
        path.moveTo(x, top); path.lineTo(x - h * 0.95f, base); path.lineTo(x + h * 0.95f, base); path.close()
        c.save(); c.translate(0f, 1.3f * dp)
        stroke.color = SHADOW; stroke.strokeWidth = 5.2f * dp; c.drawPath(path, stroke)
        c.restore()
        stroke.color = Color.WHITE; stroke.strokeWidth = 3.2f * dp; c.drawPath(path, stroke)
        fill.color = color; c.drawPath(path, fill)
        // Base band: the cone's rim, one shade deeper.
        val bandTop = base - h * 0.42f
        val t = (bandTop - top) / (base - top)
        path2.reset()
        path2.moveTo(x - h * 0.95f * t, bandTop); path2.lineTo(x + h * 0.95f * t, bandTop)
        path2.lineTo(x + h * 0.95f, base); path2.lineTo(x - h * 0.95f, base); path2.close()
        fill.color = shade(color, 0.72f); c.drawPath(path2, fill)
        // Highlight stripe.
        stroke.color = 0x66FFFFFF; stroke.strokeWidth = 1.4f * dp
        c.drawLine(x - h * 0.12f, top + h * 0.45f, x - h * 0.38f, bandTop - h * 0.08f, stroke)
    }

    /** Flat disc marker seen from above: a coloured ring around a hole that shows the grass. */
    private fun disc(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        discHalo(c, x, y, r)
        fill.color = color; c.drawCircle(x, y, r, fill)
        fill.color = shade(color, 0.7f); c.drawCircle(x, y, r * 0.42f, fill)
    }

    private fun ball(c: Canvas, x: Float, y: Float, r: Float) {
        val o = DesignTokens.Outline
        fill.color = SHADOW; c.drawCircle(x, y + o.SHADOW_OFFSET_Y * dp, r + o.BALL_SHADOW * dp, fill)
        fill.color = Color.WHITE; c.drawCircle(x, y, r + o.BALL_WHITE_HALO * dp, fill)
        fill.color = INK; c.drawCircle(x, y, r + o.BALL_INK_RING * dp, fill)
        fill.color = Color.WHITE; c.drawCircle(x, y, r, fill)
        // Centre pentagon and five edge patches.
        fill.color = INK
        pentagon(x, y, r * 0.36f, -90.0); c.drawPath(path, fill)
        for (i in 0 until 5) {
            val a = Math.toRadians(-90.0 + i * 72.0)
            pentagon(x + cos(a).toFloat() * r * 0.98f, y + sin(a).toFloat() * r * 0.98f, r * 0.3f, -90.0 + i * 72.0 + 36.0)
            c.save(); c.clipPath(clipCircle(x, y, r)); c.drawPath(path, fill); c.restore()
        }
    }

    private val clip = Path()
    private fun clipCircle(x: Float, y: Float, r: Float): Path { clip.reset(); clip.addCircle(x, y, r, Path.Direction.CW); return clip }

    private fun pentagon(cx: Float, cy: Float, r: Float, startDeg: Double) {
        path.reset()
        for (i in 0 until 5) {
            val a = Math.toRadians(startDeg + i * 72.0)
            val px = cx + cos(a).toFloat() * r; val py = cy + sin(a).toFloat() * r
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }

    /** Goal seen from above, mouth (goal line) facing down (+y) at rotation 0, net behind it. */
    private fun goal(c: Canvas, x: Float, y: Float, w: Float, color: Int, mini: Boolean) {
        val d = w * (if (mini) 0.42f else 0.3f)
        val front = y + d / 2f; val back = y - d / 2f
        val l = x - w / 2f; val rgt = x + w / 2f
        // Net.
        rect.set(l, back, rgt, front)
        fill.color = 0x2EFFFFFF; c.drawRect(rect, fill)
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.color = 0x73FFFFFF; stroke.strokeWidth = 0.9f * dp
        val step = max(4.5f * dp, w / 12f)
        var gx = l + step
        while (gx < rgt - 1f) { c.drawLine(gx, back, gx, front, stroke); gx += step }
        var gy = back + step
        while (gy < front - 1f) { c.drawLine(l, gy, rgt, gy, stroke); gy += step }
        // Frame: dark under-stroke, then the colour.
        path.reset()
        path.moveTo(l, front); path.lineTo(l, back); path.lineTo(rgt, back); path.lineTo(rgt, front)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = 0x66000000; stroke.strokeWidth = 4.2f * dp; c.drawPath(path, stroke)
        stroke.color = color; stroke.strokeWidth = 2f * dp; c.drawPath(path, stroke)
        // Crossbar on the goal line with posts.
        stroke.color = 0x80000000.toInt(); stroke.strokeWidth = 6f * dp; c.drawLine(l, front, rgt, front, stroke)
        stroke.color = color; stroke.strokeWidth = 3.6f * dp; c.drawLine(l, front, rgt, front, stroke)
        fill.color = color
        c.drawCircle(l, front, 3f * dp, fill); c.drawCircle(rgt, front, 3f * dp, fill)
    }

    private fun mannequin(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        // Top-down: a wide body bar with a head, like a free-kick dummy seen from above.
        rect.set(x - r * 1.05f, y - r * 0.45f, x + r * 1.05f, y + r * 0.45f)
        fill.color = SHADOW; c.drawRoundRect(rect.left - 2f * dp, rect.top - 1f * dp, rect.right + 2f * dp, rect.bottom + 3.2f * dp, r, r, fill)
        fill.color = Color.WHITE; c.drawRoundRect(rect.left - 1.5f * dp, rect.top - 1.5f * dp, rect.right + 1.5f * dp, rect.bottom + 1.5f * dp, r, r, fill)
        fill.color = color; c.drawRoundRect(rect, r * 0.45f, r * 0.45f, fill)
        fill.color = Color.WHITE; c.drawCircle(x, y, r * 0.55f + 1.5f * dp, fill)
        fill.color = shade(color, 0.7f); c.drawCircle(x, y, r * 0.55f, fill)
    }

    private fun coach(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        rect.set(x - r, y - r, x + r, y + r)
        fill.color = SHADOW; c.drawRoundRect(x - r - 2.2f * dp, y - r - 1f * dp, x + r + 2.2f * dp, y + r + 3.4f * dp, r * 0.5f, r * 0.5f, fill)
        fill.color = Color.WHITE; c.drawRoundRect(x - r - 1.6f * dp, y - r - 1.6f * dp, x + r + 1.6f * dp, y + r + 1.6f * dp, r * 0.45f, r * 0.45f, fill)
        fill.color = color; c.drawRoundRect(rect, r * 0.35f, r * 0.35f, fill)
        text.color = if (isLight(color)) INK else Color.WHITE; text.textSize = r * 1.15f
        drawCentered(c, "C", x, y)
    }

    private fun pole(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        discHalo(c, x, y, r)
        fill.color = color; c.drawCircle(x, y, r, fill)
        fill.color = INK; c.drawCircle(x, y, r * 0.4f, fill)
    }

    private fun hurdle(c: Canvas, x: Float, y: Float, w: Float, color: Int) {
        val h = w * 0.18f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = SHADOW; stroke.strokeWidth = 7.5f * dp; c.drawLine(x - w / 2f, y + 1f * dp, x + w / 2f, y + 1f * dp, stroke)
        stroke.color = Color.WHITE; stroke.strokeWidth = 6.4f * dp; c.drawLine(x - w / 2f, y, x + w / 2f, y, stroke)
        stroke.color = color; stroke.strokeWidth = 3.6f * dp; c.drawLine(x - w / 2f, y, x + w / 2f, y, stroke)
        // Feet.
        stroke.color = INK; stroke.strokeWidth = 2f * dp
        c.drawLine(x - w / 2f, y - h, x - w / 2f, y + h, stroke); c.drawLine(x + w / 2f, y - h, x + w / 2f, y + h, stroke)
    }

    private fun ladder(c: Canvas, x: Float, y: Float, w: Float, l: Float, color: Int) {
        rect.set(x - w / 2f, y - l / 2f, x + w / 2f, y + l / 2f)
        stroke.strokeCap = Paint.Cap.BUTT
        val rungs = 8
        fun frame(col: Int, width: Float) {
            stroke.color = col; stroke.strokeWidth = width
            c.drawLine(rect.left, rect.top, rect.left, rect.bottom, stroke)
            c.drawLine(rect.right, rect.top, rect.right, rect.bottom, stroke)
            for (i in 0..rungs) {
                val ry = rect.top + l * i / rungs
                c.drawLine(rect.left, ry, rect.right, ry, stroke)
            }
        }
        frame(0x80000000.toInt(), 4.4f * dp)
        frame(color, 2.2f * dp)
        stroke.strokeCap = Paint.Cap.ROUND
    }

    private fun rebounder(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        rect.set(x - w / 2f, y - h, x + w / 2f, y + h)
        fill.color = SHADOW; c.drawRoundRect(rect.left - 2f * dp, rect.top - 1f * dp, rect.right + 2f * dp, rect.bottom + 3.2f * dp, 4f * dp, 4f * dp, fill)
        fill.color = Color.WHITE; c.drawRoundRect(rect.left - 1.6f * dp, rect.top - 1.6f * dp, rect.right + 1.6f * dp, rect.bottom + 1.6f * dp, 4f * dp, 4f * dp, fill)
        fill.color = color; c.drawRoundRect(rect, 3f * dp, 3f * dp, fill)
        stroke.color = 0x99FFFFFF.toInt(); stroke.strokeWidth = 0.9f * dp
        var gx = rect.left + w / 6f
        while (gx < rect.right - 1f) { c.drawLine(gx, rect.top, gx, rect.bottom, stroke); gx += w / 6f }
        c.drawLine(rect.left, y, rect.right, y, stroke)
    }

    // ---- labels ----

    /** Text callout on the grass: bold text on a rounded scrim chosen to contrast with the text colour. */
    fun label(c: Canvas, t: Label, x: Float, y: Float, s: Sizing) {
        val size = s.labelTextSize()
        text.textSize = size
        val color = colorOf(t.colorHex, Color.WHITE)
        val hw = text.measureText(t.text) / 2f + 7f * dp
        val hh = size * 0.78f
        if (t.rotation != 0f) { c.save(); c.rotate(t.rotation, x, y) }
        rect.set(x - hw, y - hh, x + hw, y + hh)
        fill.color = if (isLight(color)) 0xA60F172A.toInt() else 0xE6FFFFFF.toInt()
        c.drawRoundRect(rect, hh * 0.6f, hh * 0.6f, fill)
        text.color = color
        drawCentered(c, t.text, x, y)
        if (t.rotation != 0f) c.restore()
    }

    // ---- lines ----

    /**
     * Draws a line with its style (solid pass, dashed run, snaked dribble, dash-dot counter),
     * arrowhead and optional sequence badge. [highlight] adds a halo underneath (selection or eraser).
     */
    fun line(c: Canvas, l: Line, tr: ViewTransform, s: Sizing, color: Int, highlight: Int?, trimStart: Float = 0f, trimEnd: Float = 0f, badge: Pt? = null) {
        var x0 = tr.sx(l.startX); var y0 = tr.sy(l.startY)
        var x2 = tr.sx(l.endX); var y2 = tr.sy(l.endY)
        val curved = l.controlX != null && l.controlY != null
        val x1 = if (curved) tr.sx(l.controlX!!) else (x0 + x2) / 2f
        val y1 = if (curved) tr.sy(l.controlY!!) else (y0 + y2) / 2f
        val raw = hypot(x2 - x0, y2 - y0)
        // Lines anchored on a player start/stop at its rim so the arrow tip isn't hidden under the token.
        if (raw > (trimStart + trimEnd) * 1.6f) {
            if (trimStart > 0f) {
                val dx = (if (curved) x1 else x2) - x0; val dy = (if (curved) y1 else y2) - y0
                val n = hypot(dx, dy).coerceAtLeast(0.001f); x0 += dx / n * trimStart; y0 += dy / n * trimStart
            }
            if (trimEnd > 0f) {
                val dx = x2 - (if (curved) x1 else x0); val dy = y2 - (if (curved) y1 else y0)
                val n = hypot(dx, dy).coerceAtLeast(0.001f); x2 -= dx / n * trimEnd; y2 -= dy / n * trimEnd
            }
        }
        val chord = hypot(x2 - x0, y2 - y0)
        if (chord < 1f) return

        val T = DesignTokens.Lines
        val shot = l.style == LineStyle.SHOT
        val width = lineWidthPx(l, s)
        val headLen = if (!l.hasArrow) 0f
            else if (shot) min(max(T.SHOT_ARROW_MIN * dp * s.iconScale, width * T.SHOT_ARROW_PER_WIDTH), chord * 0.5f)
            else min(max(T.ARROW_MIN * dp, width * T.ARROW_PER_WIDTH), chord * 0.45f)

        // End direction (tangent at t=1) for the arrowhead; the stroke stops short so it doesn't poke through the tip.
        val tx = if (curved) x2 - x1 else x2 - x0
        val ty = if (curved) y2 - y1 else y2 - y0
        val tn = hypot(tx, ty).coerceAtLeast(0.001f)
        val ux = tx / tn; val uy = ty / tn
        val ex = x2 - ux * headLen * 0.7f; val ey = y2 - uy * headLen * 0.7f
        buildPath(l.style, curved, x0, y0, x1, y1, ex, ey, chord)

        lineP.strokeCap = Paint.Cap.ROUND
        if (highlight != null) {
            lineP.pathEffect = null; lineP.color = highlight; lineP.strokeWidth = width + 12f * dp
            c.drawPath(path, lineP)
        }
        if (shot) {
            shotRails(c, width, color)
            if (l.hasArrow) arrowHead(c, x2, y2, ux, uy, headLen, color)
            l.sequenceNumber?.let { seq -> if (badge != null) sequenceBadge(c, badge.x, badge.y, seq.toString(), color, s.seqBadgeR()) else sequenceAt(c, seq, chord, x0, y0, x1, y1, x2, y2, color, s.seqBadgeR()) }
            return
        }
        lineP.strokeCap = if (l.style == LineStyle.SOLID_PASS || l.style == LineStyle.SNAKED_DRIBBLE) Paint.Cap.ROUND else Paint.Cap.BUTT
        lineP.pathEffect = when (l.style) {
            LineStyle.DASHED_RUN -> dashRun
            LineStyle.TRANSITION_COUNTER -> dashTransition
            else -> null
        }
        // Dark under-stroke keeps white and yellow lines readable on turf and in print.
        lineP.color = UNDERSTROKE; lineP.strokeWidth = width + DesignTokens.Outline.LINE_UNDERSTROKE * dp; c.drawPath(path, lineP)
        lineP.color = color; lineP.strokeWidth = width; c.drawPath(path, lineP)
        lineP.pathEffect = null

        if (l.hasArrow) arrowHead(c, x2, y2, ux, uy, headLen, color)
        // [badge] is the decluttered spot beside the line (see [Declutter]); without one it sits near the start.
        l.sequenceNumber?.let { seq -> if (badge != null) sequenceBadge(c, badge.x, badge.y, seq.toString(), color, s.seqBadgeR()) else sequenceAt(c, seq, chord, x0, y0, x1, y1, x2, y2, color, s.seqBadgeR()) }
    }

    private fun sequenceAt(c: Canvas, seq: Int, chord: Float, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, r: Float) {
        val d = min(18f * dp, chord * 0.3f)
        val t = (d / chord).coerceIn(0.04f, 0.4f)
        val u = 1f - t
        val bx = u * u * x0 + 2f * u * t * x1 + t * t * x2
        val by = u * u * y0 + 2f * u * t * y1 + t * t * y2
        sequenceBadge(c, bx, by, seq.toString(), color, r)
    }

    /**
     * Shot: two parallel rails along [path]. Drawn in a layer as dark outline, colour, dark inner edge, then the
     * centre is cut out (DST_OUT) so the turf shows between the rails, in print and on any background.
     */
    private fun shotRails(c: Canvas, width: Float, color: Int) {
        val gap = width * DesignTokens.Lines.SHOT_GAP
        val under = DesignTokens.Outline.LINE_UNDERSTROKE * dp
        val layer = c.saveLayer(null, null)
        lineP.pathEffect = null; lineP.strokeCap = Paint.Cap.BUTT
        lineP.color = UNDERSTROKE; lineP.strokeWidth = width + under; c.drawPath(path, lineP)
        lineP.color = color; lineP.strokeWidth = width; c.drawPath(path, lineP)
        lineP.color = UNDERSTROKE_SOLID; lineP.strokeWidth = gap + under * 0.6f; c.drawPath(path, lineP)
        clearP.strokeWidth = gap; c.drawPath(path, clearP)
        c.restoreToCount(layer)
    }

    private fun buildPath(style: LineStyle, curved: Boolean, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, chord: Float) {
        path.reset()
        if (style != LineStyle.SNAKED_DRIBBLE) {
            path.moveTo(x0, y0)
            if (curved) path.quadTo(x1, y1, x2, y2) else path.lineTo(x2, y2)
            return
        }
        // Sine wave laid along the (possibly curved) path, tapered at both ends so it lands cleanly on the arrow.
        val len = if (curved) (hypot(x1 - x0, y1 - y0) + hypot(x2 - x1, y2 - y1) + hypot(x2 - x0, y2 - y0)) / 2f else hypot(x2 - x0, y2 - y0)
        val steps = max(8, ceil(len / (DesignTokens.Lines.SNAKE_STEP * dp)).toInt())
        val wave = DesignTokens.Lines.SNAKE_WAVELENGTH * dp
        val amp = DesignTokens.Lines.SNAKE_AMPLITUDE * dp
        path.moveTo(x0, y0)
        for (i in 1..steps) {
            val t = i / steps.toFloat(); val u = 1f - t
            val px = u * u * x0 + 2f * u * t * x1 + t * t * x2
            val py = u * u * y0 + 2f * u * t * y1 + t * t * y2
            val tx = 2f * u * (x1 - x0) + 2f * t * (x2 - x1)
            val ty = 2f * u * (y1 - y0) + 2f * t * (y2 - y1)
            val tn = hypot(tx, ty).coerceAtLeast(0.001f)
            val dist = t * len
            val taper = min(1f, min(dist, len - dist) / (wave * 0.6f))
            val off = amp * taper * sin((2.0 * PI * dist / wave)).toFloat()
            path.lineTo(px - ty / tn * off, py + tx / tn * off)
        }
    }

    private fun arrowHead(c: Canvas, x: Float, y: Float, dx: Float, dy: Float, len: Float, color: Int) {
        val hw = len * DesignTokens.Lines.ARROW_HALF_WIDTH
        path2.reset()
        path2.moveTo(x, y)
        path2.lineTo(x - dx * len - dy * hw, y - dy * len + dx * hw)
        path2.lineTo(x - dx * len * DesignTokens.Lines.ARROW_NOTCH, y - dy * len * DesignTokens.Lines.ARROW_NOTCH)
        path2.lineTo(x - dx * len + dy * hw, y - dy * len - dx * hw)
        path2.close()
        stroke.color = UNDERSTROKE; stroke.strokeWidth = DesignTokens.Outline.LINE_UNDERSTROKE * dp; c.drawPath(path2, stroke)
        fill.color = color; c.drawPath(path2, fill)
    }

    private fun sequenceBadge(c: Canvas, x: Float, y: Float, label: String, color: Int, r: Float) {
        discHalo(c, x, y, r - 1f * dp)
        fill.color = INK; c.drawCircle(x, y, r, fill)
        stroke.color = color; stroke.strokeWidth = 1.5f * dp; c.drawCircle(x, y, r - 0.75f * dp, stroke)
        text.color = Color.WHITE; text.textSize = r * (if (label.length > 1) 1.08f else 1.38f)
        // Two digits always fit inside the ring.
        val w = text.measureText(label); if (w > r * 1.5f) text.textSize *= r * 1.5f / w
        drawCentered(c, label, x, y)
    }

    companion object {
        const val INK = 0xFF0F172A.toInt()
        const val UNDERSTROKE = DesignTokens.Outline.LINE_UNDERSTROKE_ALPHA shl 24
        const val UNDERSTROKE_SOLID = 0xB3000000.toInt()
        const val SHADOW = DesignTokens.Outline.SHADOW_ALPHA shl 24
        val CONE = 0xFFF97316.toInt()      // = Palette.CONE
        val DISC = 0xFFFACC15.toInt()      // = Palette.DISC
        val MANNEQUIN = 0xFF1E3A8A.toInt()
        val POLE = 0xFFFACC15.toInt()
    }
}

/** On-screen stroke width of [l] (px), shared by the line art and badge placement. */
fun lineWidthPx(l: Line, s: Sizing): Float =
    max(DesignTokens.Lines.MIN_WIDTH * s.dp, l.strokeWidth * DesignTokens.Lines.WIDTH_FACTOR * s.dp * (0.7f + 0.3f * s.iconScale))

/** Angle in degrees clockwise from "up" for a screen-space vector; handy for facing handles. */
fun bearingDegrees(dx: Float, dy: Float): Float = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
