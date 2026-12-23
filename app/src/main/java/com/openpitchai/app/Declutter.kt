package com.openpitchai.app

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Render-time placement so small marks never sit on players. Stored coordinates are never changed:
 * - a ball attached to a player is drawn at the player's feet edge, clear of the shirt number;
 * - a sequence badge sits beside its line near the middle, on the side away from nearby items;
 * - a label nudges off any player or ball it would cover.
 * The renderer draws at these spots and [HitTester] hits them, so what you see is what you tap.
 * Items in [pinned] (the selection, which may be mid-drag) stay exactly where they are stored.
 */
class Declutter {
    /** Screen positions (px), by item id. Missing ids draw at their stored position. */
    val ball = HashMap<String, Pt>()
    val label = HashMap<String, Pt>()
    val badge = HashMap<String, Pt>()

    // Obstacles in screen px: discs (players, balls, equipment, badges) and label rects.
    private val disc = ArrayList<FloatArray>()     // x, y, r
    private val rects = ArrayList<FloatArray>()    // l, t, r, b

    fun compute(g: Graphic, tr: ViewTransform, s: Sizing, pinned: Set<String> = emptySet()): Declutter {
        ball.clear(); label.clear(); badge.clear(); disc.clear(); rects.clear()
        val dp = s.dp
        val byId = HashMap<String, Player>(g.players.size * 2)
        for (p in g.players) { byId[p.id] = p; disc += floatArrayOf(tr.sx(p.x), tr.sy(p.y), s.playerR(p.scale) * 1.08f) }
        val playerDiscs = disc.size
        for (e in g.equipment) if (!GraphicOps.isBall(e)) disc += floatArrayOf(tr.sx(e.x), tr.sy(e.y), s.equipmentR(e) * 0.9f)

        // 1. Balls at a player's feet: on the rim in the direction they were left (default down-right), clear of others.
        for (e in g.equipment) {
            if (!GraphicOps.isBall(e)) continue
            val br = s.ballR(e.scale)
            val owner = e.attachedToPlayerId?.let { byId[it] }
            if (owner == null || e.id in pinned) { disc += floatArrayOf(tr.sx(e.x), tr.sy(e.y), br); continue }
            val px = tr.sx(owner.x); val py = tr.sy(owner.y); val r = s.playerR(owner.scale)
            var dx = tr.sx(e.x) - px; var dy = tr.sy(e.y) - py
            var d = hypot(dx, dy)
            if (d < 1f) { dx = 0.55f; dy = 0.83f; d = 1f }
            val base = kotlin.math.atan2(dy / d, dx / d)
            val reach = r + br * 0.8f
            var best: Pt? = null; var bestScore = -Float.MAX_VALUE
            for (k in BALL_TURNS.indices) {
                val a = base + BALL_TURNS[k]
                val bx = px + cos(a) * reach; val by = py + sin(a) * reach
                var clear = Float.MAX_VALUE
                for (i in 0 until playerDiscs) {
                    val o = disc[i]; if (abs(o[0] - px) < 0.5f && abs(o[1] - py) < 0.5f) continue
                    clear = min(clear, hypot(o[0] - bx, o[1] - by) - o[2] - br)
                }
                for (i in playerDiscs until disc.size) { val o = disc[i]; clear = min(clear, hypot(o[0] - bx, o[1] - by) - o[2] - br) }
                if (clear >= 1f * dp) { best = Pt(bx, by); break }
                val score = clear - k * 0.5f * dp
                if (score > bestScore) { bestScore = score; best = Pt(bx, by) }
            }
            val spot = best!!
            ball[e.id] = spot
            disc += floatArrayOf(spot.x, spot.y, br)
        }

        // 2. Labels slide off players and balls (up, down, then sideways), never far from where they were put.
        for (t in g.labels) {
            val x = tr.sx(t.x); val y = tr.sy(t.y)
            val hw = s.labelHalfWidth(t.text); val hh = s.labelTextSize() * 0.78f
            if (t.id in pinned || t.rotation != 0f) { rects += floatArrayOf(x - hw, y - hh, x + hw, y + hh); continue }
            val stepY = hh * 2f + 4f * dp; val stepX = hw + 6f * dp
            val tries = arrayOf(
                0f to 0f, 0f to -stepY, 0f to stepY, -stepX to 0f, stepX to 0f,
                -stepX to -stepY, stepX to -stepY, -stepX to stepY, stepX to stepY, 0f to -2f * stepY, 0f to 2f * stepY
            )
            var chosen = Pt(x, y); var least = Float.MAX_VALUE
            for ((ox, oy) in tries) {
                val cx = x + ox; val cy = y + oy
                val hit = rectHits(cx - hw, cy - hh, cx + hw, cy + hh, playerDiscsAndBalls = true)
                if (hit == 0f) { chosen = Pt(cx, cy); least = 0f; break }
                if (hit < least) { least = hit; chosen = Pt(cx, cy) }
            }
            if (chosen.x != x || chosen.y != y) label[t.id] = chosen
            rects += floatArrayOf(chosen.x - hw, chosen.y - hh, chosen.x + hw, chosen.y + hh)
        }

        // 3. Sequence badges: beside the line near its middle, on whichever side is clear of players, items,
        //    labels, other badges and other lines.
        val R = s.seqBadgeR()
        val samples = g.lines.map { l -> FloatArray(LINE_SAMPLES * 2).also { a -> for (k in 0 until LINE_SAMPLES) { val q = at(l, tr, (k + 0.5f) / LINE_SAMPLES); a[k * 2] = q.x; a[k * 2 + 1] = q.y } } }
        for ((li, l) in g.lines.withIndex()) {
            if (l.sequenceNumber == null) continue
            val off = R + lineWidthPx(l, s) / 2f + 2.5f * dp
            var best: Pt? = null; var bestClear = -Float.MAX_VALUE
            loop@ for (t in BADGE_T) {
                val p = at(l, tr, t); val tan = tangent(l, tr, t)
                val tn = hypot(tan.x, tan.y).coerceAtLeast(0.001f)
                val nx = -tan.y / tn; val ny = tan.x / tn
                for (side in SIDES) {
                    val bx = p.x + nx * off * side; val by = p.y + ny * off * side
                    var clear = Float.MAX_VALUE
                    for (o in disc) clear = min(clear, hypot(o[0] - bx, o[1] - by) - o[2] - R)
                    for (rc in rects) clear = min(clear, rectDist(rc, bx, by) - R)
                    for ((lj, a) in samples.withIndex()) {
                        if (lj == li) continue
                        for (k in 0 until LINE_SAMPLES) clear = min(clear, hypot(a[k * 2] - bx, a[k * 2 + 1] - by) - R - 2f * dp)
                    }
                    if (clear >= 3f * dp) { best = Pt(bx, by); break@loop }
                    if (clear > bestClear) { bestClear = clear; best = Pt(bx, by) }
                }
            }
            val spot = best ?: continue
            badge[l.id] = spot
            disc += floatArrayOf(spot.x, spot.y, R)
        }
        return this
    }

    /** Total overlap depth of a rect with player and ball discs (0 = clear). */
    private val probe = FloatArray(4)

    private fun rectHits(l: Float, t: Float, r: Float, b: Float, playerDiscsAndBalls: Boolean): Float {
        var sum = 0f
        probe[0] = l; probe[1] = t; probe[2] = r; probe[3] = b
        for (o in disc) {
            val d = rectDist(probe, o[0], o[1])
            if (d < o[2]) sum += o[2] - d
        }
        return sum
    }

    private fun rectDist(rc: FloatArray, x: Float, y: Float): Float {
        val dx = max(max(rc[0] - x, 0f), x - rc[2]); val dy = max(max(rc[1] - y, 0f), y - rc[3])
        return hypot(dx, dy)
    }

    private fun at(l: Line, tr: ViewTransform, t: Float): Pt {
        val u = 1f - t
        val x0 = tr.sx(l.startX); val y0 = tr.sy(l.startY); val x2 = tr.sx(l.endX); val y2 = tr.sy(l.endY)
        if (l.controlX == null || l.controlY == null) return Pt(x0 + (x2 - x0) * t, y0 + (y2 - y0) * t)
        val x1 = tr.sx(l.controlX); val y1 = tr.sy(l.controlY)
        return Pt(u * u * x0 + 2f * u * t * x1 + t * t * x2, u * u * y0 + 2f * u * t * y1 + t * t * y2)
    }

    private fun tangent(l: Line, tr: ViewTransform, t: Float): Pt {
        val x0 = tr.sx(l.startX); val y0 = tr.sy(l.startY); val x2 = tr.sx(l.endX); val y2 = tr.sy(l.endY)
        if (l.controlX == null || l.controlY == null) return Pt(x2 - x0, y2 - y0)
        val x1 = tr.sx(l.controlX); val y1 = tr.sy(l.controlY); val u = 1f - t
        return Pt(2f * u * (x1 - x0) + 2f * t * (x2 - x1), 2f * u * (y1 - y0) + 2f * t * (y2 - y1))
    }

    companion object {
        private const val LINE_SAMPLES = 12
        private val BADGE_T = floatArrayOf(0.5f, 0.42f, 0.58f, 0.34f, 0.66f, 0.26f, 0.74f)
        private val SIDES = floatArrayOf(-1f, 1f)
        private val BALL_TURNS = floatArrayOf(0f, 0.7f, -0.7f, 1.4f, -1.4f, 2.2f, -2.2f, 3.14159f)
    }
}
