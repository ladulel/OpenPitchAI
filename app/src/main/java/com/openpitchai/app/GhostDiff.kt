package com.openpitchai.app

import kotlin.math.hypot

/**
 * A Co-Coach suggestion shown over the pitch before it is applied (Handoff 1.3, "Ghost Diff"):
 * the proposal drawn in full, with added items haloed green, moved items amber with a trail from
 * where they were, and removed items faded red. Nothing changes until the coach accepts.
 */
data class GhostDiff(
    val base: Graphic,
    val proposal: Exercise,
    val outcome: AgentOutcome,
    /** Ids new in the proposal. */
    val added: Set<String>,
    /** Ids kept but moved, with where they were. */
    val movedFrom: Map<String, Pt>,
    /** Items of [base] that the proposal drops, as a graphic so the renderer can draw them faded. */
    val removed: Graphic,
    /** Moved items at their old positions (drawn faintly under the trails). */
    val before: Graphic
) {
    val graphic get() = proposal.graphic
    val removedCount get() = removed.players.size + removed.equipment.count { it.attachedToPlayerId == null } + removed.lines.size + removed.zones.size + removed.labels.size
    val changed get() = added.isNotEmpty() || movedFrom.isNotEmpty() || removedCount > 0 || base.pitch != graphic.pitch || base.isHorizontalPitch != graphic.isHorizontalPitch

    fun summary(): String = listOfNotNull(
        added.size.takeIf { it > 0 }?.let { "$it added" },
        movedFrom.size.takeIf { it > 0 }?.let { "$it moved" },
        removedCount.takeIf { it > 0 }?.let { "$it removed" }
    ).joinToString(" · ").ifEmpty { if (changed) "Pitch changed" else "No changes" }

    companion object {
        /** Movement smaller than this (world units) is not shown as a move. */
        private const val MOVE_EPS = 4f

        fun of(base: Graphic, proposal: Exercise, outcome: AgentOutcome): GhostDiff {
            val g = proposal.graphic
            val added = HashSet<String>()
            val moved = LinkedHashMap<String, Pt>()
            fun far(ax: Float, ay: Float, bx: Float, by: Float) = hypot(ax - bx, ay - by) > MOVE_EPS

            val oldPlayers = base.players.associateBy { it.id }
            g.players.forEach { p -> val o = oldPlayers[p.id]; if (o == null) added += p.id else if (far(o.x, o.y, p.x, p.y)) moved[p.id] = Pt(o.x, o.y) }
            val oldEq = base.equipment.associateBy { it.id }
            g.equipment.forEach { e ->
                val o = oldEq[e.id]
                // A ball riding on a player is part of that player; it gets no halo of its own.
                if (e.attachedToPlayerId != null) return@forEach
                if (o == null) added += e.id else if (far(o.x, o.y, e.x, e.y) || o.rotation != e.rotation) moved[e.id] = Pt(o.x, o.y)
            }
            val oldLines = base.lines.associateBy { it.id }
            g.lines.forEach { l ->
                val o = oldLines[l.id]
                if (o == null) added += l.id
                else if (far(o.startX, o.startY, l.startX, l.startY) || far(o.endX, o.endY, l.endX, l.endY)) moved[l.id] = Pt((o.startX + o.endX) / 2f, (o.startY + o.endY) / 2f)
            }
            val oldZones = base.zones.associateBy { it.id }
            g.zones.forEach { z ->
                val o = oldZones[z.id]
                if (o == null) added += z.id
                else if (far(o.x, o.y, z.x, z.y) || far(o.width, o.height, z.width, z.height)) moved[z.id] = Pt(o.x + o.width / 2f, o.y + o.height / 2f)
            }
            val oldLabels = base.labels.associateBy { it.id }
            g.labels.forEach { t -> val o = oldLabels[t.id]; if (o == null) added += t.id else if (far(o.x, o.y, t.x, t.y) || o.text != t.text) moved[t.id] = Pt(o.x, o.y) }

            val keep = g.players.map { it.id }.toSet() + g.equipment.map { it.id } + g.lines.map { it.id } + g.zones.map { it.id } + g.labels.map { it.id }
            val removed = base.copy(
                players = base.players.filter { it.id !in keep },
                equipment = base.equipment.filter { it.id !in keep && (it.attachedToPlayerId == null || it.attachedToPlayerId !in keep) },
                lines = base.lines.filter { it.id !in keep },
                zones = base.zones.filter { it.id !in keep },
                labels = base.labels.filter { it.id !in keep }
            )
            val before = base.copy(
                players = base.players.filter { it.id in moved },
                equipment = base.equipment.filter { it.id in moved },
                lines = base.lines.filter { it.id in moved },
                zones = base.zones.filter { it.id in moved },
                labels = base.labels.filter { it.id in moved }
            )
            return GhostDiff(base, proposal, outcome, added, moved, removed, before)
        }
    }
}
