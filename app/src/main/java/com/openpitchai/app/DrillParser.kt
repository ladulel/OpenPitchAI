package com.openpitchai.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The offline engine (Handoff 1.2): turns plain-English prompts into real geometry with no key and no internet.
 *
 * Builds: rondos and possession boxes, grids, passing ladders, small-sided games, build-outs and finishing drills,
 * sized in yards or metres on the real pitch presets (1 yd = 25 units on blank grass, scaled down on bigger pitches).
 * Edits of the drill on the pitch: tidy, re-balance to N players, add / remove defenders or attackers, narrow /
 * widen / shorten / lengthen the grid by N, mirror, turn the pitch. Questions get an answer from the built-in
 * knowledge base. Everything it returns goes through the same Ghost Diff as an agent's reply.
 */
object DrillParser {

    const val SOURCE = "Offline engine"
    private const val BALL_DX = 26f
    private const val BALL_DY = 18f

    fun respond(
        prompt: String,
        current: Exercise? = null,
        unit: MeasurementUnit = current?.graphic?.displayUnit ?: MeasurementUnit.YARDS,
        horizontal: Boolean = current?.graphic?.isHorizontalPitch ?: false,
        clubNotes: String = ""
    ): AgentOutcome {
        val text = normalize(prompt)
        if (text.isBlank()) return chat("Describe a drill (\"5v2 rondo in a 15x15 yard square\") or ask for a change (\"tidy the cones\").")

        val live = current?.graphic?.takeUnless { it.isEmpty }
        if (live != null) edit(text, live)?.let { (g, msg) ->
            val (spaced, rep) = Spacing.settle(live, g)
            return AgentOutcome(ReplyKind.PATCH, msg, proposal = current.copy(graphic = spaced), source = SOURCE, note = rep.note)
        }
        val asksQuestion = Regex("^(what|why|how|when|which|who|should|can|could|is|are|does|do|explain|tell me|define)\\b").containsMatchIn(text) || text.trim().endsWith("?")
        val buildWords = Regex("\\b(rondo|grid|square|box|ladder|ssg|small[- ]sided|game|scrimmage|build|finish|shoot|shooting|cross|possession|drill|set ?up|draw|make|create|\\d+\\s*v\\s*\\d+)\\b")
        if (!asksQuestion || Regex("\\b(draw|set up|make|create|build me|put)\\b").containsMatchIn(text)) {
            build(text, unit, horizontal, current?.graphic)?.let { return it }
        }
        if (!asksQuestion && buildWords.containsMatchIn(text)) build(text, unit, horizontal, current?.graphic)?.let { return it }
        TacticalKnowledgeBase.answer(prompt, clubNotes)?.let { return chat(it) }
        return chat(
            "I'm the offline engine, so I can draw and adjust drills but not hold an open conversation. " +
                "Try \"5v2 rondo in a 15x15 yard square\", \"10x30 passing ladder with cones every 10 yards\", " +
                "\"8v6 half-pitch build-out with two mini-goals at midfield\", \"tidy\" or \"rebalance for 14 players\". " +
                "Connect an agent for open questions."
        )
    }

    /** Compatibility for the round-1 API: just the geometry. */
    fun graphicFor(prompt: String, base: Graphic = Graphic.blank()): Graphic =
        build(normalize(prompt), base.displayUnit, base.isHorizontalPitch, base)?.proposal?.graphic
            ?: build("4v2 rondo", base.displayUnit, base.isHorizontalPitch, base)!!.proposal!!.graphic

    private fun chat(msg: String) = AgentOutcome(ReplyKind.CHAT_ONLY, msg, source = SOURCE)

    // ---------------------------------------------------------------- text

    private val numberWords = listOf(
        "twelve" to 12, "eleven" to 11, "ten" to 10, "nine" to 9, "eight" to 8, "seven" to 7, "six" to 6,
        "five" to 5, "four" to 4, "three" to 3, "two" to 2, "one" to 1, "a pair of" to 2, "a couple of" to 2, "a single" to 1
    )

    fun normalize(s: String): String {
        var t = s.lowercase().replace('×', 'x').replace('–', '-').replace('—', '-').replace("’", "'")
        numberWords.forEach { (w, n) -> t = t.replace(Regex("\\b$w\\b"), n.toString()) }
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private const val UNIT = "(yards?|yds?|yd|y|metres?|meters?|mtrs?|m)?(?![a-z])"
    private val VS = Regex("\\b(\\d{1,2})\\s*(?:v|vs\\.?|versus|against|on)\\s*(\\d{1,2})(?:\\s*\\+\\s*(\\d{1,2}))?\\b")
    private val DIMS = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:x|by)\\s*(\\d+(?:\\.\\d+)?)\\s*$UNIT")
    private val EVERY = Regex("every\\s*(\\d+(?:\\.\\d+)?)\\s*$UNIT")
    private val BY_AMOUNT = Regex("by\\s*(\\d+(?:\\.\\d+)?)\\s*$UNIT")
    private val PLAYERS = Regex("\\b(\\d{1,2})\\s*(?:players|kids|athletes|outfield players)\\b")
    private val PLUS = Regex("(?:\\+|plus)\\s*(\\d{1,2})\\s*(?:neutrals?|floaters?|jokers?)?|\\b(\\d{1,2})\\s*(?:neutrals?|floaters?|jokers?)\\b")
    private val GOAL_COUNT = Regex("\\b(\\d)\\s*(?:mini|small|pop[- ]?up|target)?[- ]?(?:goals?)\\b")
    private val AGE = Regex("\\bu\\s?(\\d{1,2})\\b")

    private fun isMetres(unitWord: String?, text: String, fallback: MeasurementUnit): Boolean = when {
        !unitWord.isNullOrEmpty() -> unitWord.startsWith("m")
        Regex("\\b(metres?|meters?)\\b").containsMatchIn(text) -> true
        Regex("\\b(yards?|yds?)\\b").containsMatchIn(text) -> false
        else -> fallback == MeasurementUnit.METERS
    }

    private fun toYd(v: Float, metres: Boolean) = if (metres) v / 0.9144f else v

    private fun fmt(yd: Float, metres: Boolean): String {
        val v = if (metres) yd * 0.9144f else yd
        val r = (v * 2f).roundToInt() / 2f
        return if (r == floor(r)) r.toInt().toString() else r.toString()
    }

    private fun dims(text: String, fallback: MeasurementUnit): Triple<Float, Float, Boolean>? {
        val m = DIMS.find(text) ?: return null
        val a = m.groupValues[1].toFloat(); val b = m.groupValues[2].toFloat()
        // "4x4" with no unit and small numbers is a game size, not a grid.
        if (m.groupValues[3].isEmpty() && a <= 11 && b <= 11 && !Regex("\\b(grid|square|box|area)\\b").containsMatchIn(text) && a == b && VS.find(text) == null) return null
        val metres = isMetres(m.groupValues[3], text, fallback)
        return Triple(toYd(a, metres).coerceIn(3f, 110f), toYd(b, metres).coerceIn(3f, 110f), metres)
    }

    // ---------------------------------------------------------------- building

    private enum class Kind { RONDO, LADDER, SSG, BUILD_OUT, ATTACK_GOAL, FINISHING, GRID }

    /** Keepers, typo-tolerant ("goalkepers", "goal keeper", "5v5+gks", "goalies"). */
    private val KEEPERS = Regex("\\b(gks?|goal[- ]?ke+p\\w*|keepers?|goalies?|full[- ]size goals|big goals?)\\b")
    /** "attacking the goal / the 18 / the box", "attacker against a centre-back": a directional game at the big goal. */
    private val ATTACKING = Regex("\\battack(s|ing|ers?)?\\b")
    private val GOAL_TARGET = Regex("\\b(the (big )?goal|18|eighteen|(the |penalty )(box|area)|cent(er|re)[- ]?backs?|cbs?|defenders?)\\b")
    private val HALFWAY = Regex("\\b(half(way)?[- ]?line|halfway|midfield|half line|counter(s|ing)?[- ]?goals?)\\b")

    private fun build(text: String, unit: MeasurementUnit, horizontal: Boolean, base: Graphic?): AgentOutcome? {
        val vs = VS.find(text)
        val d = dims(text, unit)
        val kind = when {
            // "build-out", "build up", "building out", "from the back"; a bare "build a 1v1" is not a build-out.
            Regex("\\b(build[- ]?(out|up)|building (out|up)|play(ing)? out|from the back)\\b").containsMatchIn(text) && !text.contains("ladder") -> Kind.BUILD_OUT
            vs != null && ATTACKING.containsMatchIn(text) && (GOAL_TARGET.containsMatchIn(text) || KEEPERS.containsMatchIn(text)) -> Kind.ATTACK_GOAL
            Regex("\\b(finish(ing)?|shoot(ing)?|shots?|cross(es|ing)?|strikers?)\\b").containsMatchIn(text) -> Kind.FINISHING
            Regex("\\b(rondo|keep[- ]?away|piggy in the middle|possession)\\b").containsMatchIn(text) -> Kind.RONDO
            Regex("\\b(ladder|passing pattern|gates|pattern|lanes)\\b").containsMatchIn(text) || EVERY.containsMatchIn(text) -> Kind.LADDER
            Regex("\\b(ssg|small[- ]sided|scrimmage|game|match|goals?|end ?zones?)\\b").containsMatchIn(text) || vs != null -> Kind.SSG
            d != null || Regex("\\b(grid|square|box)\\b").containsMatchIn(text) -> Kind.GRID
            else -> return null
        }
        val metres = d?.third ?: isMetres(null, text, unit)
        val out = when (kind) {
            Kind.RONDO -> rondo(text, vs, d, metres)
            Kind.LADDER -> ladder(text, d, metres)
            Kind.SSG -> smallSidedGame(text, vs, d, metres)
            Kind.BUILD_OUT -> buildOut(text, vs)
            Kind.ATTACK_GOAL -> attackGoal(text, vs!!)
            Kind.FINISHING -> finishing(text, vs)
            Kind.GRID -> grid(text, d, metres)
        }
        var g = out.graphic.copy(
            displayUnit = if (metres) MeasurementUnit.METERS else MeasurementUnit.YARDS,
            homeKit = base?.homeKit, awayKit = base?.awayKit, neutralKit = base?.neutralKit,
            // The coach's overlay choice carries over to a freshly drawn drill.
            showFieldThirds = base?.showFieldThirds ?: false, showVerticalChannels = base?.showVerticalChannels ?: false
        )
        if (horizontal) g = GraphicOps.togglePitchOrientation(g)
        // Same density rules as agent replies: no stacked markers, no arrow through a player, a note when it's tight.
        val (spaced, rep) = Spacing.enforce(AgentProtocol.repair(Codec.sanitize(g)))
        val exercise = out.exercise.copy(graphic = spaced)
        return AgentOutcome(ReplyKind.EXERCISE, out.message, proposal = exercise, source = SOURCE, note = rep.note)
    }

    private class Built(val graphic: Graphic, val exercise: Exercise, val message: String)

    /** Pitch-space sketchpad: u across the width, v down the length from the top goal line, both in yards. */
    private class Sketch(preset: PitchPreset) {
        var g = Graphic.blank(preset, horizontal = false)
        val layout = PitchLayout.of(g)
        val upy = layout.upy
        val widthYd = layout.spec.widthYd
        val lengthYd = layout.spec.lengthYd
        fun wx(u: Float) = layout.left + u * upy
        fun wy(v: Float) = layout.top + v * upy
        private val pos = HashMap<String, Pt>()

        fun player(team: Team, u: Float, v: Float, faceU: Float? = null, faceV: Float? = null, label: String? = null): String {
            val (g2, id) = GraphicOps.addPlayer(g, team, wx(u), wy(v))
            val facing = if (faceU != null && faceV != null) facing(u, v, faceU, faceV) else null
            g = g2.copy(players = g2.players.map { if (it.id == id) it.copy(facingAngle = facing, label = label ?: it.label) else it })
            pos[id] = Pt(u, v)
            return id
        }

        fun at(id: String) = pos.getValue(id)

        fun cone(u: Float, v: Float, color: String = Palette.CONE) { g = GraphicOps.addEquipment(g, EquipmentType.CONE, wx(u), wy(v), color).first }

        fun equip(type: EquipmentType, u: Float, v: Float, color: String? = null) {
            val rot = if (type == EquipmentType.GOAL_FULL || type == EquipmentType.GOAL_MINI) GraphicOps.goalRotationFor(false, wx(u), wy(v)) else 0f
            g = GraphicOps.addEquipment(g, type, wx(u), wy(v), color, rot).first
        }

        /** A ball at [playerId]'s feet, attached so it follows the player. */
        fun ball(playerId: String) {
            val p = at(playerId)
            // Same world offset the editor uses for a ball snapped to a player's feet at fit zoom.
            val (g2, id) = GraphicOps.addEquipment(g, EquipmentType.BALL, wx(p.x) + BALL_DX, wy(p.y) + BALL_DY)
            g = g2.copy(equipment = g2.equipment.map { if (it.id == id) it.copy(attachedToPlayerId = playerId) else it })
        }

        fun looseBall(u: Float, v: Float) { g = GraphicOps.addEquipment(g, EquipmentType.BALL, wx(u), wy(v)).first }

        fun line(style: LineStyle, u0: Float, v0: Float, u1: Float, v1: Float, seq: Int? = null) {
            val (g2, id) = GraphicOps.addLine(g, style, wx(u0), wy(v0), wx(u1), wy(v1))
            g = if (seq == null) g2 else g2.copy(lines = g2.lines.map { if (it.id == id) it.copy(sequenceNumber = seq) else it })
        }

        fun pass(from: String, to: String, seq: Int? = null) { val a = at(from); val b = at(to); line(LineStyle.SOLID_PASS, a.x, a.y, b.x, b.y, seq) }

        fun zone(u0: Float, v0: Float, u1: Float, v1: Float, color: String = "#FFFFFF", alpha: Float = 0.1f) {
            val (g2, id) = GraphicOps.addZone(g, ZoneShape.RECTANGLE, wx(u0), wy(v0), wx(u1), wy(v1), color)
            g = g2.copy(zones = g2.zones.map { if (it.id == id) it.copy(alpha = alpha, isLocked = true) else it })
        }

        fun label(u: Float, v: Float, text: String) { g = GraphicOps.addLabel(g, wx(u), wy(v), text).first }

        fun facing(u: Float, v: Float, tu: Float, tv: Float): Float =
            GraphicOps.wrap(Math.toDegrees(atan2((tu - u).toDouble(), -(tv - v).toDouble())).toFloat())
    }

    /** The preset a W x L yard drill fits best (L along the pitch), and that drill's top-left corner on it. */
    private fun place(wYd: Float, lYd: Float, prefer: PitchPreset? = null): Triple<Sketch, Float, Float> {
        val w = min(wYd, lYd); val l = max(wYd, lYd)
        val preset = prefer?.takeIf { val s = PitchSpecs.of(it); w <= s.widthYd - 2 && l <= s.lengthYd - 2 } ?: when {
            l <= 36f -> PitchPreset.BLANK_GRASS
            w <= 68f && l <= 53f -> PitchPreset.HALF_PITCH
            else -> PitchPreset.FULL_11V11
        }
        val s = Sketch(preset)
        val ww = min(w, s.widthYd - 2f); val ll = min(l, s.lengthYd - 2f)
        return Triple(s, (s.widthYd - ww) / 2f, (s.lengthYd - ll) / 2f)
    }

    private fun prefer(text: String): PitchPreset? = when {
        Regex("\\bhalf[- ]?(pitch|field)\\b").containsMatchIn(text) -> PitchPreset.HALF_PITCH
        Regex("\\bfull[- ]?(pitch|field)\\b").containsMatchIn(text) -> PitchPreset.FULL_11V11
        else -> null
    }

    private fun neutralsIn(text: String, vs: MatchResult?): Int =
        vs?.groupValues?.get(3)?.toIntOrNull() ?: PLUS.find(text)?.let { (it.groupValues[1].ifEmpty { it.groupValues[2] }).toIntOrNull() } ?: 0

    // ---- rondo / possession box ----

    private fun rondo(text: String, vs: MatchResult?, d: Triple<Float, Float, Boolean>?, metres: Boolean): Built {
        val att = (vs?.groupValues?.get(1)?.toIntOrNull() ?: 4).coerceIn(2, 11)
        val def = (vs?.groupValues?.get(2)?.toIntOrNull() ?: if (att >= 5) 2 else 1).coerceIn(0, 11)
        val neutrals = neutralsIn(text, vs).coerceIn(0, 4)
        val possession = def >= 3 && att >= 3
        val side = when {
            possession -> sqrt((att + def + neutrals) * 45f).coerceIn(18f, 40f)
            att <= 3 -> 10f; att == 4 -> 12f; att == 5 -> 15f; att == 6 -> 18f; else -> 20f
        }.let { (it / 5f).roundToInt() * 5f }.coerceAtLeast(10f)
        val wYd = d?.first ?: side; val lYd = d?.second ?: wYd
        val (s, u0, v0) = place(wYd, lYd, prefer(text))
        val w = min(min(wYd, lYd), s.widthYd - 2f); val l = min(max(wYd, lYd), s.lengthYd - 2f)
        val cu = u0 + w / 2f; val cv = v0 + l / 2f

        s.zone(u0, v0, u0 + w, v0 + l, alpha = 0.08f)
        listOf(u0 to v0, u0 + w to v0, u0 + w to v0 + l, u0 to v0 + l).forEach { (u, v) -> s.cone(u, v) }

        val attackers = ArrayList<String>(); val defenders = ArrayList<String>()
        if (!possession) {
            // Attackers spaced evenly round the outside, starting mid-way along the bottom side.
            val per = 2f * (w + l)
            // Start where the attackers end up furthest from the corners (a player on a cone reads badly),
            // preferring the middle of the bottom side when that is as good.
            val corners = listOf(w / 2f, w / 2f + l, 1.5f * w + l, 1.5f * w + 2f * l)
            fun clearance(offset: Float) = (0 until att).minOf { i ->
                val d = (offset + per * i / att) % per
                corners.minOf { c -> minOf(abs(d - c), per - abs(d - c)) }
            }
            val step = per / att
            val offset = (0..40).map { it * step / 40f }.maxWith(compareBy<Float>({ (clearance(it) * 2f).roundToInt() }, { -minOf(it, step - it) }))
            for (i in 0 until att) {
                val (u, v) = perimeterPoint(u0, v0, w, l, offset + per * i / att, cornerGap = min(2f, min(w, l) / 5f))
                attackers += s.player(Team.HOME, u, v, cu, cv)
            }
            val r = (min(w, l) * 0.18f).coerceIn(2f, 5f)
            val centreTaken = neutrals > 0
            for (i in 0 until def) {
                if (def == 1 && !centreTaken) { defenders += s.player(Team.AWAY, cu, cv + 0.5f, cu, v0 + l); continue }
                val a = Math.toRadians(90.0 + 360.0 * i / def + if (def == 2) 90.0 else 0.0)
                val u = cu + (r * cos(a)).toFloat(); val v = cv + (r * sin(a)).toFloat()
                defenders += s.player(Team.AWAY, u, v, cu, v0 + l)
            }
            if (neutrals > 0) s.player(Team.NEUTRAL, cu, cv)
            if (neutrals > 1) for (i in 1 until neutrals) {
                val a = Math.toRadians(45.0 + 360.0 * i / neutrals); val rr = r * 1.8f
                s.player(Team.NEUTRAL, cu + (rr * cos(a)).toFloat(), cv + (rr * sin(a)).toFloat())
            }
        } else {
            val inner = Bounds(u0 + w * 0.18f, v0 + l * 0.18f, u0 + w * 0.82f, v0 + l * 0.82f)
            // One shared grid, teams interleaved like a chessboard, so nobody stands on anybody.
            val spots = spread(att + def, inner, 0f)
            val order = spots.indices.sortedBy { i -> spots[i].y * 1000 + spots[i].x }
            var a = 0; var dd = 0
            order.forEachIndexed { k, i ->
                val p = spots[i]
                val home = when { a >= att -> false; dd >= def -> true; else -> k % 2 == 0 || def * (k + 1) <= dd * (att + def) }
                if (home) { attackers += s.player(Team.HOME, p.x, p.y); a++ } else { defenders += s.player(Team.AWAY, p.x, p.y); dd++ }
            }
            // Neutrals on the two end lines, then the middle.
            val ends = listOf(Pt(cu, v0 + l), Pt(cu, v0), Pt(u0, cv), Pt(u0 + w, cv))
            for (i in 0 until neutrals) s.player(Team.NEUTRAL, ends[i].x, ends[i].y, cu, cv)
        }
        val carrier = attackers.first()
        s.ball(carrier)
        if (attackers.size >= 2) s.pass(carrier, attackers[1], 1)
        if (attackers.size >= 3 && !possession) s.pass(attackers[1], attackers[attackers.size / 2 + 1].takeIf { it != attackers[1] } ?: attackers.last(), 2)
        defenders.minByOrNull { val a = s.at(it); val b = s.at(carrier); hypot(a.x - b.x, a.y - b.y) }?.let { presser ->
            val a = s.at(presser); val b = s.at(carrier)
            val dist = hypot(b.x - a.x, b.y - a.y)
            if (dist > 3f) s.line(LineStyle.DASHED_RUN, a.x, a.y, a.x + (b.x - a.x) * (dist - 2.2f) / dist, a.y + (b.y - a.y) * (dist - 2.2f) / dist)
        }
        if (v0 >= 2.5f) s.label(cu, v0 - 1.3f, "${fmt(w, metres)} x ${fmt(l, metres)} ${if (metres) "m" else "yd"}")

        val size = "${fmt(w, metres)} x ${fmt(l, metres)} ${if (metres) "m" else "yd"}"
        val counts = "${att}v$def${if (neutrals > 0) "+$neutrals" else ""}"
        val title = if (possession) "$counts Possession Box" else "$counts Rondo"
        val ex = Exercise(
            title = "$title · $size", durationMinutes = if (possession) 16 else 12, sets = 4,
            repsOrInterval = if (possession) "3 min work / 1 min rest" else "2 min work / 1 min rest",
            fieldDimensions = size,
            intensityLoad = if (possession) IntensityLoad.MEDIUM_TACTICAL else IntensityLoad.LOW_TECHNICAL,
            rulesAndScoring = if (possession) "Keep possession; ${if (neutrals > 0) "neutrals play for the team on the ball, " else ""}8 passes scores a point. Win it and keep it to score."
                else "Two-touch on the outside. The defender who wins the ball swaps with the attacker who lost it; a pass through the middle (split pass) scores.",
            coachingPoints = if (possession) listOf("Make the pitch big when you have it, small when you lose it", "Third-man combinations to escape pressure", "Five-second counter-press on loss")
                else listOf("Open body shape: see two passing options before the ball arrives", "Pass to the far foot, away from the defender", "Defenders press as a pair: one presses, one cuts the split pass"),
            tags = if (possession) listOf("Possession", "Positional play") else listOf("Rondo", "Possession", "Warm-up"),
            graphic = s.g
        )
        val msg = if (possession) "$counts possession box, $size: both teams inside${if (neutrals > 0) ", neutrals on the ends" else ""}. Ball starts with blue #1."
            else "$counts rondo in a $size box: $att attackers on the outside, ${if (def == 1) "1 defender" else "$def defenders"} pressing inside. Ball starts with #1; arrows show the first pass and the press."
        return Built(s.g, ex, msg)
    }

    /** Point [dist] yards along the box outline, clockwise from the middle of the bottom side, kept off the corners. */
    private fun perimeterPoint(u0: Float, v0: Float, w: Float, l: Float, dist: Float, cornerGap: Float): Pair<Float, Float> {
        val legs = listOf(w / 2f, l, w, l, w / 2f)
        var d = dist % (2f * (w + l))
        var i = 0
        while (i < legs.size && d > legs[i]) { d -= legs[i]; i++ }
        fun gap(t: Float, len: Float, fromCorner: Boolean, toCorner: Boolean): Float {
            var x = t
            if (fromCorner && x < cornerGap) x = cornerGap
            if (toCorner && len - x < cornerGap) x = len - cornerGap
            return x
        }
        return when (i) {
            0 -> Pair(u0 + w / 2f + gap(d, w / 2f, false, true), v0 + l)                 // bottom, heading right
            1 -> Pair(u0 + w, v0 + l - gap(d, l, true, true))                           // right side, heading up
            2 -> Pair(u0 + w - gap(d, w, true, true), v0)                               // top, heading left
            3 -> Pair(u0, v0 + gap(d, l, true, true))                                   // left side, heading down
            else -> Pair(u0 + gap(d, w / 2f, true, false), v0 + l)                      // bottom again
        }
    }

    /** [n] points spread over [b] in staggered rows; [shift] (0..1 of a cell) offsets a second team. */
    private fun spread(n: Int, b: Bounds, shift: Float): List<Pt> {
        if (n <= 0) return emptyList()
        val rows = ceil(sqrt(n.toFloat())).toInt()
        val perRow = ceil(n.toFloat() / rows).toInt()
        val out = ArrayList<Pt>()
        val h = (b.maxY - b.minY); val w = (b.maxX - b.minX)
        var left = n
        for (r in 0 until rows) {
            val k = min(perRow, left); if (k <= 0) break
            val v = b.minY + h * (r + 0.5f + shift * 0.5f) / rows
            for (c in 0 until k) {
                val u = b.minX + w * (c + 0.5f + shift * 0.5f) / k
                out += Pt(u.coerceIn(b.minX, b.maxX), v.coerceIn(b.minY, b.maxY))
            }
            left -= k
        }
        return out
    }

    // ---- passing ladder ----

    private fun ladder(text: String, d: Triple<Float, Float, Boolean>?, metres: Boolean): Built {
        val wYd = min(d?.first ?: 10f, d?.second ?: 30f); val lYd = max(d?.first ?: 10f, d?.second ?: 30f)
        val step = EVERY.find(text)?.let { m -> toYd(m.groupValues[1].toFloat(), isMetres(m.groupValues[2], text, if (metres) MeasurementUnit.METERS else MeasurementUnit.YARDS)) }
            ?.coerceIn(2f, lYd) ?: (lYd / 3f)
        val (s, u0, v0) = place(wYd, lYd, prefer(text))
        val w = min(wYd, s.widthYd - 2f); val l = min(lYd, s.lengthYd - 2f)
        val gates = (floor(l / step + 0.01f).toInt() + 1).coerceIn(2, 10)
        val gv = (0 until gates).map { v0 + l - it * step }.let { list -> if (abs(list.last() - v0) > 0.5f && list.size < 10) list + v0 else list }
        val cu = u0 + w / 2f
        // Alternate tinted segments make the gates easy to read.
        for (i in 0 until gv.size - 1) s.zone(u0, gv[i + 1], u0 + w, gv[i], if (i % 2 == 1) "#FACC15" else "#FFFFFF", 0.1f)
        gv.forEach { v -> s.cone(u0, v); s.cone(u0 + w, v) }

        val total = PLAYERS.find(text)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(2, 16) ?: (gv.size + 2)
        val stations = gv.take(min(gv.size, total))
        val ids = stations.map { v -> s.player(Team.HOME, cu, v, cu, v - 1f) }
        // The rest queue behind the first gate, or beside it when there is no room behind.
        val queue = total - ids.size
        val bottomRoom = s.lengthYd - (v0 + l)
        for (k in 1..queue) {
            if (bottomRoom >= 2f * k + 0.5f) s.player(Team.HOME, cu, v0 + l + 2f * k, cu, v0)
            else s.player(Team.HOME, cu - 2f * k, v0 + l, cu, v0)
        }
        s.ball(ids.first())
        for (i in 0 until ids.size - 1) s.pass(ids[i], ids[i + 1], i + 1)
        if (ids.size >= 2) { val a = s.at(ids[0]); val b = s.at(ids[1]); s.line(LineStyle.DASHED_RUN, a.x + 1.2f, a.y - 0.5f, b.x + 1.2f, b.y + 1f) }
        if (v0 >= 2.5f) s.label(cu, v0 - 1.3f, "${fmt(w, metres)} x ${fmt(l, metres)} ${if (metres) "m" else "yd"}")

        val unitWord = if (metres) "m" else "yd"
        val size = "${fmt(w, metres)} x ${fmt(l, metres)} $unitWord"
        val ex = Exercise(
            title = "${fmt(w, metres)}x${fmt(l, metres)} Passing Ladder", durationMinutes = 12, sets = 4, repsOrInterval = "2 min work / 45 s rest",
            fieldDimensions = "$size (gates every ${fmt(step, metres)} $unitWord)",
            intensityLoad = IntensityLoad.LOW_TECHNICAL,
            rulesAndScoring = "Pass through each gate and follow your pass to the next station. Two-touch: receive across the body, pass with the back foot.",
            coachingPoints = listOf("Open hips on the half-turn to receive across the body", "Firm pass into the partner's back foot", "Follow the pass at speed to the next station"),
            tags = listOf("Passing", "Warm-up", "Technical"),
            graphic = s.g
        )
        return Built(s.g, ex, "${fmt(w, metres)} x ${fmt(l, metres)} $unitWord passing ladder: ${gv.size} gates ${fmt(step, metres)} $unitWord apart, ${playersLabel(total)}. Numbered passes run up the ladder; the dashed run is \"follow your pass\".")
    }

    // ---- small-sided game ----

    private fun smallSidedGame(text: String, vs: MatchResult?, d: Triple<Float, Float, Boolean>?, metres: Boolean): Built {
        val home = (vs?.groupValues?.get(1)?.toIntOrNull() ?: 4).coerceIn(1, 11)
        val away = (vs?.groupValues?.get(2)?.toIntOrNull() ?: home).coerceIn(0, 11)
        val neutrals = neutralsIn(text, vs).coerceIn(0, 4)
        val keepers = KEEPERS.containsMatchIn(text)
        val endZones = Regex("\\bend ?zones?\\b").containsMatchIn(text)
        val age = AGE.find(text)?.groupValues?.get(1)?.toIntOrNull()
        val outfield = home + away + neutrals
        val perPlayer = when { outfield <= 8 -> 80f; outfield <= 14 -> 100f; outfield <= 18 -> 120f; else -> 150f } *
            when { age == null -> 1f; age <= 8 -> 0.6f; age <= 10 -> 0.8f; else -> 1f }
        val autoW = sqrt(outfield * perPlayer / 1.4f).let { (it / 5f).roundToInt() * 5f }.coerceIn(15f, 70f)
        val autoL = (autoW * 1.4f / 5f).roundToInt().times(5f).coerceIn(20f, 110f)
        val wYd = d?.let { min(it.first, it.second) } ?: autoW
        val lYd = d?.let { max(it.first, it.second) } ?: autoL
        val (s, u0, v0) = place(wYd, lYd, prefer(text))
        val w = min(wYd, s.widthYd - 2f); val l = min(lYd, s.lengthYd - 2f)
        val cu = u0 + w / 2f; val cv = v0 + l / 2f

        s.zone(u0, v0, u0 + w, v0 + l, alpha = 0.06f)
        listOf(u0 to v0, u0 + w to v0, u0 + w to v0 + l, u0 to v0 + l, u0 to cv, u0 + w to cv).forEach { (u, v) -> s.cone(u, v) }
        val goalWord: String
        if (endZones) {
            val depth = (l * 0.12f).coerceIn(3f, 8f)
            s.zone(u0, v0, u0 + w, v0 + depth, "#2563EB", 0.14f); s.zone(u0, v0 + l - depth, u0 + w, v0 + l, "#FACC15", 0.14f)
            goalWord = "end zones"
        } else if (keepers) {
            s.equip(EquipmentType.GOAL_FULL, cu, v0); s.equip(EquipmentType.GOAL_FULL, cu, v0 + l)
            goalWord = "goals with keepers"
        } else {
            val n = GOAL_COUNT.find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { if (Regex("\\b(each|per)\\b").containsMatchIn(text)) it else (it + 1) / 2 }?.coerceIn(1, 3) ?: 1
            for (end in listOf(v0, v0 + l)) for (i in 0 until n) s.equip(EquipmentType.GOAL_MINI, u0 + w * (i + 1f) / (n + 1f), end)
            goalWord = if (n == 1) "a mini-goal at each end" else "$n mini-goals at each end"
        }

        // Home attacks the top goal from the bottom half; away mirrors it. Rows run from each team's own goal.
        val homeIds = formation(s, Team.HOME, home, u0, w, ownGoal = v0 + l, towards = v0, l)
        val awayIds = formation(s, Team.AWAY, away, u0, w, ownGoal = v0, towards = v0 + l, l, stagger = true)
        if (keepers) { s.player(Team.GOALKEEPER, cu, v0 + l - 1.2f, cu, v0); s.player(Team.GOALKEEPER, cu, v0 + 1.2f, cu, v0 + l) }
        val nSpots = listOf(Pt(u0, cv), Pt(u0 + w, cv), Pt(cu, cv))
        for (i in 0 until neutrals) {
            val p = nSpots.getOrElse(i) { Pt(u0 + w * (i + 1f) / (neutrals + 1f), cv) }
            s.player(Team.NEUTRAL, if (i == 2) cu + 2f else p.x, p.y, cu, cv)
        }
        if (homeIds.isNotEmpty()) {
            val carrier = homeIds.first(); s.ball(carrier)
            homeIds.getOrNull(min(2, homeIds.size - 1))?.takeIf { it != carrier }?.let { s.pass(carrier, it, 1) }
            homeIds.lastOrNull()?.takeIf { it != carrier && homeIds.size >= 3 }?.let { f ->
                val p = s.at(f); s.line(LineStyle.DASHED_RUN, p.x, p.y, (p.x + cu) / 2f, max(v0 + 2f, p.y - l * 0.18f), 2)
            }
        }
        val unitWord = if (metres) "m" else "yd"
        val size = "${fmt(w, metres)} x ${fmt(l, metres)} $unitWord"
        val counts = "${home}v$away${if (neutrals > 0) "+$neutrals" else ""}"
        val ex = Exercise(
            title = "$counts Small-Sided Game", durationMinutes = 20, sets = 4, repsOrInterval = "4 min games / 1 min rest",
            fieldDimensions = size,
            intensityLoad = IntensityLoad.HIGH_CONDITIONING,
            rulesAndScoring = when {
                endZones -> "Score by receiving a pass, under control, inside the end zone."
                keepers -> "Normal rules, kick-ins instead of throw-ins. Keepers restart quickly to trigger transitions."
                else -> "Score in any mini-goal. Kick-ins or dribble-ins from the sideline${if (neutrals > 0) "; neutrals play for the team in possession" else ""}."
            },
            coachingPoints = listOf("Width and depth when we have the ball", "First look forward when you win it", "Press together: the nearest player goes, the next covers"),
            tags = listOf("Small-sided game", "Transition"),
            graphic = s.g
        )
        val note = if (d == null) " Sized at about ${perPlayer.roundToInt()} sq yd per outfield player." else ""
        return Built(s.g, ex, "$counts small-sided game, $size, $goalWord.$note Blue attacks the top goal.")
    }

    /** Lines a team up in rows from its own goal: defence first, then midfield, then forwards. */
    private fun formation(s: Sketch, team: Team, n: Int, u0: Float, w: Float, ownGoal: Float, towards: Float, l: Float, stagger: Boolean = false): List<String> {
        if (n <= 0) return emptyList()
        val rows = when (n) {
            1 -> listOf(1); 2 -> listOf(1, 1); 3 -> listOf(2, 1); 4 -> listOf(1, 2, 1); 5 -> listOf(2, 2, 1); 6 -> listOf(3, 2, 1)
            7 -> listOf(3, 3, 1); 8 -> listOf(4, 3, 1); 9 -> listOf(4, 3, 2); 10 -> listOf(4, 4, 2); else -> listOf(4, 3, 3, 1).take(4).let { r -> if (r.sum() == n) r else listOf(4, 3, n - 7) }
        }
        val dir = if (towards < ownGoal) -1f else 1f
        val first = ownGoal + dir * l * 0.16f; val last = ownGoal + dir * l * 0.44f
        val ids = ArrayList<String>()
        rows.forEachIndexed { r, k ->
            val v = if (rows.size == 1) (first + last) / 2f else first + (last - first) * r / (rows.size - 1)
            for (i in 0 until k) {
                val frac = (i + 1f) / (k + 1f) + if (stagger && k > 1) 0.5f / (k + 1f) * (if (i % 2 == 0) 1 else -1) * 0.4f else if (stagger) 0.06f else 0f
                ids += s.player(team, u0 + w * frac.coerceIn(0.08f, 0.92f), v, u0 + w * frac, towards)
            }
        }
        return ids
    }

    // ---- build-out from the back ----

    private fun buildOut(text: String, vs: MatchResult?): Built {
        val home = (vs?.groupValues?.get(1)?.toIntOrNull() ?: 8).coerceIn(2, 11)
        val away = (vs?.groupValues?.get(2)?.toIntOrNull() ?: 6).coerceIn(0, 11)
        val s = Sketch(PitchPreset.HALF_PITCH)
        val goalU = s.widthYd / 2f
        // Builders: GK + outfield roles in the order they join the shape (CBs split wide, DM drops between).
        val roles = listOf(
            "CB" to Pt(21f, 13f), "CB" to Pt(49f, 13f), "DM" to Pt(35f, 22f), "FB" to Pt(5f, 24f), "FB" to Pt(65f, 24f),
            "CM" to Pt(22f, 33f), "CM" to Pt(48f, 33f), "AM" to Pt(35f, 42f), "W" to Pt(7f, 44f), "W" to Pt(63f, 44f), "ST" to Pt(35f, 50f)
        )
        val gk = s.player(Team.GOALKEEPER, goalU, 2.5f, goalU, 30f)
        val builders = roles.take(home - 1).map { (_, p) -> s.player(Team.HOME, p.x, p.y, p.x, p.y + 10f) }
        val pressSpots = listOf(Pt(35f, 15f), Pt(25f, 20f), Pt(45f, 20f), Pt(35f, 30f), Pt(17f, 30f), Pt(53f, 30f), Pt(35f, 39f), Pt(12f, 38f), Pt(58f, 38f), Pt(28f, 46f), Pt(42f, 46f))
        val pressers = pressSpots.take(away).map { p -> s.player(Team.AWAY, p.x, p.y, goalU, 5f) }
        val minis = GOAL_COUNT.find(text)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 4)
            ?: if (Regex("\\bmini[- ]?goals?\\b").containsMatchIn(text) || !Regex("\\b(end ?zone|gates?)\\b").containsMatchIn(text)) 2 else 0
        for (i in 0 until minis) s.equip(EquipmentType.GOAL_MINI, s.widthYd * (i + 1f) / (minis + 1f), s.lengthYd - 0.6f)
        if (minis == 0) s.zone(0.5f, s.lengthYd - 6f, s.widthYd - 0.5f, s.lengthYd - 0.5f, "#FACC15", 0.14f)

        s.ball(gk)
        builders.getOrNull(0)?.let { s.pass(gk, it, 1) }
        if (builders.size >= 3) s.pass(builders[0], builders[2], 2)
        builders.getOrNull(3)?.let { val p = s.at(it); s.line(LineStyle.DASHED_RUN, p.x, p.y, p.x + 1f, p.y + 11f, 3) }
        pressers.firstOrNull()?.let { val p = s.at(it); s.line(LineStyle.DASHED_RUN, p.x, p.y, 27f, 14f) }

        val outfield = home - 1
        val ex = Exercise(
            title = "${home}v$away Build-Out from the Back", durationMinutes = 20, sets = 4, repsOrInterval = "5 min / 1 min rest",
            fieldDimensions = "Half pitch (70 x 55 yd)",
            intensityLoad = IntensityLoad.MEDIUM_TACTICAL,
            rulesAndScoring = "Every rep starts with the keeper. Builders score by passing or dribbling through a mini-goal on the halfway line; the pressing team scores in the big goal.",
            coachingPoints = listOf("Centre-backs split to the edges of the box", "DM drops between the CBs when two press (Salida Lavolpiana)", "Find the third man to play through the first line of pressure"),
            tags = listOf("Build-up", "Playing out from the back", "Pressing"),
            graphic = s.g
        )
        return Built(
            s.g, ex,
            "${home}v$away build-out on a half pitch: keeper plus $outfield builders against $away pressers, " +
                (if (minis > 0) "$minis mini-goal${if (minis == 1) "" else "s"} on the halfway line. " else "a target zone at halfway. ") +
                "Arrows show the first two passes and the full-back's run."
        )
    }

    // ---- attacking the big goal (directional) ----

    /**
     * Attackers (Home) against defenders (Away) and a keeper at the big goal: "1v1 attacker against a centre-back
     * with a keeper", "2v1 attacking the 18", "10v8 attacking the goal with mini-goals on the halfway line".
     * Small games use the penalty box; bigger ones, or counter goals on the halfway line, a half pitch.
     */
    private fun attackGoal(text: String, vs: MatchResult): Built {
        val att = (vs.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 11)
        val def = (vs.groupValues[2].toIntOrNull() ?: 1).coerceIn(0, 10)
        val counters = HALFWAY.containsMatchIn(text) || Regex("\\bmini[- ]?goals?\\b").containsMatchIn(text)
        val big = att + def > 6 || counters
        val s = Sketch(if (big) PitchPreset.HALF_PITCH else PitchPreset.PENALTY_BOX)
        val gu = s.widthYd / 2f
        s.player(Team.GOALKEEPER, gu, 1.2f, gu, 20f)
        // Defenders from the edge of the box outwards; attackers in rows behind them, facing the goal.
        val defSpots = if (big) listOf(
            Pt(gu - 5f, 16f), Pt(gu + 5f, 16f), Pt(gu - 15f, 17f), Pt(gu + 15f, 17f), Pt(gu, 25f),
            Pt(gu - 10f, 27f), Pt(gu + 10f, 27f), Pt(gu - 22f, 26f), Pt(gu + 22f, 26f), Pt(gu, 34f)
        ) else listOf(Pt(gu, 17f), Pt(gu - 6f, 16f), Pt(gu + 6f, 16f), Pt(gu - 12f, 15f), Pt(gu + 12f, 15f))
        val defenders = defSpots.take(def).map { p -> s.player(Team.AWAY, p.x, p.y, gu, 40f) }
        val attSpots = if (big) listOf(
            Pt(gu, 36f), Pt(gu - 8f, 22f), Pt(gu + 8f, 22f), Pt(gu - 20f, 23f), Pt(gu + 20f, 23f), Pt(gu - 12f, 33f),
            Pt(gu + 12f, 33f), Pt(gu - 26f, 32f), Pt(gu + 26f, 32f), Pt(gu, 44f), Pt(gu - 5f, 29f)
        ) else listOf(Pt(gu, 25.5f), Pt(gu - 9f, 23f), Pt(gu + 9f, 23f), Pt(gu - 16f, 21f), Pt(gu + 16f, 21f), Pt(gu - 4f, 27f))
        val attackers = attSpots.take(att).map { p -> s.player(Team.HOME, p.x, p.y, gu, 0f) }
        val carrier = attackers.first()
        s.ball(carrier)
        val c = s.at(carrier)
        if (att == 1 || defenders.isEmpty()) {
            // Take the defender on: dribble past the front foot, then shoot across the keeper.
            s.line(LineStyle.SNAKED_DRIBBLE, c.x, c.y - 1f, gu - 4.5f, 13.5f, 1)
            s.line(LineStyle.SHOT, gu - 4.5f, 13.5f, gu + 3.2f, 0.3f, 2)
        } else {
            attackers.getOrNull(1)?.let { s.pass(carrier, it, 1); val p = s.at(it); s.line(LineStyle.SHOT, p.x, p.y, gu + 3.2f * if (p.x < gu) 1f else -1f, 0.3f, 2) }
            attackers.getOrNull(2)?.let { val p = s.at(it); s.line(LineStyle.DASHED_RUN, p.x, p.y, p.x + (gu - p.x) * 0.5f, 9f, 2) }
        }
        val minis = if (!counters) 0 else GOAL_COUNT.find(text)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 4) ?: 2
        for (i in 0 until minis) s.equip(EquipmentType.GOAL_MINI, s.widthYd * (i + 1f) / (minis + 1f), s.lengthYd - 0.6f)

        val counts = "${att}v$def"
        val oneVOne = att == 1 && def == 1
        val title = when {
            oneVOne -> "1v1 Attacker against a Centre-Back"
            else -> "$counts Attacking the Goal"
        }
        val rules = buildString {
            append("Attackers score in the big goal. ")
            append(if (minis > 0) "If the keeper or a defender wins it, they score by passing or dribbling into a mini-goal on the halfway line." else "If the keeper or a defender wins it, they score by dribbling over the start line.")
            if (oneVOne) append(" The attacker has 8 seconds to finish.")
        }
        val points = if (oneVOne) listOf("Attack the defender's front foot at speed", "Change of pace after the move, not before", "Finish early: low, across the keeper")
            else listOf("Stretch the back line: width and a runner in behind", "Play forward early, combine around the box", "Defenders: delay, cover, don't dive in")
        val ex = Exercise(
            title = title, durationMinutes = 20, sets = 4, repsOrInterval = if (oneVOne) "6 reps each, rotate roles" else "4 min / 1 min rest",
            fieldDimensions = if (big) "Half pitch (70 x 55 yd)" else "Penalty area and the D (54 x 28 yd)",
            intensityLoad = IntensityLoad.HIGH_CONDITIONING,
            rulesAndScoring = rules, coachingPoints = points,
            tags = listOf("Attacking", "Finishing", if (oneVOne) "1v1" else "Transition"),
            graphic = s.g
        )
        val where = if (big) "on a half pitch" else "at the edge of the box"
        val msg = "$counts $where: ${if (att == 1) "an attacker" else "$att attackers"} against " +
            "${if (def == 1) "a defender" else "$def defenders"} and a keeper, attacking the big goal" +
            (if (minis > 0) "; $minis counter mini-goal${if (minis == 1) "" else "s"} on the halfway line." else ".")
        return Built(s.g, ex, msg)
    }

    // ---- finishing ----

    private fun finishing(text: String, vs: MatchResult?): Built {
        val crossing = Regex("\\bcross(es|ing)?\\b").containsMatchIn(text)
        val attackers = (PLAYERS.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: Regex("(\\d{1,2})\\s*(?:attackers|strikers|shooters)").find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: vs?.groupValues?.get(1)?.toIntOrNull() ?: 4).coerceIn(1, 10)
        val defenders = (Regex("(\\d{1,2})\\s*defenders?").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: vs?.groupValues?.get(2)?.toIntOrNull() ?: 0).coerceIn(0, 4)
        val s = Sketch(PitchPreset.PENALTY_BOX)
        val gu = s.widthYd / 2f
        s.player(Team.GOALKEEPER, gu, 1.2f, gu, 20f)
        if (Regex("\\bmannequins?\\b").containsMatchIn(text)) { s.equip(EquipmentType.MANNEQUIN, gu - 3f, 13f); s.equip(EquipmentType.MANNEQUIN, gu + 3f, 13f) }
        val defSpots = listOf(Pt(gu - 2.5f, 10f), Pt(gu + 3f, 10.5f), Pt(gu - 7f, 12f), Pt(gu + 7f, 12f))
        repeat(defenders) { s.player(Team.AWAY, defSpots[it].x, defSpots[it].y, gu, 25f) }
        val title: String; val msg: String; val rules: String; val points: List<String>
        if (crossing) {
            val winger = s.player(Team.HOME, 6f, 9f, gu, 9f)
            val near = s.player(Team.HOME, gu - 4f, 21f, gu - 3f, 6f)
            val far = if (attackers >= 3) s.player(Team.HOME, gu + 4f, 22f, gu + 4f, 8f) else null
            for (k in 0 until max(0, attackers - 3)) s.player(Team.HOME, gu - 4f - 2f * (k + 1), 24f, gu, 6f)
            s.ball(winger)
            s.at(near).let { s.line(LineStyle.DASHED_RUN, it.x, it.y, gu - 3f, 6.5f, 1) }
            far?.let { s.at(it).let { p -> s.line(LineStyle.DASHED_RUN, p.x, p.y, gu + 4f, 8.5f, 1) } }
            s.line(LineStyle.SOLID_PASS, 6f, 9f, gu - 3f, 6.5f, 2)
            s.line(LineStyle.SHOT, gu - 3f, 6.5f, gu + 1.5f, 0.3f, 3)
            listOf(4f, 5.2f, 6.4f).forEach { s.looseBall(it, 11.5f) }
            title = "Crossing and Finishing"
            rules = "Winger crosses on the first or second touch; runners attack the near and far post. One point for a shot on target, three for a goal."
            points = listOf("Time the run: arrive, don't wait", "Near post attacks the front, far post holds the back", "Cross early into the space between keeper and defenders")
            msg = "Crossing and finishing in the box: a winger crosses, runners attack near and far post${if (defenders > 0) " against $defenders defender${if (defenders == 1) "" else "s"}" else ""}."
        } else {
            val server = s.player(Team.NEUTRAL, gu + 2f, 19.5f, gu, 26f)
            val first = s.player(Team.HOME, gu - 6f, 25f, gu + 2f, 19.5f)
            for (k in 1 until attackers) s.player(Team.HOME, gu - 6f - 2f * k, 25f, gu, 10f)
            s.ball(first)
            s.pass(first, server, 1)
            s.line(LineStyle.SOLID_PASS, gu + 2f, 19.5f, gu - 2.5f, 17f, 2)
            s.at(first).let { s.line(LineStyle.DASHED_RUN, it.x, it.y, gu - 2.5f, 17.5f, 2) }
            s.line(LineStyle.SHOT, gu - 2.5f, 17f, gu + 3.2f, 0.3f, 3)
            listOf(gu - 6f - 2f * attackers - 1f, gu - 6f - 2f * attackers - 0.2f, gu - 6f - 2f * attackers - 1.6f).forEach { s.looseBall(it.coerceAtLeast(1f), 26.8f) }
            title = "Lay-off and Finish"
            rules = "Pass into the server, run onto the lay-off and finish first time. Join the back of the queue. Keeper's save restarts with the next player."
            points = listOf("Shape the body before the ball arrives", "Low and hard across the keeper to the far post", "Follow in for rebounds")
            msg = "Finishing at the edge of the box: pass into the server, run onto the lay-off, shoot first time. ${playersLabel(attackers)} in the queue${if (defenders > 0) ", $defenders defending" else ""}."
        }
        val ex = Exercise(
            title = title, durationMinutes = 15, sets = 3, repsOrInterval = "4 min / 1 min rest",
            fieldDimensions = "Penalty area (44 x 18 yd)",
            intensityLoad = IntensityLoad.MEDIUM_TACTICAL,
            rulesAndScoring = rules, coachingPoints = points, tags = listOf("Finishing", "Shooting"),
            graphic = s.g
        )
        return Built(s.g, ex, msg)
    }

    // ---- plain grid ----

    private fun grid(text: String, d: Triple<Float, Float, Boolean>?, metres: Boolean): Built {
        val wYd = d?.let { min(it.first, it.second) } ?: 20f; val lYd = d?.let { max(it.first, it.second) } ?: wYd
        val (s, u0, v0) = place(wYd, lYd, prefer(text))
        val w = min(wYd, s.widthYd - 2f); val l = min(lYd, s.lengthYd - 2f)
        s.zone(u0, v0, u0 + w, v0 + l, alpha = 0.08f)
        listOf(u0 to v0, u0 + w to v0, u0 + w to v0 + l, u0 to v0 + l).forEach { (u, v) -> s.cone(u, v) }
        val n = PLAYERS.find(text)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 24) ?: 0
        val dribbling = Regex("\\bdribbl").containsMatchIn(text)
        spread(n, Bounds(u0 + w * 0.15f, v0 + l * 0.15f, u0 + w * 0.85f, v0 + l * 0.85f), 0f).forEach { p ->
            val id = s.player(Team.HOME, p.x, p.y); if (dribbling) s.ball(id)
        }
        if (v0 >= 2.5f) s.label(u0 + w / 2f, v0 - 1.3f, "${fmt(w, metres)} x ${fmt(l, metres)} ${if (metres) "m" else "yd"}")
        val size = "${fmt(w, metres)} x ${fmt(l, metres)} ${if (metres) "m" else "yd"}"
        val ex = Exercise(
            title = "$size Grid", durationMinutes = 10, fieldDimensions = size,
            intensityLoad = IntensityLoad.LOW_TECHNICAL,
            tags = listOfNotNull("Grid", if (dribbling) "Dribbling" else null),
            graphic = s.g
        )
        return Built(s.g, ex, "A $size grid with corner cones${if (n > 0) " and ${playersLabel(n)}${if (dribbling) ", each with a ball" else ""}" else ""}.")
    }

    // ---------------------------------------------------------------- editing the drill on the pitch

    /** Applies every clause of an edit request ("add 2 defenders and narrow the grid by 5 yards"); null if any clause is not an edit. */
    private fun edit(text: String, live: Graphic): Pair<Graphic, String>? {
        val clauses = text.split(Regex("\\s*(?:,|;|\\band then\\b|\\bthen\\b|\\band\\b)\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        if (clauses.isEmpty()) return null
        var g = live
        val said = ArrayList<String>()
        for (c in clauses) {
            val (next, msg) = editClause(c, g) ?: return null
            g = next; said += msg
        }
        return g to said.joinToString(" ")
    }

    /** "add an offside line", "draw a dashed line across", "put in a defensive line": a plain line, no arrowhead. */
    private val PLAIN_LINE_ASK = Regex(
        "^(?:please )?(?:add|draw|put|mark|show|create|set)\\s+(?:in\\s+)?(?:an?\\s+|the\\s+)?" +
            "(?:(dashed|dotted|solid|straight|plain)\\s+)?" +
            "(?:(offside|defensive|defending|defence|defense|back|halfway|half-way|half)\\s+)?" +
            "(?:(dashed|dotted|solid)\\s+)?line\\b(?!\\s*(?:up|of|from|between|to)\\b)"
    )

    private fun editClause(c: String, g: Graphic): Pair<Graphic, String>? {
        PLAIN_LINE_ASK.find(c)?.let { m -> return addPlainLine(g, m.groupValues[1].ifEmpty { m.groupValues[3] }, m.groupValues[2]) }
        // Tidy / straighten / fix alignment
        if (Regex("^(please )?(tidy|clean( it)? up|clean|straighten|align|fix|neaten|line up)\\b").containsMatchIn(c) && !Regex("\\d+\\s*players").containsMatchIn(c)) {
            val r = LayoutTidier.tidy(g)
            return r.graphic to if (r.changed) r.summary() else "Layout already tidy."
        }
        // Headcount
        val head = Regex("(?:rebalance|re-balance|balance|adjust|reduce|increase|change|make it|set|go|cut|scale)?\\D*?(?:to|for|with)?\\s*(\\d{1,2})\\s*players\\b").find(c)
        if (head != null && Regex("\\b(rebalance|re-balance|balance|reduce|increase|instead|only|now|make it|for|to|with|cut|go)\\b").containsMatchIn(c) && !c.startsWith("add") && !c.startsWith("remove")) {
            val n = head.groupValues[1].toInt().coerceIn(1, 40)
            val before = g.players.size
            val out = LayoutTidier.rebalanceHeadcount(g, n)
            val sides = listOf(Team.HOME, Team.AWAY).map { t -> out.players.count { it.team == t } }
            return out to "Re-balanced from $before to $n players (${sides[0]}v${sides[1]}${out.players.count { it.team == Team.NEUTRAL }.let { if (it > 0) "+$it" else "" }}${out.players.count { it.team == Team.GOALKEEPER }.let { if (it > 0) " plus ${if (it == 1) "a keeper" else "$it keepers"}" else "" }})."
        }
        // Add / remove players
        val addM = Regex("^(?:add|bring in|put in|include)\\s+(\\d{1,2})?\\s*(?:more\\s+|extra\\s+)?(defenders?|attackers?|players?|neutrals?|floaters?|jokers?)\\b").find(c)
        if (addM != null) {
            val n = (addM.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 11)
            val team = teamFor(addM.groupValues[2], g)
            val out = if (team == null) LayoutTidier.addPlayers(g, mapOf(Team.HOME to (n + 1) / 2, Team.AWAY to n / 2)) else LayoutTidier.addPlayers(g, mapOf(team to n))
            return out to "Added ${n} ${addM.groupValues[2].trimEnd('s')}${if (n == 1) "" else "s"} in the most open space."
        }
        val remM = Regex("^(?:remove|take (?:away|off|out)|drop|delete|lose)\\s+(\\d{1,2})?\\s*(defenders?|attackers?|players?|neutrals?|floaters?|jokers?)\\b").find(c)
        if (remM != null) {
            val n = (remM.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 11)
            val team = teamFor(remM.groupValues[2], g)
            val out = if (team == null) LayoutTidier.rebalanceHeadcount(g, g.players.size - n) else LayoutTidier.removeFromTeam(g, team, n)
            return out to "Removed ${g.players.size - out.players.size} ${remM.groupValues[2].trimEnd('s')}${if (g.players.size - out.players.size == 1) "" else "s"}."
        }
        // Resize the grid
        val resize = Regex("\\b(narrow|widen|shrink|enlarge|lengthen|shorten|make (?:it|the grid|the box|the area)? ?(bigger|smaller|wider|narrower|longer|shorter))\\b").find(c)
        if (resize != null) {
            val word = resize.groupValues[2].ifEmpty { resize.groupValues[1] }
            val amount = BY_AMOUNT.find(c)?.let { toYd(it.groupValues[1].toFloat(), isMetres(it.groupValues[2], c, g.displayUnit)) } ?: 5f
            val (across, along) = when (word) {
                "narrow", "narrower" -> -amount to 0f; "widen", "wider" -> amount to 0f
                "shorten", "shorter" -> 0f to -amount; "lengthen", "longer" -> 0f to amount
                "shrink", "smaller" -> -amount to -amount; else -> amount to amount
            }
            val out = resizeGrid(g, across, along) ?: return null
            val unitShort = if (g.displayUnit == MeasurementUnit.METERS) "m" else "yd"
            val past = mapOf(
                "narrow" to "Narrowed", "narrower" to "Narrowed", "widen" to "Widened", "wider" to "Widened",
                "shorten" to "Shortened", "shorter" to "Shortened", "lengthen" to "Lengthened", "longer" to "Lengthened",
                "shrink" to "Shrank", "smaller" to "Shrank", "enlarge" to "Enlarged", "bigger" to "Enlarged"
            ).getValue(word)
            return out to "$past the area by ${fmt(amount, g.displayUnit == MeasurementUnit.METERS)} $unitShort."
        }
        // Mirror / flip / turn
        if (Regex("^(mirror|flip)\\b").containsMatchIn(c)) {
            val vertical = Regex("\\b(top|bottom|vertical(ly)?|upside|up and down|ends)\\b").containsMatchIn(c)
            return (if (vertical) GraphicOps.mirrorY(g) else GraphicOps.mirrorX(g)) to (if (vertical) "Mirrored top to bottom." else "Mirrored left to right.")
        }
        if (Regex("^(rotate|turn)\\b.*\\b(pitch|field|horizontal|vertical|sideways|90)\\b").containsMatchIn(c) ||
            Regex("^make (it|the pitch) (horizontal|vertical)").containsMatchIn(c)) {
            val wantH = when { c.contains("horizontal") || c.contains("sideways") -> true; c.contains("vertical") -> false; else -> !g.isHorizontalPitch }
            if (wantH == g.isHorizontalPitch) return g to "The pitch is already ${if (wantH) "horizontal" else "vertical"}."
            return GraphicOps.togglePitchOrientation(g) to "Turned the pitch ${if (wantH) "horizontal" else "vertical"}."
        }
        return null
    }

    /**
     * A plain line across the drill (no arrowhead, `hasArrow` false): an offside or defensive line sits with the
     * defending team and is dashed; a halfway or generic line sits across the middle and is solid unless asked.
     */
    private fun addPlainLine(g: Graphic, styleWord: String, kind: String): Pair<Graphic, String> {
        val lay = PitchLayout.of(g); val upy = lay.upy
        val horizontal = g.isHorizontalPitch
        val lo = if (horizontal) lay.left else lay.top; val hi = if (horizontal) lay.right else lay.bottom
        val mid = (lo + hi) / 2f
        fun along(x: Float, y: Float) = if (horizontal) x else y
        fun across(x: Float, y: Float) = if (horizontal) y else x
        val defenders = (g.players.filter { it.team == Team.AWAY }.ifEmpty { g.players.filter { it.team == Team.HOME } })
        val field = defenders.filter { it.team != Team.GOALKEEPER }.ifEmpty { defenders }
        val pos = when {
            kind == "offside" && field.isNotEmpty() -> {
                val c = field.map { along(it.x, it.y) }.average().toFloat()
                if (c < mid) field.minOf { along(it.x, it.y) } else field.maxOf { along(it.x, it.y) }
            }
            kind in listOf("defensive", "defending", "defence", "defense", "back") && field.isNotEmpty() ->
                field.map { along(it.x, it.y) }.average().toFloat()
            else -> mid
        }.coerceIn(lo, hi)
        val xs = g.players.map { across(it.x, it.y) } + g.equipment.map { across(it.x, it.y) } + g.zones.flatMap { listOf(across(it.x, it.y), across(it.x + it.width, it.y + it.height)) }
        val acLo = if (horizontal) lay.top else lay.left; val acHi = if (horizontal) lay.bottom else lay.right
        val a0 = if (xs.size >= 2) (xs.min() - 4f * upy).coerceAtLeast(acLo) else acLo
        val a1 = if (xs.size >= 2) (xs.max() + 4f * upy).coerceAtMost(acHi) else acHi
        val dashed = styleWord == "dashed" || styleWord == "dotted" || (styleWord.isEmpty() && (kind == "offside" || kind in listOf("defensive", "defending", "defence", "defense", "back")))
        val style = if (dashed) LineStyle.DASHED_RUN else LineStyle.SOLID_PASS
        val (x0, y0, x1, y1) = if (horizontal) listOf(pos, a0, pos, a1) else listOf(a0, pos, a1, pos)
        val out = GraphicOps.addLine(g, style, x0, y0, x1, y1, Palette.PLAIN_LINE, false, hasArrow = false).first
        val name = when { kind == "offside" -> "offside "; kind.isNotEmpty() && kind != "halfway" && kind != "half-way" && kind != "half" -> "defensive "; kind.isNotEmpty() -> "halfway "; else -> "" }
        return out to "Added a ${if (dashed) "dashed " else ""}${name}line across the drill. Drag its ends to move it."
    }

    private fun teamFor(word: String, g: Graphic): Team? = when {
        word.startsWith("defender") -> if (g.players.any { it.team == Team.AWAY } || g.players.none { it.team == Team.HOME }) Team.AWAY else Team.HOME
        word.startsWith("attacker") -> Team.HOME
        word.startsWith("neutral") || word.startsWith("floater") || word.startsWith("joker") -> Team.NEUTRAL
        else -> null
    }

    /**
     * Changes the drill area by [acrossYd] (across the pitch) and [alongYd] (along it): the biggest zone, or the
     * cones' box, grows or shrinks about its centre and everything inside moves with it proportionally.
     */
    fun resizeGrid(g: Graphic, acrossYd: Float, alongYd: Float): Graphic? {
        val layout = PitchLayout.of(g); val upy = layout.upy
        val zone = g.zones.maxByOrNull { it.width * it.height }?.takeIf { it.width > 3 * upy && it.height > 3 * upy }
        val markers = g.equipment.filter { it.type == EquipmentType.CONE || it.type == EquipmentType.DISC_MARKER }
        val box = when {
            zone != null -> Bounds(zone.x, zone.y, zone.x + zone.width, zone.y + zone.height)
            markers.size >= 3 -> Bounds(markers.minOf { it.x }, markers.minOf { it.y }, markers.maxOf { it.x }, markers.maxOf { it.y })
            else -> return null
        }
        val dx = (if (g.isHorizontalPitch) alongYd else acrossYd) * upy
        val dy = (if (g.isHorizontalPitch) acrossYd else alongYd) * upy
        val w = box.maxX - box.minX; val h = box.maxY - box.minY
        val nw = (w + dx).coerceIn(3f * upy, layout.right - layout.left); val nh = (h + dy).coerceIn(3f * upy, layout.bottom - layout.top)
        val cx = ((box.minX + box.maxX) / 2f).coerceIn(layout.left + nw / 2f, layout.right - nw / 2f)
        val cy = ((box.minY + box.maxY) / 2f).coerceIn(layout.top + nh / 2f, layout.bottom - nh / 2f)
        val sx = if (w > 0) nw / w else 1f; val sy = if (h > 0) nh / h else 1f
        val ocx = (box.minX + box.maxX) / 2f; val ocy = (box.minY + box.maxY) / 2f
        val margin = 3f * upy
        fun inside(x: Float, y: Float) = x in box.minX - margin..box.maxX + margin && y in box.minY - margin..box.maxY + margin
        fun nx(x: Float) = cx + (x - ocx) * sx
        fun ny(y: Float) = cy + (y - ocy) * sy
        val moved = HashMap<String, Pt>()
        val players = g.players.map { p -> if (inside(p.x, p.y)) p.copy(x = nx(p.x), y = ny(p.y)).also { moved[p.id] = Pt(it.x - p.x, it.y - p.y) } else p }
        val equipment = g.equipment.map { e ->
            val follow = e.attachedToPlayerId?.let { moved[it] }
            when {
                follow != null -> e.copy(x = e.x + follow.x, y = e.y + follow.y)
                inside(e.x, e.y) -> e.copy(x = nx(e.x), y = ny(e.y))
                else -> e
            }
        }
        val lines = g.lines.map { l ->
            if (!inside(l.startX, l.startY) && !inside(l.endX, l.endY)) l
            else l.copy(startX = nx(l.startX), startY = ny(l.startY), endX = nx(l.endX), endY = ny(l.endY), controlX = l.controlX?.let(::nx), controlY = l.controlY?.let(::ny))
        }
        val zones = g.zones.map { z ->
            if (!inside(z.x + z.width / 2f, z.y + z.height / 2f)) z
            else z.copy(x = nx(z.x), y = ny(z.y), width = z.width * sx, height = z.height * sy)
        }
        val labels = g.labels.map { t -> if (inside(t.x, t.y)) t.copy(x = nx(t.x), y = ny(t.y)) else t }
        val unitText = { yd: Float -> if (g.displayUnit == MeasurementUnit.METERS) "${(yd * 0.9144f).roundToInt()}" else "${yd.roundToInt()}" }
        val unitShort = if (g.displayUnit == MeasurementUnit.METERS) "m" else "yd"
        // A size label inside the area ("15 x 15 yd") is rewritten to the new size.
        val sizeLabel = Regex("^\\d+(\\.\\d+)?\\s*x\\s*\\d+(\\.\\d+)?\\s*(yd|m|yards|metres|meters)$")
        val acrossW = if (g.isHorizontalPitch) nh else nw; val alongL = if (g.isHorizontalPitch) nw else nh
        val relabelled = labels.map { t -> if (sizeLabel.matches(t.text.trim().lowercase())) t.copy(text = "${unitText(acrossW / upy)} x ${unitText(alongL / upy)} $unitShort") else t }
        return Codec.sanitize(g.copy(players = players, equipment = equipment, lines = lines, zones = zones, labels = relabelled))
    }
}
