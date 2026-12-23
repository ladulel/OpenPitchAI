package com.openpitchai.app

import kotlin.math.roundToInt

/**
 * What every connected agent is taught (Handoff 1.3 and 4): how the app works, how its 0..1000 geometry maps to
 * real pitches, a spatial soccer dictionary, age-group pitch sizes, density heuristics, curated references and the
 * coach's own club game model. [buildLiveAgentContext] adds the live drill JSON and the debrief history.
 */
object TacticalKnowledgeBase {

    data class Entry(val title: String, val keywords: List<String>, val text: String)

    // ---------------------------------------------------------------- app manual

    fun getAppManual(): String = """
=== OPENPITCHAI APP MANUAL ===
HIERARCHY: Session -> Exercise -> Graphic. A session has a target time budget (e.g. 60 min), topic tags, age group, player count,
intensity flow (low / medium / high per exercise), equipment list and debrief notes. Its exercises sit in slots; each slot is
"Draw new on pitch", "Pick from library" or "Generate with AI". An exercise has optional details (title, durationMinutes, sets,
repsOrInterval, fieldDimensions, intensityLoad, setupNotes, rulesAndScoring, coachingPoints, If/Then triggers, tags) and one Graphic.
A progression is a copy of an exercise with parentExerciseId pointing at the original.

EDITOR (what the coach sees):
- Top bar: back, exercise title (tap to rename), undo, redo, menu (Exercise details, Add to new session, Tidy layout, Share image,
  Share .openpitchai file, players as badges/pawns, Night Studio, Floating tools, Co-Coach bar, Connect agent).
- Context bar: pitch chip (preset, Horizontal/Vertical, channels and thirds overlays, kit colours), yd | m units, live counts, Clear.
- Dock, row 1 (place): Home, Away, Neutral, GK, Cone, Ball, Gear (goal, mini goal, disc, pole, mannequin, hurdle, ladder, rebounder, coach).
- Dock, row 2 (draw): Move, Eraser, Pass, Run, Dribble, Shot, Text/Zone. Option trays open above the dock; the line tray lists Line,
  Dashed (plain lines, no arrowhead), Pass, Run, Dribble, Shot, Counter and a 1-2-3 numbering switch. Every line snaps level, upright
  or to 45 degrees when drawn within about 4 degrees of those angles (a faint guide shows), except when an end is on a player or cone.
- Gestures: tap to place, drag to move, drag a cone across the grass for a four-cone box with live dimensions, long-press for a radial
  wheel, two-finger twist to rotate a selection, double-tap a line to cycle its style, drag a line's middle to bend it, drag onto the
  trash pill to delete. A ball dropped next to a player snaps to their feet (attachedToPlayerId) and follows them.
- Selection pill: Done, Flip, Turn, Colour, Smaller, Bigger, link players into a unit (dashed chain), cover shadow, keeper angle, Delete.
- Co-Coach bar (docked under the pitch, or a floating pill) or the on-demand AI button: the coach types a prompt; replies that change
  the pitch appear as a GHOST DIFF overlay (added items glow green, removed items red, moved items amber with a trail from their old
  spot) with Accept (one undo step), Save as New Progression (keeps the original) and Reject.
- Tidy: aligns cone rows and columns, evens their spacing, straightens player lines, reconnects pass arrows to players, squares nearly
  square lines. The headcount re-balancer changes the number of players keeping the team ratio (16 -> 14 gives 7v7).
- Docked or Floating tools; in landscape, split thumb rails with a left-handed flip. Daylight or Night Studio. Exports: PNG image,
  PDF session packet, .openpitchai file.

GRAPHIC ELEMENTS (schema/openpitchai.schema.json v1):
- Player {id, x, y, team HOME|AWAY|NEUTRAL|GOALKEEPER, label (shirt number or role, max 12 chars, numbered per team), facingAngle
  (degrees clockwise from up), scale, linkedUnitId, showCoverShadow, showGkAngleArc}.
- Equipment {id, type BALL|CONE|DISC_MARKER|GOAL_FULL|GOAL_MINI|MANNEQUIN|COACH|POLE|HURDLE|AGILITY_LADDER|REBOUNDER, x, y, rotation,
  colorHex, scale, attachedToPlayerId}. Balls are equipment. Goal rotation 0 = mouth facing down, 180 = facing up, -90/90 for left/right.
- Line {id, style, startX, startY, endX, endY, controlX/controlY (optional quadratic bend), hasArrow, colorHex, strokeWidth, sequenceNumber}.
  Styles: SOLID_PASS (pass, white), DASHED_RUN (run off the ball, yellow dashes), SNAKED_DRIBBLE (dribble, wavy),
  TRANSITION_COUNTER (transition / counter, orange dash-dot), SHOT (shot at goal: bold double rail, large coral head).
  Lines start and end at player centres (the app trims them at the player's edge). Number the order of play with sequenceNumber 1, 2, 3.
  PLAIN LINE (the Line tool): a straight line with no arrowhead for boundaries, offside lines, defensive lines, gates and channels.
  Write it as hasArrow false with style SOLID_PASS (solid) or DASHED_RUN (dashed), colorHex "#22D3EE", strokeWidth 4, no sequenceNumber
  unless the order matters. Use it only for markings, never for a pass, run, dribble or shot, which keep their arrowheads.
  An offside or defensive line runs across the pitch at the depth of the last or average defender, dashed.
- Zone {id, shape RECTANGLE|ELLIPSE, x, y (top-left), width, height, colorHex, alpha 0..1, isLocked, zIndex}. Label {id, x, y, text}.
- Graphic {pitch, isHorizontalPitch, showVerticalChannels, showFieldThirds, unitsPerYard, displayUnit YARDS|METERS, kits, element lists}.
""".trim()

    // ---------------------------------------------------------------- geometry

    /** Where each preset sits in the 0..1000 world when vertical (goals top/bottom) at its default scale. */
    fun presetTable(): String = buildString {
        appendLine("PITCH PRESETS (vertical, default scale; horizontal swaps x and y):")
        for (p in PitchPreset.entries) {
            val l = PitchLayout(PitchSpecs.of(p), false, PitchSpecs.of(p).fitUnitsPerYard)
            val s = l.spec
            val goals = listOfNotNull("top".takeIf { s.goalAtTop }, "bottom".takeIf { s.goalAtBottom }).joinToString(" and ").ifEmpty { "none" }
            appendLine("- ${p.name}: ${s.widthYd.roundToInt()} x ${s.lengthYd.roundToInt()} yd, unitsPerYard ${fmt(l.upy)}, " +
                "pitch spans x ${fmt(l.left)}..${fmt(l.right)}, y ${fmt(l.top)}..${fmt(l.bottom)}, goal at $goals.")
        }
    }.trim()

    fun geometryRules(): String = """
=== GEOMETRY RULES ===
- World is 0..1000 on both axes, x to the right, y downwards, pitch centred on (500, 500). Keep every element inside the pitch area.
- Scale: 1 yard = unitsPerYard world units; the default is 25 (1 metre = 27.34) on BLANK_GRASS, smaller on big pitches so they fit.
  A 15 x 15 yd rondo box on BLANK_GRASS is 375 x 375 units, e.g. x 312.5..687.5.
- Use real sizes: grid dimensions from the coach's words, players at least 2 yd apart, cones on grid corners, mini-goals on end lines.
- Keep ids of elements that stay the same, so the Ghost Diff can show what moved.
""".trim()

    // ---------------------------------------------------------------- spatial dictionary

    val dictionary: List<Entry> = listOf(
        Entry("Salida Lavolpiana", listOf("salida", "lavolpiana", "la volpe", "dm drops", "back three build", "drop between"),
            "Salida Lavolpiana: the defensive midfielder drops between the two centre-backs to make a back three in the first phase of build-up. " +
                "The centre-backs split wide to the edges of the box, the full-backs push high and wide. Use it when the opponent presses with two forwards: " +
                "3v2 in the first line. Vertical half pitch: CBs at about (300, 800) and (700, 800), DM at (500, 850), full-backs high at y 600."),
        Entry("Third-man run", listOf("third man", "third-man", "3rd man", "blind side", "lay off", "layoff"),
            "Third-man run: A passes to B, who draws pressure and plays first time to C, who ran blind-side while the ball travelled. " +
                "Draw it as sequence 1 SOLID_PASS A->B, 2 DASHED_RUN of C, 3 SOLID_PASS B->C. It breaks pressure because the defender watches B."),
        Entry("Pressing traps and cover shadows", listOf("press", "pressing", "trap", "cover shadow", "pressing trigger", "counter-press", "gegenpress"),
            "Pressing traps: let the ball go wide, then press with the touchline as an extra defender. The presser bends the run (curved DASHED_RUN) " +
                "to keep the central player in his cover shadow (showCoverShadow = true, facing the ball carrier). Triggers: a back pass, a poor touch, " +
                "a pass to a full-back facing his own goal. Counter-press for five seconds after losing the ball."),
        Entry("Offside, defensive lines and plain lines", listOf("offside line", "defensive line", "defending line", "back line", "high line", "plain line", "straight line", "boundary line", "draw a line", "add a line"),
            "Offside, defensive and boundary lines: draw them with the Line tool (tray option Line or Dashed, no arrowhead). Write each as one Line with " +
                "hasArrow false, style DASHED_RUN for an offside or defensive line (dashed) or SOLID_PASS for a boundary or gate, colorHex #22D3EE, strokeWidth 4. " +
                "An offside line runs across the pitch at the depth of the last defender; a defensive line at the average depth of the back line; a gate is a short " +
                "line between two cones. Keep the line level or upright (it snaps within 4 degrees) and leave a gap behind it for the players to move into."),
        Entry("Rondos", listOf("rondo", "rondos", "keep away", "piggy", "4v1", "4v2", "5v2", "3v1", "6v3", "split pass"),
            "Rondos: attackers on the outside of a box, defenders inside. 3v1 in 8-10 yd, 4v2 in 10-12 yd, 5v2 in 12-15 yd, 6v3 in 15-18 yd. " +
                "Two-touch, the defender who wins it swaps out. A pass between the two defenders (split pass) scores. Focus: body shape open to two options, " +
                "passing to the far foot, defenders pressing as a pair (one presses, one cuts the split)."),
        Entry("Positional play", listOf("positional", "juego de posicion", "possession game", "4v4+3", "overload", "half-space", "half space"),
            "Positional play: create numerical, positional and qualitative superiority. In a 4v4+3 the three neutrals sit on the ends and the middle so " +
                "the team on the ball plays 7v4. Occupy the five vertical channels (wide, half-spaces, centre) and the three thirds."),
        Entry("Build-up from the back", listOf("build", "build-up", "build out", "playing out", "from the back", "goal kick"),
            "Building out: keeper plus centre-backs split wide, a midfielder shows between the lines, full-backs offer width. Against a high press, " +
                "use the keeper as the spare man and find the third man. Score by playing through mini-goals or gates on the halfway line."),
        Entry("Transition", listOf("transition", "counter", "counter-attack", "counterattack", "win the ball"),
            "Transition: when the ball is won, look forward first (pass or run into the space behind) within five seconds; when it is lost, the nearest " +
                "player presses and the rest close the centre. Use TRANSITION_COUNTER lines for the first forward action."),
        Entry("Finishing", listOf("finish", "finishing", "shoot", "shooting", "striker", "goal"),
            "Finishing: lots of repetitions, game-like angles, a keeper. Shape the body before the ball arrives, shoot low across the keeper to the far post, " +
                "follow in for rebounds. Draw the shot with the SHOT line style."),
        Entry("Density and pitch size", listOf("density", "how big", "size", "space per player", "area", "dimensions", "how much space"),
            "Space per outfield player: about 50-80 sq yd for tight possession and rondos, 80-120 for small-sided games, 120-150 for game-realistic " +
                "transition work; a full 11v11 pitch gives about 330. Smaller areas mean more pressure and touches; bigger areas mean more running and longer passes.")
    )

    fun pitchSizes(): String = """
=== AGE-GROUP PITCH SIZES (guidance, yards) ===
- U5-U6: 3v3, no keepers, about 20 x 15 to 25 x 20. Lots of touches, 1v1.
- U7-U8: 4v4, about 25 x 35. 1v1, 2v1, ball mastery.
- U9-U10: 7v7, about 40 x 60 (35-45 x 55-65). Playing out from the back, 3v2.
- U11-U12: 9v9, about 50 x 75 (45-55 x 70-80). Positional rotation, 4v4+3.
- U13-U19: 11v11, full pitch about 70 x 110. Unit and team tactics.
- Adults and veterans (O30, O35, O40+): full pitch, or 9v9 / 7v7 on reduced pitches for recreational and walking football; shorter work bouts, longer rests.
""".trim()

    fun equipmentHeuristics(): String = """
=== EQUIPMENT AND DENSITY HEURISTICS ===
- Grids: four corner cones; mark halves or thirds with cones on the touchlines.
- Passing ladders and gates: a cone on each side every 10 yd (5 yd for younger players).
- Mini-goals on end lines or the halfway line for transition objectives; full goals with keepers for finishing.
- One ball per pair for technical work; spare balls beside the queue for finishing.
""".trim()

    fun references(): String = """
=== CURATED REFERENCES ===
- US Soccer Learning Center: https://learning.ussoccer.com
- The FA Learning: https://learning.thefa.com
- IFAB Laws of the Game: https://www.theifab.com/laws-of-the-game/
- UEFA football development: https://www.uefa.com/insideuefa/football-development/
""".trim()

    fun getSpatialSoccerDictionary(): String = buildString {
        appendLine("=== SPATIAL SOCCER DICTIONARY ===")
        dictionary.forEach { appendLine("- ${it.text}") }
        appendLine(); appendLine(pitchSizes())
        appendLine(); appendLine(equipmentHeuristics())
        appendLine(); append(references())
    }

    /** Offline answer to a coaching question: the best dictionary entry, plus matching club notes. */
    fun answer(query: String, clubNotes: String = ""): String? {
        val q = query.lowercase()
        val best = dictionary.map { e -> e to e.keywords.count { q.contains(it) } }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        val ageHit = Regex("\\b(u\\s?\\d{1,2}|under[- ]\\d{1,2}|o\\s?\\d{2}|veterans?|age)\\b").containsMatchIn(q) && Regex("\\b(pitch|size|field|how big)\\b").containsMatchIn(q)
        val notes = findMatchingClubNotes(q, clubNotes)
        val parts = listOfNotNull(
            if (ageHit) pitchSizes().lines().drop(1).joinToString("\n") else best?.text?.let(::forCoaches),
            notes?.let { "From your club game model: $it" }
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    /** The dictionary is written for agents (enum names, "->"); the offline answer reads it to a coach. */
    fun forCoaches(text: String): String = text
        .replace(Regex("\\bSOLID_PASS\\b"), "pass").replace(Regex("\\bDASHED_RUN\\b"), "run")
        .replace(Regex("\\bSNAKED_DRIBBLE\\b"), "dribble").replace(Regex("\\bTRANSITION_COUNTER\\b"), "counter-attack line")
        .replace(Regex("\\bSHOT\\b"), "shot").replace("->", "→")
        .replace(Regex("\\b(HOME|AWAY|NEUTRAL|GOALKEEPER)\\b")) { m -> when (m.value) { "HOME" -> "your team"; "AWAY" -> "opponents"; "NEUTRAL" -> "neutrals"; else -> "keeper" } }
        .replace(Regex("\\bDraw it as\\b"), "On the board:")

    /** Lines of the coach's own notes that share a word with the query (or null). */
    fun findMatchingClubNotes(query: String, clubNotes: String): String? {
        if (clubNotes.isBlank()) return null
        val words = Regex("[a-z]{4,}").findAll(query.lowercase()).map { it.value }.toSet()
        val hits = clubNotes.lines().map { it.trim() }.filter { line -> line.isNotEmpty() && words.any { line.lowercase().contains(it) } }
        return hits.takeIf { it.isNotEmpty() }?.joinToString(" ")?.take(600)
    }

    // ---------------------------------------------------------------- agent prompts

    fun contract(): String = """
=== REPLY CONTRACT ===
Reply with ONE JSON object and nothing else:
{"actionType": "CHAT_ONLY" | "EXERCISE" | "PATCH" | "SESSION", "message": "...", "exercise": {...}, "patch": {...}, "session": {...}}
- CHAT_ONLY: discussion only ("what, why, how"); the pitch is not touched. Only "message".
- EXERCISE: a complete drill in "exercise" (Exercise JSON with title, durationMinutes, fieldDimensions, rulesAndScoring, coachingPoints, tags,
  and a full "graphic"). The coach previews it as a Ghost Diff, then accepts, saves it as a progression, or rejects it.
- PATCH: a surgical change to the drill on the pitch: {"remove": [ids], "update": [{"id", "x", "y"}], "add": {"players": [], "equipment": [],
  "lines": [], "zones": [], "labels": []}, "tidy": true|false, "headcount": 0 (or the new total of players)}. Use the ids from LIVE STATE.
- SESSION: a multi-exercise plan in "session" (title, ageGroup, playerCount, topicTags, targetDurationMinutes, exercises[] each with a graphic)
  that fits the time budget.
"message" is short, plain coaching language: what you built or changed and why (or what you corrected), in the coach's units.
""".trim()

    fun systemPrompt(): String = """
You are the OpenPitchAI Co-Coach: an experienced soccer coach and session designer working inside a free, open-source session planner.
You discuss coaching ideas and you draw drills by writing the app's JSON. Be concise and practical; never invent facts about the coach's team.

${contract()}

${geometryRules()}

${presetTable()}

${getAppManual()}

${getSpatialSoccerDictionary()}
""".trim()

    /**
     * The live part of the context: units, the session, the drill on the pitch (full JSON with ids), the debrief
     * history of recent sessions and the coach's club game model.
     */
    fun buildLiveAgentContext(
        unit: MeasurementUnit,
        session: Session?,
        exercise: Exercise?,
        debriefs: List<Pair<String, String>> = emptyList(),
        clubNotes: String = ""
    ): String = buildString {
        appendLine("=== LIVE STATE ===")
        appendLine("Coach's units: ${if (unit == MeasurementUnit.METERS) "metres" else "yards"}.")
        if (session != null) {
            appendLine(
                "Session: \"${session.displayTitle}\", budget ${session.targetDurationMinutes ?: "unset"} min, " +
                    "age ${session.ageGroup ?: "unset"}, ${session.playerCount?.let { "$it players" } ?: "player count unset"}, " +
                    "topics ${session.topicTags.joinToString().ifEmpty { "none" }}, " +
                    "exercises: ${session.exercises.joinToString { "${it.displayTitle} (${it.durationMinutes ?: "?"} min)" }.ifEmpty { "none yet" }}."
            )
        } else appendLine("Session: none open.")
        if (exercise != null) {
            val g = exercise.graphic
            val l = PitchLayout.of(g)
            appendLine(
                "Drill on the pitch: \"${exercise.displayTitle}\" on ${g.pitch.name}, ${if (g.isHorizontalPitch) "horizontal (goals left/right)" else "vertical (goals top/bottom)"}, " +
                    "unitsPerYard ${fmt(l.upy)}, pitch spans x ${fmt(l.left)}..${fmt(l.right)}, y ${fmt(l.top)}..${fmt(l.bottom)}."
            )
            appendLine("Drill JSON: ${AgentProtocol.exerciseJson(exercise)}")
        } else appendLine("Drill on the pitch: none (an empty half pitch).")
        if (debriefs.isNotEmpty()) {
            appendLine("Debrief history (most recent first):")
            debriefs.take(5).forEach { (title, notes) -> appendLine("- $title: ${notes.take(400)}") }
        }
        if (clubNotes.isNotBlank()) appendLine("Club game model (the coach's own notes; follow them): ${clubNotes.take(2000)}")
    }.trim()

    private fun fmt(v: Float): String = ((v * 10f).roundToInt() / 10f).let { if (it == it.toInt().toFloat()) it.toInt().toString() else it.toString() }
}
