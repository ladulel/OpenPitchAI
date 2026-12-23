package com.openpitchai.app

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class Pt(val x: Float, val y: Float)

/** Axis-aligned bounds in world units. */
data class Bounds(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float) {
    val cx get() = (minX + maxX) / 2f
    val cy get() = (minY + maxY) / 2f
}

enum class ElementKind { PLAYER, EQUIPMENT, LINE, ZONE, LABEL }

/**
 * Pure edit operations on a [Graphic]. Every function returns a new graphic, so the editor can
 * snapshot for undo by simply keeping references.
 */
object GraphicOps {
    const val WORLD = 1000f
    private const val CLONE_OFFSET = 36f

    fun kindOf(g: Graphic, id: String): ElementKind? = when {
        g.players.any { it.id == id } -> ElementKind.PLAYER
        g.equipment.any { it.id == id } -> ElementKind.EQUIPMENT
        g.lines.any { it.id == id } -> ElementKind.LINE
        g.zones.any { it.id == id } -> ElementKind.ZONE
        g.labels.any { it.id == id } -> ElementKind.LABEL
        else -> null
    }

    fun existingIds(g: Graphic, ids: Set<String>): Set<String> = ids.filterTo(HashSet()) { kindOf(g, it) != null }

    fun isBall(e: Equipment) = e.type == EquipmentType.BALL

    // ---- creation ----

    /** Smallest free positive number among that team's labels, so numbering is per team and refills gaps. */
    fun nextPlayerLabel(g: Graphic, team: Team): String {
        val used = g.players.filter { it.team == team }.mapNotNull { it.label.toIntOrNull() }.toSet()
        var n = 1
        while (n in used) n++
        return n.toString()
    }

    fun addPlayer(g: Graphic, team: Team, x: Float, y: Float): Pair<Graphic, String> {
        val p = Player(x = x.coord(), y = y.coord(), team = team, label = nextPlayerLabel(g, team))
        return g.copy(players = g.players + p) to p.id
    }

    fun addEquipment(g: Graphic, type: EquipmentType, x: Float, y: Float, colorHex: String? = null, rotation: Float = 0f): Pair<Graphic, String> {
        val e = Equipment(type = type, x = x.coord(), y = y.coord(), colorHex = colorHex, rotation = rotation)
        return g.copy(equipment = g.equipment + e) to e.id
    }

    fun addLine(
        g: Graphic, style: LineStyle, sx: Float, sy: Float, ex: Float, ey: Float,
        colorHex: String? = null, autoNumber: Boolean = false, hasArrow: Boolean = true
    ): Pair<Graphic, String> {
        val seq = if (autoNumber) ((g.lines.mapNotNull { it.sequenceNumber }.maxOrNull() ?: 0) + 1).coerceAtMost(99) else null
        val l = Line(
            style = style, startX = sx.coord(), startY = sy.coord(), endX = ex.coord(), endY = ey.coord(),
            colorHex = colorHex, sequenceNumber = seq, hasArrow = hasArrow,
            strokeWidth = if (hasArrow) DesignTokens.Lines.defaultStroke(style) else DesignTokens.Lines.PLAIN_STROKE
        )
        return g.copy(lines = g.lines + l) to l.id
    }

    fun addZone(g: Graphic, shape: ZoneShape, x0: Float, y0: Float, x1: Float, y1: Float, colorHex: String? = null): Pair<Graphic, String> {
        val left = min(x0, x1).coord()
        val top = min(y0, y1).coord()
        val z = Zone(
            shape = shape, x = left, y = top,
            width = (abs(x1 - x0)).coerceIn(1f, WORLD - left).coerceAtLeast(1f),
            height = (abs(y1 - y0)).coerceIn(1f, WORLD - top).coerceAtLeast(1f),
            colorHex = colorHex
        )
        return g.copy(zones = g.zones + z) to z.id
    }

    fun addLabel(g: Graphic, x: Float, y: Float, text: String): Pair<Graphic, String> {
        val l = Label(x = x.coord(), y = y.coord(), text = text.take(200))
        return g.copy(labels = g.labels + l) to l.id
    }

    /**
     * Four cones on the corners of the box dragged from (x0, y0) to (x1, y1): the "Cone Box" gesture.
     * Returns the graphic and the new cone ids.
     */
    fun addConeBox(g: Graphic, x0: Float, y0: Float, x1: Float, y1: Float, colorHex: String? = null): Pair<Graphic, List<String>> {
        val corners = listOf(Pt(x0, y0), Pt(x1, y0), Pt(x1, y1), Pt(x0, y1))
        val cones = corners.map { Equipment(type = EquipmentType.CONE, x = it.x.coord(), y = it.y.coord(), colorHex = colorHex) }
        return g.copy(equipment = g.equipment + cones) to cones.map { it.id }
    }

    /**
     * Rotation for a goal dropped at (x, y) so its mouth faces the middle of the pitch along the
     * pitch's length: a goal in the top half of a vertical pitch opens downwards (0), one in the
     * bottom half upwards (180); on a horizontal pitch left half opens right (-90), right half left (90).
     */
    fun goalRotationFor(horizontal: Boolean, x: Float, y: Float): Float =
        if (horizontal) (if (x <= WORLD / 2f) -90f else 90f) else (if (y <= WORLD / 2f) 0f else 180f)

    /** [ids] plus every player that shares a linked unit with a player in [ids], so a unit moves as one block. */
    fun expandUnits(g: Graphic, ids: Set<String>): Set<String> {
        val units = g.players.filter { it.id in ids }.mapNotNull { it.linkedUnitId }.toSet()
        if (units.isEmpty()) return ids
        return ids + g.players.filter { it.linkedUnitId in units }.map { it.id }
    }

    fun setPlayerLabel(g: Graphic, id: String, label: String): Graphic =
        g.copy(players = g.players.map { if (it.id == id) it.copy(label = label.trim().take(12)) else it })

    fun setZoneShape(g: Graphic, ids: Set<String>, shape: ZoneShape): Graphic =
        g.copy(zones = g.zones.map { if (it.id in ids) it.copy(shape = shape) else it })

    // ---- geometry helpers ----

    /** Where an element's single anchor sits (line: midpoint, zone: centre). */
    fun anchorOf(g: Graphic, id: String): Pt? {
        g.players.firstOrNull { it.id == id }?.let { return Pt(it.x, it.y) }
        g.equipment.firstOrNull { it.id == id }?.let { return Pt(it.x, it.y) }
        g.labels.firstOrNull { it.id == id }?.let { return Pt(it.x, it.y) }
        g.zones.firstOrNull { it.id == id }?.let { return Pt(it.x + it.width / 2f, it.y + it.height / 2f) }
        g.lines.firstOrNull { it.id == id }?.let { return Pt((it.startX + it.endX) / 2f, (it.startY + it.endY) / 2f) }
        return null
    }

    fun boundsOf(g: Graphic, ids: Set<String>): Bounds? {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var any = false
        fun add(x: Float, y: Float) {
            any = true
            minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
        }
        g.players.filter { it.id in ids }.forEach { add(it.x, it.y) }
        g.equipment.filter { it.id in ids }.forEach { add(it.x, it.y) }
        g.labels.filter { it.id in ids }.forEach { add(it.x, it.y) }
        g.lines.filter { it.id in ids }.forEach {
            add(it.startX, it.startY); add(it.endX, it.endY)
            if (it.controlX != null && it.controlY != null) add(it.controlX, it.controlY)
        }
        g.zones.filter { it.id in ids }.forEach { add(it.x, it.y); add(it.x + it.width, it.y + it.height) }
        return if (any) Bounds(minX, minY, maxX, maxY) else null
    }

    // ---- move ----

    /**
     * Translates [ids] by (dx, dy), clamped so the group stays inside the world. Balls attached to a
     * moving player follow it, keeping their offset. Returns the new graphic.
     */
    fun move(g: Graphic, ids: Set<String>, dx: Float, dy: Float): Graphic {
        if (ids.isEmpty()) return g
        val movingPlayers = g.players.filter { it.id in ids }.map { it.id }.toSet()
        val follow = g.equipment.filter { isBall(it) && it.attachedToPlayerId in movingPlayers }.map { it.id }.toSet()
        val all = ids + follow
        val b = boundsOf(g, all) ?: return g
        val cdx = dx.coerceIn(-b.minX, WORLD - b.maxX)
        val cdy = dy.coerceIn(-b.minY, WORLD - b.maxY)
        return g.copy(
            players = g.players.map { if (it.id in all) it.copy(x = it.x + cdx, y = it.y + cdy) else it },
            equipment = g.equipment.map { e ->
                when {
                    e.id !in all -> e
                    // A ball dragged by hand leaves its player; one that follows keeps the attachment.
                    isBall(e) && e.id in ids && e.attachedToPlayerId !in movingPlayers ->
                        e.copy(x = e.x + cdx, y = e.y + cdy, attachedToPlayerId = null)
                    else -> e.copy(x = e.x + cdx, y = e.y + cdy)
                }
            },
            labels = g.labels.map { if (it.id in all) it.copy(x = it.x + cdx, y = it.y + cdy) else it },
            lines = g.lines.map {
                if (it.id !in all) it else it.copy(
                    startX = it.startX + cdx, startY = it.startY + cdy, endX = it.endX + cdx, endY = it.endY + cdy,
                    controlX = it.controlX?.plus(cdx), controlY = it.controlY?.plus(cdy)
                )
            },
            zones = g.zones.map { if (it.id in all && !it.isLocked) it.copy(x = it.x + cdx, y = it.y + cdy) else it }
        )
    }

    fun setPosition(g: Graphic, id: String, x: Float, y: Float): Graphic {
        val a = anchorOf(g, id) ?: return g
        return move(g, setOf(id), x - a.x, y - a.y)
    }

    /** The point where a line's curve passes through its middle (the Bezier handle sits here, on the curve). */
    fun curveMid(l: Line): Pt =
        if (l.controlX == null || l.controlY == null) Pt((l.startX + l.endX) / 2f, (l.startY + l.endY) / 2f)
        else Pt(0.25f * l.startX + 0.5f * l.controlX + 0.25f * l.endX, 0.25f * l.startY + 0.5f * l.controlY + 0.25f * l.endY)

    /** CONTROL: (x, y) is where the curve should pass through its middle; it is converted to the quadratic control point. */
    fun moveLineHandle(g: Graphic, lineId: String, handle: LineHandle, x: Float, y: Float): Graphic = g.copy(
        lines = g.lines.map {
            if (it.id != lineId) it else when (handle) {
                LineHandle.START -> it.copy(startX = x.coord(), startY = y.coord())
                LineHandle.END -> it.copy(endX = x.coord(), endY = y.coord())
                LineHandle.CONTROL -> {
                    val cx = 2f * x - (it.startX + it.endX) / 2f
                    val cy = 2f * y - (it.startY + it.endY) / 2f
                    // Dragging back onto the straight chord removes the curve again.
                    if (hypot(x - (it.startX + it.endX) / 2f, y - (it.startY + it.endY) / 2f) < 6f) it.copy(controlX = null, controlY = null)
                    else it.copy(controlX = cx.coord(), controlY = cy.coord())
                }
            }
        }
    )

    /** Resizes a zone by dragging one corner (0=TL,1=TR,2=BR,3=BL) to a world point; the opposite corner stays fixed. */
    fun resizeZone(g: Graphic, zoneId: String, corner: Int, x: Float, y: Float): Graphic = g.copy(
        zones = g.zones.map { z ->
            if (z.id != zoneId) z else {
                val fixedX = if (corner == 0 || corner == 3) z.x + z.width else z.x
                val fixedY = if (corner == 0 || corner == 1) z.y + z.height else z.y
                val nx = x.coord(); val ny = y.coord()
                z.copy(
                    x = min(nx, fixedX), y = min(ny, fixedY),
                    width = max(abs(nx - fixedX), 4f), height = max(abs(ny - fixedY), 4f)
                )
            }
        }
    )

    // ---- delete / clear ----

    fun delete(g: Graphic, ids: Set<String>): Graphic {
        if (ids.isEmpty()) return g
        val removedPlayers = g.players.filter { it.id in ids }.map { it.id }.toSet()
        val players = g.players.filter { it.id !in ids }
        return normalizeUnits(
            g.copy(
                players = players,
                equipment = g.equipment.filter { it.id !in ids }.map {
                    if (it.attachedToPlayerId in removedPlayers) it.copy(attachedToPlayerId = null) else it
                },
                lines = g.lines.filter { it.id !in ids },
                zones = g.zones.filter { it.id !in ids },
                labels = g.labels.filter { it.id !in ids }
            )
        )
    }

    fun clear(g: Graphic): Graphic =
        g.copy(players = emptyList(), equipment = emptyList(), lines = emptyList(), zones = emptyList(), labels = emptyList())

    // ---- duplicate ----

    fun duplicate(g: Graphic, ids: Set<String>): Pair<Graphic, Set<String>> {
        if (ids.isEmpty()) return g to emptySet()
        val b = boundsOf(g, ids) ?: return g to emptySet()
        val dx = if (b.maxX + CLONE_OFFSET <= WORLD) CLONE_OFFSET else -CLONE_OFFSET
        val dy = if (b.maxY + CLONE_OFFSET <= WORLD) CLONE_OFFSET else -CLONE_OFFSET
        val idMap = HashMap<String, String>()
        val unitMap = HashMap<String, String>()
        var work = g
        val newIds = LinkedHashSet<String>()

        g.players.filter { it.id in ids }.forEach { p ->
            val copy = p.copy(
                id = newId("p"), x = (p.x + dx).coord(), y = (p.y + dy).coord(),
                label = nextPlayerLabel(work, p.team),
                linkedUnitId = p.linkedUnitId?.let { unitMap.getOrPut(it) { newId("u") } }
            )
            idMap[p.id] = copy.id; newIds += copy.id
            work = work.copy(players = work.players + copy)
        }
        g.equipment.filter { it.id in ids }.forEach { e ->
            val copy = e.copy(
                id = newId("e"), x = (e.x + dx).coord(), y = (e.y + dy).coord(),
                attachedToPlayerId = e.attachedToPlayerId?.let { idMap[it] }
            )
            newIds += copy.id
            work = work.copy(equipment = work.equipment + copy)
        }
        g.lines.filter { it.id in ids }.forEach { l ->
            val copy = l.copy(
                id = newId("l"), startX = (l.startX + dx).coord(), startY = (l.startY + dy).coord(),
                endX = (l.endX + dx).coord(), endY = (l.endY + dy).coord(),
                controlX = l.controlX?.plus(dx)?.coord(), controlY = l.controlY?.plus(dy)?.coord(),
                sequenceNumber = null
            )
            newIds += copy.id
            work = work.copy(lines = work.lines + copy)
        }
        g.zones.filter { it.id in ids }.forEach { z ->
            val copy = z.copy(id = newId("z"), x = (z.x + dx).coord(), y = (z.y + dy).coord(), isLocked = false)
            newIds += copy.id
            work = work.copy(zones = work.zones + copy)
        }
        g.labels.filter { it.id in ids }.forEach { t ->
            val copy = t.copy(id = newId("t"), x = (t.x + dx).coord(), y = (t.y + dy).coord())
            newIds += copy.id
            work = work.copy(labels = work.labels + copy)
        }
        return normalizeUnits(work) to newIds
    }

    // ---- unit linking ----

    fun linkUnit(g: Graphic, ids: Set<String>): Graphic {
        val unit = newId("u")
        return g.copy(players = g.players.map { if (it.id in ids) it.copy(linkedUnitId = unit) else it })
    }

    fun unlink(g: Graphic, ids: Set<String>): Graphic =
        normalizeUnits(g.copy(players = g.players.map { if (it.id in ids) it.copy(linkedUnitId = null) else it }))

    /** A unit with fewer than two members is meaningless; drop its id. */
    fun normalizeUnits(g: Graphic): Graphic {
        val counts = g.players.mapNotNull { it.linkedUnitId }.groupingBy { it }.eachCount()
        if (counts.values.all { it >= 2 }) return g
        return g.copy(players = g.players.map { p ->
            if (p.linkedUnitId != null && (counts[p.linkedUnitId] ?: 0) < 2) p.copy(linkedUnitId = null) else p
        })
    }

    // ---- ball <-> player attachment ----

    fun nearestPlayer(g: Graphic, x: Float, y: Float, radius: Float, exclude: Set<String> = emptySet()): Player? =
        g.players.filter { it.id !in exclude }
            .map { it to hypot(it.x - x, it.y - y) }
            .filter { it.second <= radius }
            .minByOrNull { it.second }?.first

    /**
     * If ball [ballId] rests within [radius] of a player, attach it and place it at that player's feet
     * ([feetDx], [feetDy] from centre). Otherwise detach it.
     */
    fun settleBall(g: Graphic, ballId: String, radius: Float, feetDx: Float, feetDy: Float): Graphic {
        val ball = g.equipment.firstOrNull { it.id == ballId && isBall(it) } ?: return g
        val p = nearestPlayer(g, ball.x, ball.y, radius)
        return g.copy(equipment = g.equipment.map {
            when {
                it.id != ballId -> it
                p == null -> it.copy(attachedToPlayerId = null)
                else -> it.copy(x = (p.x + feetDx).coord(), y = (p.y + feetDy).coord(), attachedToPlayerId = p.id)
            }
        })
    }

    // ---- rotate / mirror / scale / style ----

    fun rotate(g: Graphic, ids: Set<String>, degrees: Float): Graphic {
        if (ids.isEmpty()) return g
        val b = boundsOf(g, ids) ?: return g
        val multi = ids.size > 1
        val rad = Math.toRadians(degrees.toDouble())
        val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        fun rx(x: Float, y: Float, px: Float, py: Float) = px + (x - px) * c - (y - py) * s
        fun ry(x: Float, y: Float, px: Float, py: Float) = py + (x - px) * s + (y - py) * c
        val px = b.cx; val py = b.cy
        return g.copy(
            players = g.players.map {
                if (it.id !in ids) it else {
                    val nx = if (multi) rx(it.x, it.y, px, py) else it.x
                    val ny = if (multi) ry(it.x, it.y, px, py) else it.y
                    it.copy(x = nx.coord(), y = ny.coord(), facingAngle = wrap((it.facingAngle ?: 0f) + degrees))
                }
            },
            equipment = g.equipment.map {
                if (it.id !in ids) it else {
                    val nx = if (multi) rx(it.x, it.y, px, py) else it.x
                    val ny = if (multi) ry(it.x, it.y, px, py) else it.y
                    it.copy(x = nx.coord(), y = ny.coord(), rotation = wrap(it.rotation + degrees))
                }
            },
            labels = g.labels.map {
                if (it.id !in ids) it else {
                    val nx = if (multi) rx(it.x, it.y, px, py) else it.x
                    val ny = if (multi) ry(it.x, it.y, px, py) else it.y
                    it.copy(x = nx.coord(), y = ny.coord(), rotation = wrap(it.rotation + degrees))
                }
            },
            lines = g.lines.map {
                if (it.id !in ids) it else {
                    val lx = if (multi) px else (it.startX + it.endX) / 2f
                    val ly = if (multi) py else (it.startY + it.endY) / 2f
                    it.copy(
                        startX = rx(it.startX, it.startY, lx, ly).coord(), startY = ry(it.startX, it.startY, lx, ly).coord(),
                        endX = rx(it.endX, it.endY, lx, ly).coord(), endY = ry(it.endX, it.endY, lx, ly).coord(),
                        controlX = if (it.controlX != null && it.controlY != null) rx(it.controlX, it.controlY, lx, ly).coord() else null,
                        controlY = if (it.controlX != null && it.controlY != null) ry(it.controlX, it.controlY, lx, ly).coord() else null
                    )
                }
            },
            // Zones stay axis-aligned (the schema has no zone rotation); in a group their centre orbits the pivot.
            zones = if (!multi) g.zones else g.zones.map {
                if (it.id !in ids || it.isLocked) it else {
                    val zc = Pt(it.x + it.width / 2f, it.y + it.height / 2f)
                    it.copy(
                        x = (rx(zc.x, zc.y, px, py) - it.width / 2f).coord(),
                        y = (ry(zc.x, zc.y, px, py) - it.height / 2f).coord()
                    )
                }
            }
        )
    }

    fun mirrorX(g: Graphic): Graphic = mirror(g, flipX = true)
    fun mirrorY(g: Graphic): Graphic = mirror(g, flipX = false)

    private fun mirror(g: Graphic, flipX: Boolean): Graphic {
        fun mx(v: Float) = if (flipX) WORLD - v else v
        fun my(v: Float) = if (flipX) v else WORLD - v
        fun ang(a: Float) = wrap(if (flipX) -a else 180f - a)
        return g.copy(
            players = g.players.map { it.copy(x = mx(it.x), y = my(it.y), facingAngle = it.facingAngle?.let(::ang)) },
            equipment = g.equipment.map { it.copy(x = mx(it.x), y = my(it.y), rotation = ang(it.rotation)) },
            labels = g.labels.map { it.copy(x = mx(it.x), y = my(it.y), rotation = wrap(-it.rotation)) },
            lines = g.lines.map {
                it.copy(
                    startX = mx(it.startX), startY = my(it.startY), endX = mx(it.endX), endY = my(it.endY),
                    controlX = it.controlX?.let(::mx), controlY = it.controlY?.let(::my)
                )
            },
            zones = g.zones.map {
                if (flipX) it.copy(x = WORLD - it.x - it.width) else it.copy(y = WORLD - it.y - it.height)
            }
        )
    }

    /** Rotates the pitch and everything on it by 90 degrees, matching [PitchLayout]'s horizontal/vertical orientation. */
    fun togglePitchOrientation(g: Graphic): Graphic {
        // vertical -> horizontal: goal moves from top to left = counter-clockwise quarter turn.
        val toHorizontal = !g.isHorizontalPitch
        fun nx(x: Float, y: Float) = if (toHorizontal) y else WORLD - y
        fun ny(x: Float, y: Float) = if (toHorizontal) WORLD - x else x
        val turn = if (toHorizontal) -90f else 90f
        return g.copy(
            isHorizontalPitch = toHorizontal,
            players = g.players.map { it.copy(x = nx(it.x, it.y), y = ny(it.x, it.y), facingAngle = it.facingAngle?.let { a -> wrap(a + turn) }) },
            equipment = g.equipment.map { it.copy(x = nx(it.x, it.y), y = ny(it.x, it.y), rotation = wrap(it.rotation + turn)) },
            labels = g.labels.map { it.copy(x = nx(it.x, it.y), y = ny(it.x, it.y)) },
            lines = g.lines.map {
                it.copy(
                    startX = nx(it.startX, it.startY), startY = ny(it.startX, it.startY),
                    endX = nx(it.endX, it.endY), endY = ny(it.endX, it.endY),
                    controlX = if (it.controlX != null && it.controlY != null) nx(it.controlX, it.controlY) else null,
                    controlY = if (it.controlX != null && it.controlY != null) ny(it.controlX, it.controlY) else null
                )
            },
            zones = g.zones.map {
                val cx = it.x + it.width / 2f; val cy = it.y + it.height / 2f
                val ncx = nx(cx, cy); val ncy = ny(cx, cy)
                it.copy(x = ncx - it.height / 2f, y = ncy - it.width / 2f, width = it.height, height = it.width)
            }
        )
    }

    fun scale(g: Graphic, ids: Set<String>, factor: Float): Graphic = g.copy(
        players = g.players.map { if (it.id in ids) it.copy(scale = (it.scale * factor).coerceIn(0.3f, 3f)) else it },
        equipment = g.equipment.map { if (it.id in ids) it.copy(scale = (it.scale * factor).coerceIn(0.3f, 3f)) else it },
        lines = g.lines.map { if (it.id in ids) it.copy(strokeWidth = (it.strokeWidth * factor).coerceIn(1f, 20f)) else it }
    )

    fun setColor(g: Graphic, ids: Set<String>, hex: String): Graphic = g.copy(
        equipment = g.equipment.map { if (it.id in ids && !isBall(it)) it.copy(colorHex = hex) else it },
        lines = g.lines.map { if (it.id in ids) it.copy(colorHex = hex) else it },
        zones = g.zones.map { if (it.id in ids) it.copy(colorHex = hex) else it },
        labels = g.labels.map { if (it.id in ids) it.copy(colorHex = hex) else it }
    )

    fun setLineStyle(g: Graphic, ids: Set<String>, style: LineStyle): Graphic =
        g.copy(lines = g.lines.map { if (it.id in ids) it.copy(style = style) else it })

    fun cycleLineStyle(g: Graphic, lineId: String): Graphic {
        val l = g.lines.firstOrNull { it.id == lineId } ?: return g
        val all = LineStyle.entries
        return setLineStyle(g, setOf(lineId), all[(all.indexOf(l.style) + 1) % all.size])
    }

    fun toggleArrow(g: Graphic, ids: Set<String>): Graphic =
        g.copy(lines = g.lines.map { if (it.id in ids) it.copy(hasArrow = !it.hasArrow) else it })

    fun toggleSequence(g: Graphic, ids: Set<String>): Graphic {
        var next = (g.lines.mapNotNull { it.sequenceNumber }.maxOrNull() ?: 0)
        return g.copy(lines = g.lines.map {
            if (it.id !in ids) it
            else if (it.sequenceNumber != null) it.copy(sequenceNumber = null)
            else { next = (next + 1).coerceAtMost(99); it.copy(sequenceNumber = next) }
        })
    }

    fun toggleLock(g: Graphic, ids: Set<String>): Graphic =
        g.copy(zones = g.zones.map { if (it.id in ids) it.copy(isLocked = !it.isLocked) else it })

    fun zoneToFront(g: Graphic, id: String): Graphic {
        val top = (g.zones.maxOfOrNull { it.zIndex } ?: 0) + 1
        return g.copy(zones = g.zones.map { if (it.id == id) it.copy(zIndex = top) else it })
    }

    fun zoneToBack(g: Graphic, id: String): Graphic {
        val bottom = (g.zones.minOfOrNull { it.zIndex } ?: 0) - 1
        return g.copy(zones = g.zones.map { if (it.id == id) it.copy(zIndex = bottom) else it })
    }

    fun setLabelText(g: Graphic, id: String, text: String): Graphic =
        g.copy(labels = g.labels.map { if (it.id == id) it.copy(text = text.take(200)) else it })

    fun togglePlayerFlag(g: Graphic, ids: Set<String>, coverShadow: Boolean): Graphic {
        val targets = g.players.filter { it.id in ids }
        if (targets.isEmpty()) return g
        val on = !(if (coverShadow) targets.all { it.showCoverShadow } else targets.all { it.showGkAngleArc })
        return g.copy(players = g.players.map {
            if (it.id !in ids) it else if (coverShadow) it.copy(showCoverShadow = on) else it.copy(showGkAngleArc = on)
        })
    }

    fun setTeam(g: Graphic, ids: Set<String>, team: Team): Graphic {
        var work = g
        g.players.filter { it.id in ids && it.team != team }.forEach { p ->
            work = work.copy(players = work.players.map {
                if (it.id == p.id) it.copy(team = team, label = nextPlayerLabel(work, team)) else it
            })
        }
        return work
    }

    fun setKit(g: Graphic, team: Team, hex: String): Graphic = when (team) {
        Team.HOME -> g.copy(homeKit = (g.homeKit ?: Kit(primaryColorHex = hex)).copy(primaryColorHex = hex))
        Team.AWAY -> g.copy(awayKit = (g.awayKit ?: Kit(primaryColorHex = hex)).copy(primaryColorHex = hex))
        Team.NEUTRAL -> g.copy(neutralKit = (g.neutralKit ?: Kit(primaryColorHex = hex)).copy(primaryColorHex = hex))
        Team.GOALKEEPER -> g.copy(homeKit = (g.homeKit ?: Kit(primaryColorHex = Palette.HOME)).copy(gkColorHex = hex))
    }

    fun setPitch(g: Graphic, preset: PitchPreset): Graphic =
        g.copy(pitch = preset, unitsPerYard = PitchSpecs.of(preset).fitUnitsPerYard)

    /**
     * Switches preset keeping real-world sizes: world coordinates scale by newUnitsPerYard / oldUnitsPerYard about
     * the pitch centre (500, 500), so a 15 x 15 yd square stays 15 x 15 yd. Lines (with control points), zones and
     * labels scale too; item art and real-size gear follow the units per yard on their own. Items may end up off
     * the new pitch; see [offPitchCount] and [fitIntoPitch].
     */
    fun switchPreset(g: Graphic, preset: PitchPreset): Graphic {
        if (preset == g.pitch) return g
        val oldUpy = PitchLayout.of(g).upy
        val out = setPitch(g, preset)
        val newUpy = PitchLayout.of(out).upy
        return if (abs(newUpy - oldUpy) < 1e-4f) out else scaleAbout(out, newUpy / oldUpy, WORLD / 2f, WORLD / 2f)
    }

    /** Every world position (and zone size) scaled by [f] about ([cx], [cy]). */
    fun scaleAbout(g: Graphic, f: Float, cx: Float, cy: Float): Graphic {
        fun sx(x: Float) = cx + (x - cx) * f
        fun sy(y: Float) = cy + (y - cy) * f
        return g.copy(
            players = g.players.map { it.copy(x = sx(it.x), y = sy(it.y)) },
            equipment = g.equipment.map { it.copy(x = sx(it.x), y = sy(it.y)) },
            labels = g.labels.map { it.copy(x = sx(it.x), y = sy(it.y)) },
            lines = g.lines.map {
                it.copy(
                    startX = sx(it.startX), startY = sy(it.startY), endX = sx(it.endX), endY = sy(it.endY),
                    controlX = it.controlX?.let(::sx), controlY = it.controlY?.let(::sy)
                )
            },
            zones = g.zones.map { it.copy(x = sx(it.x), y = sy(it.y), width = it.width * f, height = it.height * f) }
        )
    }

    /** World points that must sit on the pitch: item anchors, line ends and bends, zone corners. */
    private fun anchors(g: Graphic): List<Pair<String, Pt>> = buildList {
        g.players.forEach { add(it.id to Pt(it.x, it.y)) }
        g.equipment.forEach { add(it.id to Pt(it.x, it.y)) }
        g.labels.forEach { add(it.id to Pt(it.x, it.y)) }
        g.lines.forEach {
            add(it.id to Pt(it.startX, it.startY)); add(it.id to Pt(it.endX, it.endY))
            if (it.controlX != null && it.controlY != null) add(it.id to Pt(it.controlX, it.controlY))
        }
        g.zones.forEach { add(it.id to Pt(it.x, it.y)); add(it.id to Pt(it.x + it.width, it.y + it.height)) }
    }

    /** How many items (players, gear, labels, lines, zones) reach outside the pitch by more than [slackYd]. */
    fun offPitchCount(g: Graphic, slackYd: Float = 0.5f): Int {
        val l = PitchLayout.of(g)
        val m = slackYd * l.upy
        return anchors(g).filter { (_, p) -> p.x < l.left - m || p.x > l.right + m || p.y < l.top - m || p.y > l.bottom + m }
            .map { it.first }.toSet().size
    }

    /** Scales the whole drill down about the pitch centre, keeping proportions, until everything is on the pitch. */
    fun fitIntoPitch(g: Graphic, insetYd: Float = 1f): Graphic {
        val l = PitchLayout.of(g)
        val pts = anchors(g).map { it.second }
        if (pts.isEmpty()) return g
        val cx = WORLD / 2f; val cy = WORLD / 2f
        val halfW = (l.right - l.left) / 2f - insetYd * l.upy
        val halfH = (l.bottom - l.top) / 2f - insetYd * l.upy
        val dx = pts.maxOf { abs(it.x - cx) }; val dy = pts.maxOf { abs(it.y - cy) }
        val f = min(if (dx > halfW) halfW / dx else 1f, if (dy > halfH) halfH / dy else 1f)
        return if (f >= 1f) g else scaleAbout(g, f, cx, cy)
    }

    // ---- selection helpers ----

    /** Ids whose anchor (line: both endpoints; zone: centre) lies inside the given world rectangle. Locked zones are skipped. */
    fun lassoSelect(g: Graphic, x0: Float, y0: Float, x1: Float, y1: Float): Set<String> {
        val minX = min(x0, x1); val maxX = max(x0, x1); val minY = min(y0, y1); val maxY = max(y0, y1)
        fun inside(x: Float, y: Float) = x in minX..maxX && y in minY..maxY
        val out = LinkedHashSet<String>()
        g.players.filter { inside(it.x, it.y) }.forEach { out += it.id }
        g.equipment.filter { inside(it.x, it.y) }.forEach { out += it.id }
        g.labels.filter { inside(it.x, it.y) }.forEach { out += it.id }
        g.lines.filter { inside(it.startX, it.startY) && inside(it.endX, it.endY) }.forEach { out += it.id }
        g.zones.filter { !it.isLocked && inside(it.x + it.width / 2f, it.y + it.height / 2f) }.forEach { out += it.id }
        return out
    }

    fun wrap(deg: Float): Float {
        var a = deg % 360f
        if (a > 180f) a -= 360f
        if (a <= -180f) a += 360f
        return a
    }

    private fun Float.coord() = coerceIn(0f, WORLD)
}

enum class LineHandle { START, END, CONTROL }

/** Shared colour constants (hex strings, as stored in files). */
object Palette {
    const val HOME = "#2563EB"
    const val AWAY = "#FACC15"
    const val NEUTRAL = "#FFFFFF"
    const val GOALKEEPER = "#7C3AED"
    const val CONE = "#F97316"
    const val DISC = "#FACC15"

    /** Colour-blind-safe kit choices (blue, yellow, white, orange, purple, red). */
    val KITS = listOf("#2563EB", "#FACC15", "#FFFFFF", "#F97316", "#7C3AED", "#DC2626")
    val MARKUP = listOf("#FFFFFF", "#FACC15", "#F97316", "#DC2626", "#2563EB", "#7C3AED", "#22D3EE", "#0F172A")

    /** Session intensity ramp: low, medium, high. */
    val INTENSITY = listOf("#38BDF8", "#6366F1", "#F97316")

    /** The four one-tap cone colours from the spec: orange, yellow, blue, red. */
    val CONES = listOf("#F97316", "#FACC15", "#2563EB", "#DC2626")

    /** Colour of the plain "Line" tool: cyan, clearly apart from the white pitch markings and every pass/run/shot colour. */
    const val PLAIN_LINE = "#22D3EE"

    fun lineDefault(style: LineStyle, plain: Boolean) = if (plain) PLAIN_LINE else lineDefault(style)

    fun lineDefault(style: LineStyle) = when (style) {
        LineStyle.SOLID_PASS -> "#FFFFFF"
        LineStyle.DASHED_RUN -> "#FACC15"
        LineStyle.SNAKED_DRIBBLE -> "#FFFFFF"
        LineStyle.TRANSITION_COUNTER -> "#F97316"
        LineStyle.SHOT -> SHOT
    }

    /** Shot default: coral red, light enough to read on turf; the double rail, not the hue, carries the meaning. */
    const val SHOT = "#FF5A5F"
}
