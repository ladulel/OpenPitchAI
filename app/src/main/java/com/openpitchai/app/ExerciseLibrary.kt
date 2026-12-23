package com.openpitchai.app


object ExerciseLibrary {

    // TODO: stamps are not exposed in the editor UI yet (planned: a "Stamps" tray that drops these at the tap point).
    fun getPresetStamps(): List<CustomStamp> = listOf(
        CustomStamp(
            id = "stamp_back4", name = "Back 4 Defense", category = "Formations",
            graphic = Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false).let { g ->
                g.copy(
                    players = listOf(
                        Player(id = "lb", x = 180f, y = 700f, team = Team.HOME, label = "3", linkedUnitId = "back4"),
                        Player(id = "cb1", x = 400f, y = 740f, team = Team.HOME, label = "4", linkedUnitId = "back4"),
                        Player(id = "cb2", x = 600f, y = 740f, team = Team.HOME, label = "5", linkedUnitId = "back4"),
                        Player(id = "rb", x = 820f, y = 700f, team = Team.HOME, label = "2", linkedUnitId = "back4"),
                        Player(id = "gk", x = 500f, y = 880f, team = Team.GOALKEEPER, label = "1")
                    )
                )
            }
        ),
        CustomStamp(
            id = "stamp_rondo_4v2", name = "4v2 Rondo Box", category = "Rondos",
            graphic = parseOfflineSpatialPrompt("4v2 rondo in a 15x15 yard square")
        )
    )

    fun getDefaultExerciseLibrary(): List<Exercise> = listOf(
        Exercise(
            id = "ex_warmup_rondo", title = "4v2 Positional Rondo", durationMinutes = 15,
            rulesAndScoring = "High-intensity quick passing in a 15x15 yard grid.",
            intensityLoad = IntensityLoad.LOW_TECHNICAL, tags = listOf("Warm-up", "Rondo", "Possession"),
            graphic = parseOfflineSpatialPrompt("4v2 rondo in a 15x15 yard square")
        )
    )

    /** The offline engine's geometry for a prompt (see [DrillParser]); [base] supplies orientation, kits and units. */
    fun parseOfflineSpatialPrompt(prompt: String, base: Graphic = Graphic.blank()): Graphic = DrillParser.graphicFor(prompt, base)

    /** Self-healing parse of an AI reply: the validated envelope, or null when the text holds no JSON object. */
    fun parseAgentJson(raw: String): AgentReply? = AgentProtocol.decode(raw)

    /** Applies an agent's PATCH to [g]; unknown ids are ignored and the result is sanitized. */
    fun applyPatchJson(g: Graphic, patch: AgentPatch): Graphic = AgentProtocol.applyPatch(g, patch)

    // TODO: remote Club Playbook sync (paste a public raw JSON URL) is not implemented yet; only local pack parsing is.
    fun importPlaybookPackJson(json: String): List<Exercise> =
        runCatching { Codec.decode(json).pack?.exercises.orEmpty() }.getOrDefault(emptyList())
}
