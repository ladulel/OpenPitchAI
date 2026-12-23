package com.openpitchai.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nothing a model sends is trusted: every reply is decoded element by element, clamped and repaired. */
class AgentProtocolTest {

    private fun fixture(name: String) = javaClass.classLoader!!.getResource("fixtures/$name")!!.readText()

    @Test
    fun messyReplyIsRepairedNotRejected() {
        val raw = """Sure! Here's the drill:
            ```json
            {"mode": "exercise", "reply": "Rondo {with braces} in text",
             "exercise": {"title": "R", "durationMinutes": 900, "graphic": {"pitch": "blank grass",
               "players": [{"x": 500, "y": 500, "team": "home"}, {"x": 520, "y": 2000, "team": "away", "label": "9"},
                           {"x": 1, "y": 1, "team": "striker", "label": "x"}, {"id": "dup", "x": 300, "y": 300, "team": "HOME", "label": "2"},
                           {"id": "dup", "x": 700, "y": 300, "team": "HOME", "label": "3"}],
               "equipment": [{"type": "ball", "x": 500, "y": 520, "attachedToPlayerId": "ghost"}, {"type": "cone", "x": 10, "y": 10, "colorHex": "orange"}],
               "lines": [{"style": "solid pass", "startX": 500, "startY": 500, "endX": 520, "endY": 900}]}}}
            ```
            Let me know!"""
        val r = AgentProtocol.decode(raw)!!
        assertEquals(ReplyKind.EXERCISE, r.kind)
        assertEquals("Rondo {with braces} in text", r.message)
        assertEquals(1, r.dropped)                                     // the "striker" team
        val g = r.exercise!!.graphic
        assertEquals(PitchPreset.BLANK_GRASS, g.pitch)
        assertEquals(4, g.players.size)
        assertEquals("1", g.players[0].label)                          // missing label filled in
        assertEquals(1000f, g.players[1].y, 0f)                        // clamped
        assertEquals(4, g.players.map { it.id }.distinct().size)       // duplicate id repaired
        assertNull(g.equipment[0].attachedToPlayerId)                  // dangling attachment cleared
        assertNull(g.equipment[1].colorHex)                            // bad colour dropped
        assertEquals(LineStyle.SOLID_PASS, g.lines.single().style)
        assertEquals(300, r.exercise!!.durationMinutes)
        assertEquals(emptyList<String>(), Codec.validate(OpenPitchFile.of(r.exercise!!)))
    }

    @Test
    fun declaredKindMustBeBackedByItsPayload() {
        assertEquals(ReplyKind.CHAT_ONLY, AgentProtocol.decode("""{"actionType":"EXERCISE","message":"oops"}""")!!.kind)
        assertEquals(ReplyKind.CHAT_ONLY, AgentProtocol.decode("""{"actionType":"PATCH","message":"x","patch":{}}""")!!.kind)
        assertEquals(ReplyKind.EXERCISE, AgentProtocol.decode("""{"message":"x","exercise":{"graphic":{"pitch":"HALF_PITCH"}}}""")!!.kind)
        assertNull(AgentProtocol.decode("no json here"))
        assertNull(AgentProtocol.decode("{ broken"))
    }

    @Test
    fun patchMovesRemovesAddsAndRebalances() {
        val base = DrillParser.respond("5v2 rondo in a 15x15 yard square").proposal!!.graphic
        val carrier = base.players.first { it.team == Team.HOME }
        val defender = base.players.first { it.team == Team.AWAY }
        val clash = base.players[1].id
        val raw = """{"actionType":"PATCH","message":"Moved #1 and added a neutral.","patch":{
            "remove":["${defender.id}", "nope"],
            "update":[{"id":"${carrier.id}","x":520,"y":700}],
            "add":{"players":[{"id":"$clash","x":500,"y":500,"team":"NEUTRAL"}],"lines":[{"style":"DASHED_RUN","startX":500,"startY":500,"endX":560,"endY":560}]},
            "tidy":false,"headcount":0}}"""
        val reply = AgentProtocol.decode(raw)!!
        assertEquals(ReplyKind.PATCH, reply.kind)
        val g = AgentProtocol.applyPatch(base, reply.patch!!)
        assertTrue(g.players.none { it.id == defender.id })
        val moved = g.players.single { it.id == carrier.id }
        assertEquals(520f, moved.x, 0f); assertEquals(700f, moved.y, 0f)
        val ball = g.equipment.single { it.type == EquipmentType.BALL }
        assertEquals(carrier.id, ball.attachedToPlayerId)
        assertEquals(520f + (ball.x - 520f), ball.x, 0f)              // ball followed its player
        val neutral = g.players.single { it.team == Team.NEUTRAL }
        assertNotEquals(clash, neutral.id)                             // clashing id replaced
        assertEquals(base.lines.size + 1, g.lines.size)
        assertEquals(emptyList<String>(), Codec.validate(OpenPitchFile.of(Exercise(graphic = g))))

        val rebalanced = AgentProtocol.applyPatch(base, AgentPatch(headcount = 9, tidy = true))
        assertEquals(9, rebalanced.players.size)
    }

    @Test
    fun bridgeTurnsAFakeProvidersReplyIntoAGhostProposal() = runBlocking {
        val live = Exercise(id = "live-1", title = "Mine", graphic = Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false))
        val ctx = AgentBridge.Context(exercise = live, session = null, unit = MeasurementUnit.YARDS, horizontal = false)
        val fake = object : ChatProvider {
            var seen: AgentRequest? = null
            override suspend fun listModels() = Result.success(listOf(ModelChoice("fake")))
            override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit): ProviderResult { seen = req; return ProviderResult.Text(fixture("drill_reply.json")) }
        }
        val out = AgentBridge.send("4v2 rondo", ctx, AgentConfig(AgentProvider.ANTHROPIC, "claude-opus-5-5"), "k", provider = fake)
        assertEquals(ReplyKind.EXERCISE, out.kind)
        assertEquals("live-1", out.proposal!!.id)                     // replaces the drill on the pitch, same exercise
        assertEquals(6, out.proposal!!.graphic.players.size)
        assertEquals("Claude · Opus 5.5", out.source)
        val req = fake.seen!!
        assertTrue(req.system.contains("REPLY CONTRACT") && req.system.contains("Salida Lavolpiana") && req.system.contains("SHOT"))
        assertTrue(req.live.contains("\"id\":\"live-1\""))

        val refused = AgentBridge.send("x", ctx, AgentConfig(AgentProvider.OPENAI, "m"), "k", provider = object : ChatProvider {
            override suspend fun listModels() = Result.success(emptyList<ModelChoice>())
            override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit) = ProviderResult.Refused("Not allowed.", "cyber")
        })
        assertEquals(ReplyKind.CHAT_ONLY, refused.kind)
        assertTrue(refused.failed && refused.message.contains("Not allowed."))

        // Offline: no provider configured.
        val offline = AgentBridge.send("5v2 rondo in a 15x15 yard square", ctx, AgentConfig(), null)
        assertEquals(DrillParser.SOURCE, offline.source)
        assertEquals(ReplyKind.EXERCISE, offline.kind)
    }

    @Test
    fun networkFailureFallsBackToTheOfflineEngineForDrawings() = runBlocking {
        val ctx = AgentBridge.Context(exercise = null, session = null, unit = MeasurementUnit.YARDS, horizontal = false)
        val down = object : ChatProvider {
            override suspend fun listModels() = Result.failure<List<ModelChoice>>(IllegalStateException())
            override suspend fun complete(req: AgentRequest, onProgress: (Int) -> Unit) = ProviderResult.Failed(Failure.NETWORK, "no route")
        }
        val out = AgentBridge.send("5v2 rondo in a 15x15 yard square", ctx, AgentConfig(AgentProvider.GEMINI, "g"), "k", provider = down)
        assertEquals(ReplyKind.EXERCISE, out.kind)
        assertNotNull(out.note)
        val chat = AgentBridge.send("Why rondos?", ctx, AgentConfig(AgentProvider.GEMINI, "g"), "k", provider = down)
        assertTrue(chat.failed)
    }

    @Test
    fun sessionRepliesGetFreshIdsSoTheyCannotOverwriteTheLibrary() {
        val raw = """{"actionType":"SESSION","message":"Plan","session":{"id":"s1","title":"Pressing","targetDurationMinutes":60,
            "exercises":[{"id":"ex1","title":"A","graphic":{"pitch":"HALF_PITCH"}},{"id":"ex1","title":"B","graphic":{"pitch":"BLANK_GRASS"}}]}}"""
        val ctx = AgentBridge.Context(exercise = null, session = null, unit = MeasurementUnit.YARDS, horizontal = false)
        val out = AgentBridge.interpretReply(raw, ctx, "test")
        assertEquals(ReplyKind.SESSION, out.kind)
        val s = out.session!!
        assertNotEquals("s1", s.id)
        assertEquals(2, s.exercises.map { it.id }.distinct().size)
        assertTrue(s.exercises.none { it.id == "ex1" })
    }

    @Test
    fun liveContextCarriesManualKnowledgeDrillAndDebriefs() {
        val ex = DrillParser.respond("5v2 rondo in a 15x15 yard square").proposal!!
        val ctx = AgentBridge.Context(
            exercise = ex, session = Session(title = "Tuesday", targetDurationMinutes = 75, exercises = listOf(ex)),
            unit = MeasurementUnit.METERS, horizontal = false,
            debriefs = listOf("Last week" to "Too much standing in the rondo."), clubNotes = "4-3-3, press on the back pass."
        )
        val live = AgentBridge.buildLiveAgentContext(ctx)
        assertTrue(live.contains("metres"))
        assertTrue(live.contains("Tuesday") && live.contains("75 min"))
        assertTrue(live.contains("Too much standing"))
        assertTrue(live.contains("press on the back pass"))
        assertTrue(live.contains("pitch spans x 0..1000"))
        val system = TacticalKnowledgeBase.systemPrompt()
        for (must in listOf("Third-man", "cover shadow", "U5-U6", "O40", "learning.ussoccer.com", "Ghost Diff".uppercase(), "SHOT", "Co-Coach")) {
            assertTrue("system prompt mentions $must", system.contains(must, ignoreCase = true))
        }
    }
}
