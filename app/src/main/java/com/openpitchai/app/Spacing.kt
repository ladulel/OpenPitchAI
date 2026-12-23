package com.openpitchai.app

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Spacing the app keeps in drills it draws (offline parser, agent replies, the headcount re-balancer and Tidy).
 * Distances are in yards. They are derived from how big a player marker looks when the pitch is fitted on a
 * small phone, so a generated drill never shows stacked markers: about 3 yd on a 40 yd grid, more on a half pitch.
 */
data class SpacingRules(val playerGapYd: Float, val coneGapYd: Float, val lineClearYd: Float)

/** What a spacing pass did, and a note for the Ghost Diff when the space is too small for the headcount. */
data class SpacingReport(val spread: Int = 0, val rerouted: Int = 0, val crowded: Boolean = false, val note: String? = null) {
    val changed get() = spread + rerouted > 0
}

object Spacing {
    const val MIN_GAP_YD = DesignTokens.Density.MIN_GAP_YD
    const val MAX_GAP_YD = DesignTokens.Density.MAX_GAP_YD
    /** Reference view (dp): the pitch fitted on a 360dp phone with docked bars, the size the rules are tuned for. */
    const val REF_W = DesignTokens.Density.REF_W
    const val REF_H = DesignTokens.Density.REF_H
    private const val ITERATIONS = 120

    fun rules(g: Graphic): SpacingRules {
        val layout = PitchLayout.of(g)
        val tr = ViewTransform.build(layout, REF_W, REF_H, 1f, 500f, 500f)
        val ppy = layout.upy * tr.k                                   // dp per yard at the reference fit
        val art = pitchArtScale(ppy)                                   // the same shrink the renderer gives big pitches
        // A pawn as drawn: shoulders (x1.05 pawn boost) plus its white rim; then a sliver of grass between two of them.
        val pawnW = 2f * DesignTokens.Item.PLAYER_R * max(1f, DesignTokens.Item.PAWN_SHOULDER_W) * art * 1.05f + 3f
        val marker = pawnW * 1.05f / ppy
        val gap = marker.coerceIn(MIN_GAP_YD, MAX_GAP_YD)
        val cone = ((DesignTokens.Item.PLAYER_R + DesignTokens.Item.CONE_HALF) * art * 1.05f / ppy).coerceIn(1.5f, gap)
        return SpacingRules(gap, cone, max(1.2f, gap * 0.5f))
    }

    /**
     * Applies the rules to a proposal. With a [base] (a patch on the coach's drill) only players the proposal
     * added or moved are spread, and only new or changed lines are rerouted; the coach's own layout stays put.
     */
    fun settle(base: Graphic?, proposal: Graphic): Pair<Graphic, SpacingReport> {
        if (base == null || base.isEmpty) return enforce(proposal)
        val upy = PitchLayout.of(proposal).upy
        val was = base.players.associateBy { it.id }
        val movable = proposal.players.filter { p -> was[p.id]?.let { hypot(it.x - p.x, it.y - p.y) > 0.5f * upy } ?: true }.map { it.id }.toSet()
        val oldLines = base.lines.associateBy { it.id }
        val changedLines = proposal.lines.filter { l -> oldLines[l.id]?.let { it != l } ?: true }.map { it.id }.toSet()
        if (movable.isEmpty() && changedLines.isEmpty()) return proposal to SpacingReport()
        return enforce(proposal, movable, changedLines + linesTouching(proposal, movable, upy))
    }

    /**
     * Spreads players closer than the rules allow (to each other, to cones and to goals), keeping players that
     * started inside the drill [area] inside it, then bends arrows that pass through a player around it.
     * [movable] null means every player may move; [reroute] null means every line may bend.
     */
    fun enforce(
        g: Graphic, movable: Set<String>? = null, reroute: Set<String>? = null,
        area: Bounds? = LayoutTidier.drillArea(g), widened: Boolean = false
    ): Pair<Graphic, SpacingReport> {
        if (g.players.isEmpty() && g.lines.isEmpty()) return g to SpacingReport()
        val layout = PitchLayout.of(g)
        val upy = layout.upy
        val r = rules(g)
        val gap = r.playerGapYd * upy
        val inset = 0.5f * upy
        val pitch = Bounds(layout.left + inset, layout.top + inset, layout.right - inset, layout.bottom - inset)
        val n = g.players.size
        val xs = FloatArray(n) { g.players[it].x }
        val ys = FloatArray(n) { g.players[it].y }
        val can = BooleanArray(n) { movable == null || g.players[it].id in movable }
        // Players that start in the drill area stay in it (its lines plus a yard, so perimeter players keep their spot).
        val bound = Array(n) { i ->
            if (area != null && inside(area, xs[i], ys[i], 1f * upy))
                Bounds(max(area.minX - upy, pitch.minX), max(area.minY - upy, pitch.minY), min(area.maxX + upy, pitch.maxX), min(area.maxY + upy, pitch.maxY))
            else pitch
        }
        val obstacles = g.equipment.filter { it.attachedToPlayerId == null && !GraphicOps.isBall(it) && it.type != EquipmentType.AGILITY_LADDER }
        fun need(e: Equipment, p: Player): Float {
            if (p.team == Team.GOALKEEPER && (e.type == EquipmentType.GOAL_FULL || e.type == EquipmentType.GOAL_MINI)) return 0f
            val extraYd = when (e.type) {
                EquipmentType.GOAL_FULL -> 4f; EquipmentType.GOAL_MINI -> 1.5f; EquipmentType.HURDLE -> 1.25f
                EquipmentType.REBOUNDER -> 1.5f; EquipmentType.MANNEQUIN, EquipmentType.COACH -> 0.5f
                else -> 0f
            }
            return r.coneGapYd * upy + extraYd * upy * 0.8f
        }
        val cx = (area?.let { (it.minX + it.maxX) / 2f }) ?: ((layout.left + layout.right) / 2f)
        val cy = (area?.let { (it.minY + it.maxY) / 2f }) ?: ((layout.top + layout.bottom) / 2f)

        for (round in 0 until ITERATIONS) {
            var worst = 0f
            for (i in 0 until n) for (j in i + 1 until n) {
                if (!can[i] && !can[j]) continue
                var dx = xs[j] - xs[i]; var dy = ys[j] - ys[i]
                var d = hypot(dx, dy)
                if (d >= gap) continue
                if (d < 0.01f * upy) {
                    // Stacked: split them along a stable direction (by index) so the result is deterministic.
                    val a = (i * 2.399963f + j * 0.7f); dx = kotlin.math.cos(a); dy = kotlin.math.sin(a); d = 1f
                }
                val push = gap - hypot(xs[j] - xs[i], ys[j] - ys[i]).coerceAtLeast(0f)
                worst = max(worst, push)
                val ux = dx / d; val uy = dy / d
                val (wi, wj) = when { can[i] && can[j] -> 0.5f to 0.5f; can[i] -> 1f to 0f; else -> 0f to 1f }
                xs[i] -= ux * push * wi; ys[i] -= uy * push * wi
                xs[j] += ux * push * wj; ys[j] += uy * push * wj
            }
            for (i in 0 until n) {
                if (!can[i]) continue
                val p = g.players[i]
                for (e in obstacles) {
                    val req = need(e, p); if (req <= 0f) continue
                    var dx = xs[i] - e.x; var dy = ys[i] - e.y
                    var d = hypot(dx, dy)
                    if (d >= req) continue
                    if (d < 0.01f * upy) { dx = xs[i] - cx; dy = ys[i] - cy; d = hypot(dx, dy); if (d < 0.01f) { dx = 0f; dy = 1f; d = 1f } }
                    val push = req - hypot(xs[i] - e.x, ys[i] - e.y)
                    worst = max(worst, push)
                    xs[i] += dx / d * push; ys[i] += dy / d * push
                }
                val b = bound[i]
                xs[i] = xs[i].coerceIn(b.minX, b.maxX); ys[i] = ys[i].coerceIn(b.minY, b.maxY)
            }
            if (worst < 0.02f * upy) break
        }

        // A new player boxed in by players that may not move: let just its neighbours make room, once.
        if (movable != null && !widened) {
            val stuck = (0 until n).filter { i -> can[i] && (0 until n).any { j -> j != i && hypot(xs[j] - xs[i], ys[j] - ys[i]) < gap * 0.9f } }
            if (stuck.isNotEmpty()) {
                val near = g.players.filter { p -> stuck.any { i -> hypot(p.x - xs[i], p.y - ys[i]) < gap * 1.6f } }.map { it.id }
                return enforce(g, movable + near, reroute, area, widened = true)
            }
        }

        // Moved players take their ball and the ends of their arrows with them.
        val delta = HashMap<String, Pt>()
        var spread = 0
        for (i in 0 until n) {
            val p = g.players[i]
            val dx = xs[i] - p.x; val dy = ys[i] - p.y
            if (abs(dx) > 0.01f || abs(dy) > 0.01f) delta[p.id] = Pt(dx, dy)
            if (hypot(dx, dy) > 0.3f * upy) spread++
        }
        val players = g.players.mapIndexed { i, p -> if (p.id in delta) p.copy(x = xs[i], y = ys[i]) else p }
        val equipment = g.equipment.map { e ->
            val d = e.attachedToPlayerId?.let { delta[it] } ?: return@map e
            e.copy(x = (e.x + d.x).coerceIn(0f, 1000f), y = (e.y + d.y).coerceIn(0f, 1000f))
        }
        val owner = 1.2f * upy
        fun shiftAt(x: Float, y: Float): Pt? = g.players.filter { it.id in delta && hypot(it.x - x, it.y - y) <= owner }
            .minByOrNull { hypot(it.x - x, it.y - y) }?.let { delta[it.id] }
        var lines = g.lines.map { l ->
            val ds = shiftAt(l.startX, l.startY); val de = shiftAt(l.endX, l.endY)
            if (ds == null && de == null) l else {
                val sx = ds?.x ?: 0f; val sy = ds?.y ?: 0f; val ex = de?.x ?: 0f; val ey = de?.y ?: 0f
                l.copy(
                    startX = l.startX + sx, startY = l.startY + sy, endX = l.endX + ex, endY = l.endY + ey,
                    controlX = l.controlX?.plus((sx + ex) / 2f), controlY = l.controlY?.plus((sy + ey) / 2f)
                )
            }
        }
        var out = g.copy(players = players, equipment = equipment, lines = lines)

        // Arrows that cross a player bend around it.
        var rerouted = 0
        val clear = r.lineClearYd * upy
        lines = out.lines.map { l ->
            if (reroute != null && l.id !in reroute) return@map l
            val blocker = blockerOf(out, l, clear, gap) ?: return@map l
            bendAround(out, l, blocker, clear, gap)?.also { rerouted++ } ?: l
        }
        out = out.copy(lines = lines)

        // Crowding: a headcount the space cannot hold at this spacing, or pairs still too close after spreading.
        var crowded = false
        var note: String? = null
        val boxed = (0 until n).filter { area != null && bound[it] !== pitch && can[it] }
        if (area != null && boxed.isNotEmpty()) {
            val wYd = (area.maxX - area.minX) / upy; val hYd = (area.maxY - area.minY) / upy
            val cap = (floor(wYd / r.playerGapYd).toInt() + 1) * (floor(hYd / (r.playerGapYd * 0.866f)).toInt() + 1)
            val inArea = (0 until n).count { bound[it] !== pitch }
            if (inArea > cap) {
                crowded = true
                note = "Tight for space: $inArea players in ${size(wYd, g.displayUnit)} x ${size(hYd, g.displayUnit)} ${g.displayUnit.short} " +
                    "can't keep ${size(r.playerGapYd, g.displayUnit)} ${g.displayUnit.short} apart. A bigger area or fewer players would read better."
            }
        }
        if (!crowded) {
            val tight = closestPair(out.players.filter { movable == null || it.id in movable || out.players.size < 2 }, out.players)
            if (tight != null && tight < 0.85f * gap) {
                crowded = true
                note = "Tight for space: some players stand closer than ${size(r.playerGapYd, g.displayUnit)} ${g.displayUnit.short}. " +
                    "A bigger area or fewer players would read better."
            }
        }
        return out to SpacingReport(spread, rerouted, crowded, note)
    }

    private fun size(yd: Float, unit: MeasurementUnit) = (yd * unit.perYard).roundToInt()

    private fun inside(b: Bounds, x: Float, y: Float, slack: Float) =
        x >= b.minX - slack && x <= b.maxX + slack && y >= b.minY - slack && y <= b.maxY + slack

    private fun linesTouching(g: Graphic, ids: Set<String>, upy: Float): Set<String> {
        if (ids.isEmpty()) return emptySet()
        val ps = g.players.filter { it.id in ids }
        return g.lines.filter { l -> ps.any { hypot(it.x - l.startX, it.y - l.startY) < 1.2f * upy || hypot(it.x - l.endX, it.y - l.endY) < 1.2f * upy } }
            .map { it.id }.toSet()
    }

    /** Smallest distance (world units) from any of [subject] to any other player, or null with fewer than two. */
    private fun closestPair(subject: List<Player>, all: List<Player>): Float? {
        var best: Float? = null
        for (a in subject) for (b in all) if (a.id != b.id) {
            val d = hypot(a.x - b.x, a.y - b.y); if (best == null || d < best) best = d
        }
        return best
    }

    // ---- lines ----

    private fun point(l: Line, t: Float, cxo: Float? = l.controlX, cyo: Float? = l.controlY): Pt {
        val u = 1f - t
        return if (cxo == null || cyo == null) Pt(l.startX + (l.endX - l.startX) * t, l.startY + (l.endY - l.startY) * t)
        else Pt(u * u * l.startX + 2f * u * t * cxo + t * t * l.endX, u * u * l.startY + 2f * u * t * cyo + t * t * l.endY)
    }

    /** Players at a line's ends are its passer and receiver, not obstacles. */
    private fun ends(g: Graphic, l: Line, gap: Float): Set<String> =
        g.players.filter { hypot(it.x - l.startX, it.y - l.startY) < gap * 0.6f || hypot(it.x - l.endX, it.y - l.endY) < gap * 0.6f }.map { it.id }.toSet()

    private fun clearance(g: Graphic, l: Line, skip: Set<String>, cx: Float?, cy: Float?): Pair<Player?, Float> {
        var worst: Player? = null; var best = Float.MAX_VALUE
        for (p in g.players) {
            if (p.id in skip) continue
            for (k in 1..24) {
                val q = point(l, k / 25f, cx, cy)
                val d = hypot(q.x - p.x, q.y - p.y)
                if (d < best) { best = d; worst = p }
            }
        }
        return worst to best
    }

    private fun blockerOf(g: Graphic, l: Line, clear: Float, gap: Float): Player? {
        val (p, d) = clearance(g, l, ends(g, l, gap), l.controlX, l.controlY)
        return if (p != null && d < clear) p else null
    }

    /** Bends [l] (a quadratic through a control point) far enough to clear every player, preferring the side away from [blocker]. */
    private fun bendAround(g: Graphic, l: Line, blocker: Player, clear: Float, gap: Float): Line? {
        val dx = l.endX - l.startX; val dy = l.endY - l.startY
        val len = hypot(dx, dy); if (len < 1f) return null
        val nx = -dy / len; val ny = dx / len
        val mx = (l.startX + l.endX) / 2f; val my = (l.startY + l.endY) / 2f
        val side = if ((blocker.x - mx) * nx + (blocker.y - my) * ny > 0f) -1f else 1f
        val skip = ends(g, l, gap)
        for (step in 1..10) {
            val dev = clear * 0.75f * step
            for (s in floatArrayOf(side, -side)) {
                val cx = mx + nx * s * dev * 2f; val cy = my + ny * s * dev * 2f
                if (cx !in 0f..1000f || cy !in 0f..1000f) continue
                val (_, d) = clearance(g, l, skip, cx, cy)
                if (d >= clear) return l.copy(controlX = cx, controlY = cy)
            }
        }
        return null
    }

    /** Arrows that still pass within [Spacing.rules] clearance of a player that is neither end. For tests and checks. */
    fun linesThroughPlayers(g: Graphic): Int {
        val upy = PitchLayout.of(g).upy; val r = rules(g)
        return g.lines.count { blockerOf(g, it, r.lineClearYd * upy * 0.98f, r.playerGapYd * upy) != null }
    }

    /** Closest distance in yards between two players. */
    fun closestPlayersYd(g: Graphic): Float? = closestPair(g.players, g.players)?.let { it / PitchLayout.of(g).upy }
}
