package com.openpitchai.app

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Writes web/test/fixtures/cocoach-vectors.json: this engine's answers to a wide set of prompts. The web port
 * (web/src/cocoach) is tested against them, so both apps draw the same drill for the same words. After changing
 * DrillParser, LayoutTidier or Spacing, regenerate with OPENPITCH_WRITE_VECTORS=1 set and run this test.
 */
class CoCoachVectorsTest {

    private val builds = listOf(
        "5v2 rondo in a 15x15 yard square", "3v1 rondo", "4v1 rondo", "4v2 rondo in a 12x12", "6v3 rondo", "6v3 rondo, 20x20 yards", "rondo", "seven v two rondo",
        "4v2+1 rondo", "5v2 plus 2 neutrals rondo", "4v4+3 possession in a 30x25 yard grid", "possession 5v3", "keep away 8v4", "10v10 possession",
        "10x30 passing ladder with cones every 10 yards", "passing ladder", "passing ladder 12x36 with gates every 6 yards and 10 players", "passing pattern 10x20 metres",
        "4v4 small-sided game on a 20x30 metre pitch", "6v6 with goalkeepers", "7v7 game with end zones", "11v11 scrimmage", "u8 4v4", "u10 5v5 with 4 mini goals",
        "8v8 small-sided game", "2v2 in a 40x60 metre area", "4v4 ssg with goalkepers", "3v3+1 game", "9v9 full pitch", "Build a 1v1 drill centrally",
        "8v6 half-pitch build-out with two mini-goals at midfield", "8v6 building out from the back", "build up from the back 11v11", "play out to an end zone 6v4",
        "Attacker 1v1 going against a center back with a goal keeper", "10v8 attacking the goal with mini goals on the half line", "2v1 attacking the 18", "4v3 attacking the box with a keeper",
        "finishing drill with 5 attackers", "crossing and finishing with 2 defenders", "shooting drill with mannequins", "crossing drill with 6 players",
        "20x20 grid with 8 players dribbling", "15 by 25 m grid", "set up a box", "20x40 grid with 12 players"
    )
    private val chats = listOf("", "bananas", "What is Salida Lavolpiana?", "How big should a U10 pitch be?", "How do we press?", "what is a third-man run?", "why use a rondo?", "tidy", "how do I finish better?")
    private val bases = listOf("5v2 rondo in a 15x15 yard square", "8v8 small-sided game", "4v4 small-sided game on a 20x30 metre pitch", "8v6 half-pitch build-out with two mini-goals at midfield")
    private val edits = listOf(
        "add 2 defenders and narrow the grid by 5 yards", "add 3 players", "add an attacker", "add 2 neutrals", "remove 1 defender", "remove 3 players", "take away 2 attackers",
        "rebalance for 14 players", "make it 9 players", "only 4 players", "tidy", "tidy the cones", "make it bigger", "make the grid smaller by 3 yards", "widen by 10 metres", "lengthen by 5",
        "mirror", "flip top to bottom", "turn the pitch", "make it horizontal", "add a dashed offside line", "add a line", "add a defensive line", "add a halfway line", "draw a solid back line",
        "add 2 defenders then mirror, then tidy", "what is pressing?", "6v3 rondo"
    )

    private val json = Json { prettyPrint = false }
    private fun s(v: String?) = v?.let { JsonPrimitive(it) } ?: JsonNull
    private fun out(prompt: String, o: AgentOutcome, base: Int?, horizontal: Boolean) = JsonObject(buildMap {
        put("prompt", s(prompt)); put("horizontal", JsonPrimitive(horizontal)); if (base != null) put("base", JsonPrimitive(base))
        put("kind", s(o.kind.name)); put("message", s(o.message)); put("note", s(o.note))
        o.proposal?.let { put("exercise", json.parseToJsonElement(AgentProtocol.exerciseJson(it))) }
    })

    @Test
    fun writeVectors() {
        assumeTrue(System.getenv("OPENPITCH_WRITE_VECTORS") == "1")
        val cases = ArrayList<JsonObject>()
        for (p in builds) for (h in listOf(false, true)) cases += out(p, DrillParser.respond(p, horizontal = h), null, h)
        for (p in chats) cases += out(p, DrillParser.respond(p), null, false)
        val baseEx = bases.map { DrillParser.respond(it, horizontal = false).proposal!!.copy(id = "base", title = "Mine") }
        for ((i, b) in baseEx.withIndex()) for (e in edits) cases += out(e, DrillParser.respond(e, b), i, false)
        val root = JsonObject(mapOf("bases" to JsonArray(baseEx.map { json.parseToJsonElement(AgentProtocol.exerciseJson(it)) }), "cases" to JsonArray(cases)))
        val dir = listOf(File("../web/test/fixtures"), File("web/test/fixtures")).first { it.isDirectory }
        File(dir, "cocoach-vectors.json").writeText(root.toString())
    }
}
