package com.openpitchai.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a Tidy pass changed, so the UI can say it in words ("Aligned 6 cones, snapped 2 arrows"). */
data class TidyReport(
    val graphic: Graphic,
    val conesAligned: Int = 0,
    val playersAligned: Int = 0,
    val linesStraightened: Int = 0,
    val arrowsSnapped: Int = 0,
    val pulledOnPitch: Int = 0,
    val playersSpread: Int = 0,
    val arrowsRerouted: Int = 0,
    /** Set when the space is too small for the headcount at the app's spacing. */
    val crowdedNote: String? = null
) {
    val changed get() = conesAligned + playersAligned + linesStraightened + arrowsSnapped + pulledOnPitch + playersSpread + arrowsRerouted > 0

    fun summary(): String {
        val parts = buildList {
            if (conesAligned > 0) add("lined up ${plural(conesAligned, "cone")}")
            if (playersAligned > 0) add("straightened ${plural(playersAligned, "player")} into lines")
            if (arrowsSnapped > 0) add("reconnected ${plural(arrowsSnapped, "arrow")} to players")
            if (linesStraightened > 0) add("straightened ${plural(linesStraightened, "line")}")
            if (pulledOnPitch > 0) add("brought ${plural(pulledOnPitch, "item")} back onto the pitch")
            if (playersSpread > 0) add("gave ${plural(playersSpread, "player")} room")
            if (arrowsRerouted > 0) add("bent ${plural(arrowsRerouted, "arrow")} around players")
        }
        val base = if (parts.isEmpty()) "Already tidy: nothing to change." else parts.joinToString(", ").replaceFirstChar { it.uppercase() } + "."
        return if (crowdedNote != null) "$base $crowdedNote" else base
    }

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"
}

/**
 * Deterministic clean-up for hand-drawn and AI layouts (Handoff 1.2: misplaced cones, uneven spacing,
 * crooked lines, disconnected pass arrows) and the headcount re-balancer. It moves things as little as
 * possible: only near-misses are corrected, and anything clearly placed on purpose is left alone.
 */
object LayoutTidier {
    /** Items within this many yards of a shared row/column are treated as meant to be on it. */
    const val ALIGN_TOLERANCE_YD = 2f
    /** Player lines (back four, a rondo side) are straightened only when this close. */
    const val PLAYER_LINE_TOLERANCE_YD = 1.5f
    /** An arrow end this close to a player is taken to belong to that player. */
    const val ARROW_SNAP_YD = 3f
    /** Lines within this angle of square are made square. */
    const val STRAIGHTEN_DEG = 6f
    /** Cone rows are evened out when their gaps are this uniform already (largest / smallest). */
    const val EVEN_SPACING_RATIO = 1.6f
    /** New players keep at least this far from everyone else when the re-balancer adds them. */
    const val MIN_PLAYER_GAP_YD = 2f

    fun tidyGraphic(g: Graphic): Graphic = tidy(g).graphic

    fun tidy(g: Graphic): TidyReport {
        val layout = PitchLayout.of(g)
        val upy = layout.upy
        val eps = 0.05f * upy

        // ---- 1. Markers (cones, discs, poles): shared rows and columns, then even spacing along them.
        val markerTypes = setOf(EquipmentType.CONE, EquipmentType.DISC_MARKER, EquipmentType.POLE)
        val markers = g.equipment.filter { it.type in markerTypes && it.attachedToPlayerId == null }
        val mx = HashMap<String, Float>(); val my = HashMap<String, Float>()
        markers.forEach { mx[it.id] = it.x; my[it.id] = it.y }
        alignAxis(markers.map { it.id }, my, mx, ALIGN_TOLERANCE_YD * upy, snapStep = 0.5f * upy, origin = layout.top)
        alignAxis(markers.map { it.id }, mx, my, ALIGN_TOLERANCE_YD * upy, snapStep = 0.5f * upy, origin = layout.left)
        evenOut(markers.map { it.id }, mx, my, 0.25f * upy)
        evenOut(markers.map { it.id }, my, mx, 0.25f * upy)

        // ---- 2. Players: same-team lines across the pitch (a back four, a rondo side) made straight.
        val px = HashMap<String, Float>(); val py = HashMap<String, Float>()
        g.players.forEach { px[it.id] = it.x; py[it.id] = it.y }
        val depth = if (g.isHorizontalPitch) px else py          // the coordinate a "line across the pitch" shares
        val across = if (g.isHorizontalPitch) py else px
        for (team in Team.entries) {
            if (team == Team.GOALKEEPER) continue
            alignAxis(g.players.filter { it.team == team }.map { it.id }, depth, across, PLAYER_LINE_TOLERANCE_YD * upy, snapStep = 0f, origin = 0f)
        }
        // Linked units (defensive chains) always share a line when they are within the wider tolerance.
        g.players.mapNotNull { it.linkedUnitId }.distinct().forEach { unit ->
            alignAxis(g.players.filter { it.linkedUnitId == unit }.map { it.id }, depth, across, ALIGN_TOLERANCE_YD * upy, snapStep = 0f, origin = 0f)
        }

        // ---- 3. Pull anything that wandered off the pitch back on (half a yard inside the lines).
        val inset = 0.5f * upy
        var pulled = 0
        fun inX(v: Float) = v.coerceIn(layout.left + inset, layout.right - inset)
        fun inY(v: Float) = v.coerceIn(layout.top + inset, layout.bottom - inset)
        for (id in px.keys.toList()) {
            val nx = inX(px.getValue(id)); val ny = inY(py.getValue(id))
            if (abs(nx - px.getValue(id)) > eps || abs(ny - py.getValue(id)) > eps) pulled++
            px[id] = nx; py[id] = ny
        }
        for (id in mx.keys.toList()) {
            val nx = inX(mx.getValue(id)); val ny = inY(my.getValue(id))
            if (abs(nx - mx.getValue(id)) > eps || abs(ny - my.getValue(id)) > eps) pulled++
            mx[id] = nx; my[id] = ny
        }

        val players = g.players.map { it.copy(x = px.getValue(it.id), y = py.getValue(it.id)) }
        val equipment = g.equipment.map { e ->
            val owner = e.attachedToPlayerId?.let { id -> g.players.firstOrNull { it.id == id } }
            when {
                owner != null -> e.copy(
                    x = (e.x + px.getValue(owner.id) - owner.x).coerceIn(0f, 1000f),
                    y = (e.y + py.getValue(owner.id) - owner.y).coerceIn(0f, 1000f)
                )
                e.id in mx -> e.copy(x = mx.getValue(e.id), y = my.getValue(e.id))
                else -> e
            }
        }
        val conesAligned = markers.count { abs(mx.getValue(it.id) - it.x) > eps || abs(my.getValue(it.id) - it.y) > eps }
        val playersAligned = g.players.count { abs(px.getValue(it.id) - it.x) > eps || abs(py.getValue(it.id) - it.y) > eps }

        // ---- 4. Lines: ends follow the player they belong to, near-misses reconnect, near-square lines go square.
        var snapped = 0; var straightened = 0
        val snapR = ARROW_SNAP_YD * upy
        val attached = 0.6f * upy
        fun ownerOf(x: Float, y: Float, radius: Float): Player? =
            g.players.map { it to hypot(it.x - x, it.y - y) }.filter { it.second <= radius }.minByOrNull { it.second }?.first

        val lines = g.lines.map { l ->
            var sx = l.startX; var sy = l.startY; var ex = l.endX; var ey = l.endY
            var startFixed = false; var endFixed = false
            // A plain line (boundary, offside line, gate) is a marking: it never reattaches to a player.
            val plain = l.isPlain()
            if (!plain) ownerOf(l.startX, l.startY, snapR)?.let { p ->
                if (hypot(p.x - l.startX, p.y - l.startY) > attached) snapped++
                sx = px.getValue(p.id); sy = py.getValue(p.id); startFixed = true
            }
            // Passes and shots end on a team-mate / target; runs and dribbles end in space and keep their end.
            val endSnaps = l.style == LineStyle.SOLID_PASS || l.style == LineStyle.TRANSITION_COUNTER
            val endOwner = if (plain) null else ownerOf(l.endX, l.endY, if (endSnaps) snapR else attached)
            if (endOwner != null && hypot(endOwner.x - sx, endOwner.y - sy) > attached) {
                if (hypot(endOwner.x - l.endX, endOwner.y - l.endY) > attached) snapped++
                ex = px.getValue(endOwner.id); ey = py.getValue(endOwner.id); endFixed = true
            }
            var cx = l.controlX; var cy = l.controlY
            if (cx != null && cy != null) {
                // Keep the bend with the moved ends; drop it when it is practically straight.
                cx += ((sx - l.startX) + (ex - l.endX)) / 2f; cy += ((sy - l.startY) + (ey - l.endY)) / 2f
                val mid = GraphicOps.curveMid(l.copy(startX = sx, startY = sy, endX = ex, endY = ey, controlX = cx, controlY = cy))
                if (distToSegment(mid.x, mid.y, sx, sy, ex, ey) < 0.4f * upy) { cx = null; cy = null; straightened++ }
            } else if (!(startFixed && endFixed)) {
                val deg = Math.toDegrees(atan2((ey - sy).toDouble(), (ex - sx).toDouble())).toFloat()
                val off = ((deg % 90f) + 90f) % 90f
                val nearSquare = off < STRAIGHTEN_DEG || off > 90f - STRAIGHTEN_DEG
                if (nearSquare && off > 0.3f && off < 89.7f) {
                    val horizontal = abs(ex - sx) >= abs(ey - sy)
                    if (!endFixed) { if (horizontal) ey = sy else ex = sx } else { if (horizontal) sy = ey else sx = ex }
                    straightened++
                }
            }
            l.copy(startX = sx, startY = sy, endX = ex, endY = ey, controlX = cx, controlY = cy)
        }

        // ---- 5. Spacing: nobody stacked, no arrow through a player (the same rules generated drills follow).
        val (spaced, sp) = Spacing.enforce(Codec.sanitize(g.copy(players = players, equipment = equipment, lines = lines)))
        return TidyReport(
            graphic = spaced,
            playersSpread = sp.spread, arrowsRerouted = sp.rerouted, crowdedNote = sp.note,
            conesAligned = conesAligned,
            playersAligned = playersAligned,
            linesStraightened = straightened,
            arrowsSnapped = snapped,
            pulledOnPitch = pulled
        )
    }

    /**
     * Groups [ids] whose [coord] values chain within [tolerance] and moves each group onto its mean
     * (optionally snapped to [snapStep] from [origin], e.g. half-yards from the touchline). A group whose members
     * sit side by side on the [other] axis (a two-cone gate, a pair of players) is left alone: aligning it would
     * stack them on top of each other.
     */
    private fun alignAxis(ids: List<String>, coord: HashMap<String, Float>, other: HashMap<String, Float>, tolerance: Float, snapStep: Float, origin: Float) {
        if (ids.size < 2) return
        val sorted = ids.sortedBy { coord.getValue(it) }
        var group = arrayListOf(sorted.first())
        fun flush() {
            if (group.size >= 2) {
                val values = group.map { coord.getValue(it) }
                val stacked = group.indices.any { i -> (i + 1 until group.size).any { j -> kotlin.math.abs(other.getValue(group[i]) - other.getValue(group[j])) < tolerance } }
                if (values.max() - values.min() <= tolerance * 1.5f && !stacked) {
                    var mean = values.average().toFloat()
                    if (snapStep > 0f) mean = origin + ((mean - origin) / snapStep).roundToInt() * snapStep
                    group.forEach { coord[it] = mean }
                }
            }
        }
        for (i in 1 until sorted.size) {
            if (coord.getValue(sorted[i]) - coord.getValue(sorted[i - 1]) <= tolerance) group += sorted[i]
            else { flush(); group = arrayListOf(sorted[i]) }
        }
        flush()
    }

    /** Within each row (same [across] value), spreads 3+ items evenly along [along] when they are nearly even already. */
    private fun evenOut(ids: List<String>, along: HashMap<String, Float>, across: HashMap<String, Float>, minFix: Float) {
        ids.groupBy { across.getValue(it) }.values.filter { it.size >= 3 }.forEach { row ->
            val sorted = row.sortedBy { along.getValue(it) }
            val gaps = sorted.zipWithNext { a, b -> along.getValue(b) - along.getValue(a) }
            if (gaps.min() <= 0f || gaps.max() / gaps.min() > EVEN_SPACING_RATIO) return@forEach
            val first = along.getValue(sorted.first()); val last = along.getValue(sorted.last())
            val step = (last - first) / (sorted.size - 1)
            if (gaps.all { abs(it - step) < minFix }) return@forEach
            sorted.forEachIndexed { i, id -> along[id] = first + step * i }
        }
    }

    private fun distToSegment(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 <= 1e-6f) return hypot(x - ax, y - ay)
        val t = (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(x - (ax + t * dx), y - (ay + t * dy))
    }

    fun mirrorHorizontal(g: Graphic) = GraphicOps.mirrorX(g)
    fun mirrorVertical(g: Graphic) = GraphicOps.mirrorY(g)

    // ---- headcount re-balancer ----

    /**
     * Changes the number of players to [target] the way a coach would: goalkeepers stay, the two sides keep
     * their ratio (8v8 at 16 becomes 7v7 at 14), the most crowded player on a side goes first, and new players
     * take the biggest open space in their side's area. Arrows that belonged to a removed player go with them.
     */
    fun rebalanceHeadcount(g: Graphic, target: Int): Graphic {
        val goal = target.coerceIn(0, 40)
        if (g.players.size == goal) return g
        if (g.players.isEmpty()) return addPlayers(g, mapOf(Team.HOME to (goal + 1) / 2, Team.AWAY to goal / 2))

        val keepers = g.players.count { it.team == Team.GOALKEEPER }
        val counts = Team.entries.filter { it != Team.GOALKEEPER }.associateWith { t -> g.players.count { it.team == t } }
        val outfieldNow = counts.values.sum()
        val outfieldGoal = (goal - keepers).coerceAtLeast(0)
        if (goal < keepers) {
            // Only keepers would remain: drop outfield players and the surplus keepers.
            val removed = g.players.filter { it.team != Team.GOALKEEPER }.map { it.id } +
                g.players.filter { it.team == Team.GOALKEEPER }.drop(goal).map { it.id }
            return removePlayers(g, removed.toSet())
        }

        // Neutrals stay unless the two sides would have to give up their last players.
        val neutrals = counts.getValue(Team.NEUTRAL)
        val sides = listOf(Team.HOME, Team.AWAY)
        val sideNow = sides.sumOf { counts.getValue(it) }
        val keepNeutrals = if (outfieldGoal - neutrals >= sides.count { counts.getValue(it) > 0 }) neutrals else max(0, outfieldGoal - sides.count { counts.getValue(it) > 0 })
        val sideGoal = outfieldGoal - keepNeutrals
        val desired = HashMap<Team, Int>()
        desired[Team.NEUTRAL] = keepNeutrals
        if (sideNow == 0) {
            desired[Team.HOME] = (sideGoal + 1) / 2; desired[Team.AWAY] = sideGoal / 2
        } else {
            // Largest-remainder rounding keeps the ratio (5v2 -> 7 players stays 5v2; 8v8 -> 14 is 7v7).
            val exact = sides.associateWith { counts.getValue(it).toFloat() * sideGoal / sideNow }
            sides.forEach { desired[it] = floor(exact.getValue(it)).toInt() }
            var left = sideGoal - sides.sumOf { desired.getValue(it) }
            sides.sortedByDescending { exact.getValue(it) - floor(exact.getValue(it)) }.forEach { if (left > 0) { desired[it] = desired.getValue(it) + 1; left-- } }
            // A side that had players keeps at least one while there is room.
            sides.filter { counts.getValue(it) > 0 && desired.getValue(it) == 0 && sideGoal >= 2 }.forEach { t ->
                val donor = sides.maxBy { desired.getValue(it) }
                if (desired.getValue(donor) > 1) { desired[donor] = desired.getValue(donor) - 1; desired[t] = 1 }
            }
        }
        if (outfieldNow == outfieldGoal && desired.all { (t, n) -> counts.getValue(t) == n }) return g

        var out = g
        val removeIds = HashSet<String>()
        for (t in listOf(Team.HOME, Team.AWAY, Team.NEUTRAL)) {
            var extra = counts.getValue(t) - desired.getValue(t)
            while (extra > 0) {
                val team = out.players.filter { it.team == t && it.id !in removeIds }
                val carrier = out.equipment.filter { GraphicOps.isBall(it) }.mapNotNull { it.attachedToPlayerId }.toSet()
                val pick = team.sortedWith(
                    compareBy<Player>({ it.id in carrier }, { p -> team.filter { it.id != p.id }.minOfOrNull { hypot(it.x - p.x, it.y - p.y) } ?: Float.MAX_VALUE })
                ).first()
                removeIds += pick.id; extra--
            }
        }
        out = removePlayers(out, removeIds)
        val adds = listOf(Team.HOME, Team.AWAY, Team.NEUTRAL).associateWith { t -> (desired.getValue(t) - counts.getValue(t)).coerceAtLeast(0) }
        return addPlayers(out, adds)
    }

    /** Removes [n] players of [team], the most crowded first (the ball carrier last). */
    fun removeFromTeam(g: Graphic, team: Team, n: Int): Graphic {
        val ids = HashSet<String>()
        val carrier = g.equipment.filter { GraphicOps.isBall(it) }.mapNotNull { it.attachedToPlayerId }.toSet()
        repeat(n) {
            val mates = g.players.filter { it.team == team && it.id !in ids }
            mates.sortedWith(compareBy<Player>({ it.id in carrier }, { p -> mates.filter { it.id != p.id }.minOfOrNull { hypot(it.x - p.x, it.y - p.y) } ?: Float.MAX_VALUE }))
                .firstOrNull()?.let { ids += it.id }
        }
        return removePlayers(g, ids)
    }

    private fun removePlayers(g: Graphic, ids: Set<String>): Graphic {
        if (ids.isEmpty()) return g
        val upy = PitchLayout.of(g).upy
        val gone = g.players.filter { it.id in ids }
        val stays = g.players.filter { it.id !in ids }
        fun onGone(x: Float, y: Float) = gone.any { hypot(it.x - x, it.y - y) < 0.6f * upy } && stays.none { hypot(it.x - x, it.y - y) < 0.6f * upy }
        val orphanLines = g.lines.filter { onGone(it.startX, it.startY) || onGone(it.endX, it.endY) }.map { it.id }
        return GraphicOps.delete(g, ids + orphanLines)
    }

    /** Adds players per team at the most open spot of each team's area (inside the drill's zone when there is one). */
    fun addPlayers(g: Graphic, perTeam: Map<Team, Int>): Graphic {
        val layout = PitchLayout.of(g)
        val upy = layout.upy
        val pitch = Bounds(layout.left, layout.top, layout.right, layout.bottom)
        val box = drillArea(g)
        // Inside a marked area new players stand clear of its lines (like rondo defenders); on open grass 0.8 yd in.
        val inset = if (box != null) (min(box.maxX - box.minX, box.maxY - box.minY) / upy * 0.18f).coerceIn(0.8f, 2.5f) * upy else 0.8f * upy
        val area = (box ?: pitch).let { b -> Bounds(b.minX + inset, b.minY + inset, b.maxX - inset, b.maxY - inset) }
        fun edgeDist(p: Player, b: Bounds) = minOf(abs(p.x - b.minX), abs(p.x - b.maxX), abs(p.y - b.minY), abs(p.y - b.maxY))
        val step = 0.5f * upy
        var out = g
        for ((team, n) in perTeam) repeat(n) {
            val mates = out.players.filter { it.team == team }
            // A team that stands on the area's lines (rondo attackers, end-zone targets) gets its new player on the lines too.
            val candidates = if (box != null && mates.size >= 2 && mates.all { edgeDist(it, box) <= 1.2f * upy }) {
                val pts = ArrayList<Pt>()
                var x = box.minX; while (x <= box.maxX) { pts += Pt(x, box.minY); pts += Pt(x, box.maxY); x += step }
                var y = box.minY; while (y <= box.maxY) { pts += Pt(box.minX, y); pts += Pt(box.maxX, y); y += step }
                pts
            } else {
                // Prefer the team's own region (its players' box, grown by 4 yd), falling back to the whole area.
                val region = if (mates.size >= 2) Bounds(
                    max(area.minX, mates.minOf { it.x } - 4 * upy), max(area.minY, mates.minOf { it.y } - 4 * upy),
                    min(area.maxX, mates.maxOf { it.x } + 4 * upy), min(area.maxY, mates.maxOf { it.y } + 4 * upy)
                ) else area
                val b = if (region.maxX > region.minX && region.maxY > region.minY) region else area
                grid(b, step)
            }
            val spot = openSpot(out, candidates, upy)
            out = GraphicOps.addPlayer(out, team, spot.x, spot.y).first
        }
        // New players follow the same spacing rules as generated drills; the existing ones stay where they are.
        val added = out.players.map { it.id }.toSet() - g.players.map { it.id }.toSet()
        return Spacing.enforce(out, movable = added, reroute = emptySet()).first
    }

    /** The drill area: the biggest zone, else the cones' box (3+ cones), clipped to the pitch; null on open grass. */
    fun drillArea(g: Graphic): Bounds? {
        val layout = PitchLayout.of(g)
        val upy = layout.upy
        val zone = g.zones.maxByOrNull { it.width * it.height }
        val cones = g.equipment.filter { (it.type == EquipmentType.CONE || it.type == EquipmentType.DISC_MARKER) && it.attachedToPlayerId == null }
        val b = when {
            zone != null && zone.width > 4 * upy && zone.height > 4 * upy -> Bounds(zone.x, zone.y, zone.x + zone.width, zone.y + zone.height)
            cones.size >= 3 -> Bounds(cones.minOf { it.x }, cones.minOf { it.y }, cones.maxOf { it.x }, cones.maxOf { it.y })
            else -> return null
        }
        val c = Bounds(max(b.minX, layout.left), max(b.minY, layout.top), min(b.maxX, layout.right), min(b.maxY, layout.bottom))
        return c.takeIf { it.maxX - it.minX > 2 * upy && it.maxY - it.minY > 2 * upy }
    }

    private fun grid(b: Bounds, step: Float): List<Pt> {
        if (b.maxX < b.minX || b.maxY < b.minY) return listOf(Pt((b.minX + b.maxX) / 2f, (b.minY + b.maxY) / 2f))
        val nx = ceil((b.maxX - b.minX) / step).toInt().coerceIn(0, 200)
        val ny = ceil((b.maxY - b.minY) / step).toInt().coerceIn(0, 200)
        return (0..nx).flatMap { i -> (0..ny).map { j -> Pt(min(b.minX + i * step, b.maxX), min(b.minY + j * step, b.maxY)) } }
    }

    /** The candidate farthest from every player, marker and label (ties go to the middle of the candidates). */
    private fun openSpot(g: Graphic, candidates: List<Pt>, upy: Float): Pt {
        val cx = candidates.sumOf { it.x.toDouble() }.toFloat() / candidates.size
        val cy = candidates.sumOf { it.y.toDouble() }.toFloat() / candidates.size
        // Text labels count too (sampled along their width), so a new player never lands on "15 x 15 yd".
        val obstacles = g.players.map { Pt(it.x, it.y) } +
            g.equipment.filter { it.type != EquipmentType.BALL }.map { Pt(it.x, it.y) } +
            g.labels.flatMap { t -> val half = t.text.length * 0.3f * upy; listOf(-1f, -0.5f, 0f, 0.5f, 1f).map { f -> Pt(t.x + f * half, t.y) } }
        if (obstacles.isEmpty()) return candidates.minByOrNull { hypot(it.x - cx, it.y - cy) } ?: Pt(cx, cy)
        var best = candidates.first(); var bestD = -Float.MAX_VALUE
        for (c in candidates) {
            var d = Float.MAX_VALUE
            for (o in obstacles) { val dd = (o.x - c.x) * (o.x - c.x) + (o.y - c.y) * (o.y - c.y); if (dd < d) d = dd }
            // Slight pull to the middle so ties do not all land on an edge.
            val score = sqrt(d) - hypot(c.x - cx, c.y - cy) * 0.05f
            if (score > bestD) { bestD = score; best = c }
        }
        return best
    }
}
