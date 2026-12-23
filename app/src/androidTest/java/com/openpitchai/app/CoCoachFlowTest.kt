package com.openpitchai.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpitchai.app.ui.theme.OpenPitchAITheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Co-Coach end to end on the device with a faked provider: the real Anthropic Java SDK (OkHttp + Jackson on
 * Android) talks to a local MockWebServer, the reply goes through validation into a Ghost Diff, and the coach's
 * Accept / Reject / Save as progression drive the editor. No real key and no network beyond localhost.
 * Uses its own vault file and chat folder so the app's real data is never touched.
 */
@RunWith(AndroidJUnit4::class)
class CoCoachFlowTest {

    @get:Rule
    val rule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var server: MockWebServer
    private lateinit var vault: KeyVault
    private lateinit var chatDir: File
    private val dummyKey = "test-key-not-real"

    private val drill = """{"actionType":"EXERCISE","message":"A 4v2 rondo in a 12 x 12 yd box.","exercise":{"title":"4v2 Rondo","durationMinutes":12,
        "fieldDimensions":"12 x 12 yd","rulesAndScoring":"Two-touch.","coachingPoints":["Open body shape"],"tags":["Rondo"],
        "graphic":{"pitch":"BLANK_GRASS","isHorizontalPitch":false,"unitsPerYard":25,
        "players":[{"id":"a1","x":500,"y":650,"team":"HOME","label":"1"},{"id":"a2","x":650,"y":500,"team":"HOME","label":"2"},
                   {"id":"a3","x":500,"y":350,"team":"HOME","label":"3"},{"id":"a4","x":350,"y":500,"team":"HOME","label":"4"},
                   {"id":"d1","x":460,"y":500,"team":"AWAY","label":"1"},{"id":"d2","x":540,"y":500,"team":"AWAY","label":"2"}],
        "equipment":[{"id":"c1","type":"CONE","x":350,"y":350,"rotation":0},{"id":"c2","type":"CONE","x":650,"y":350,"rotation":0},
                     {"id":"c3","type":"CONE","x":650,"y":650,"rotation":0},{"id":"c4","type":"CONE","x":350,"y":650,"rotation":0}],
        "lines":[{"id":"l1","style":"SOLID_PASS","startX":500,"startY":650,"endX":650,"endY":500,"hasArrow":true,"sequenceNumber":1}],
        "zones":[],"labels":[]}}}"""

    private fun claudeMessage(text: String, stop: String = "end_turn") = Json.encodeToString(
        kotlinx.serialization.json.JsonObject.serializer(),
        kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive("msg_test")); put("type", kotlinx.serialization.json.JsonPrimitive("message"))
            put("role", kotlinx.serialization.json.JsonPrimitive("assistant")); put("model", kotlinx.serialization.json.JsonPrimitive("claude-opus-5-5"))
            put("content", kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.buildJsonObject { put("type", kotlinx.serialization.json.JsonPrimitive("text")); put("text", kotlinx.serialization.json.JsonPrimitive(text)) })
            })
            put("stop_reason", kotlinx.serialization.json.JsonPrimitive(stop)); put("stop_sequence", kotlinx.serialization.json.JsonNull)
            put("usage", kotlinx.serialization.json.buildJsonObject { put("input_tokens", kotlinx.serialization.json.JsonPrimitive(10)); put("output_tokens", kotlinx.serialization.json.JsonPrimitive(20)) })
        }
    )

    private fun ok(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun hub(): AgentHub {
        val h = AgentHub(vault, ChatStore(chatDir), prefs = null)
        h.connect(AgentConfig(AgentProvider.ANTHROPIC, "claude-opus-5-5", baseUrl = server.url("/").toString().trimEnd('/')), dummyKey)
        return h
    }

    @Before fun start() {
        server = MockWebServer(); server.start()
        vault = KeyVault(context, file = "openpitchai_vault_test")
        chatDir = File(context.cacheDir, "cocoach_test_chats").apply { deleteRecursively() }
    }

    @After fun stop() {
        server.shutdown()
        AgentProvider.entries.forEach { vault.remove(it) }
        context.deleteSharedPreferences("openpitchai_vault_test")
        chatDir.deleteRecursively()
    }

    @Test
    fun keysAreEncryptedWithTheKeystore() {
        vault.put(AgentProvider.OPENAI, dummyKey)
        assertEquals(dummyKey, vault.get(AgentProvider.OPENAI))
        assertEquals("real", vault.hint(AgentProvider.OPENAI))
        val stored = context.getSharedPreferences("openpitchai_vault_test", 0).getString(AgentProvider.OPENAI.name, null)!!
        assertTrue("stored as iv:ciphertext", stored.contains(":"))
        assertTrue("never in clear text", !stored.contains(dummyKey))
        vault.remove(AgentProvider.OPENAI)
        assertEquals(null, vault.get(AgentProvider.OPENAI))
    }

    @Test
    fun anthropicSdkWorksOnDevice() = runBlocking {
        server.enqueue(ok(claudeMessage(drill)))
        val h = hub()
        val out = h.ask("4v2 rondo", scope = "t1", exercise = null, session = null, unit = MeasurementUnit.YARDS, horizontal = false)
        assertEquals(out.message, ReplyKind.EXERCISE, out.kind)
        assertEquals(6, out.proposal!!.graphic.players.size)
        val req = server.takeRequest()
        assertTrue(req.path!!.startsWith("/v1/messages"))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("claude-opus-5-5", body["model"]!!.jsonPrimitive.content)
        assertEquals("adaptive", body["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("high", body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        assertEquals(2, h.thread("t1").size)

        // Streaming (long SESSION output) through the SDK's SSE reader on Android.
        val session = """{"actionType":"SESSION","message":"Plan","session":{"title":"Pressing","exercises":[${Json.parseToJsonElement(drill).jsonObject["exercise"]}]}}"""
        val half = session.length / 2
        fun ev(name: String, data: String) = "event: $name\ndata: $data\n\n"
        fun delta(t: String) = """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(t))}}}"""
        val sse = ev("message_start", """{"type":"message_start","message":{"id":"m2","type":"message","role":"assistant","model":"claude-opus-5-5","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":5,"output_tokens":1}}}""") +
            ev("content_block_start", """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""") +
            ev("content_block_delta", delta(session.substring(0, half))) + ev("content_block_delta", delta(session.substring(half))) +
            ev("content_block_stop", """{"type":"content_block_stop","index":0}""") +
            ev("message_delta", """{"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":50}}""") +
            ev("message_stop", """{"type":"message_stop"}""")
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(sse))
        var progress = 0
        val plan = h.ask("plan a 60 minute session on pressing", scope = "t2", exercise = null, session = null,
            unit = MeasurementUnit.YARDS, horizontal = false, forceSession = true) { progress = it }
        assertEquals(plan.message, ReplyKind.SESSION, plan.kind)
        assertEquals(1, plan.session!!.exercises.size)
        assertTrue(progress > 0)

        // A refusal is reported, not drawn.
        server.enqueue(ok(claudeMessage("", stop = "refusal")))
        val refused = h.ask("x", scope = "t3", exercise = null, session = null, unit = MeasurementUnit.YARDS, horizontal = false)
        assertTrue(refused.failed)
        // A bad key is a friendly message, never the key.
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""))
        val bad = h.ask("y", scope = "t3", exercise = null, session = null, unit = MeasurementUnit.YARDS, horizontal = false)
        assertTrue(bad.failed && bad.message.contains("rejected the key") && !bad.message.contains(dummyKey))
    }

    @Test
    fun ghostDiffAcceptRejectAndProgressionInTheEditor() {
        val h = hub()
        server.enqueue(ok(claudeMessage(drill)))
        server.enqueue(ok(claudeMessage("""{"actionType":"PATCH","message":"Removed a defender.","patch":{"remove":["d2"]}}""")))
        server.enqueue(ok(claudeMessage("""{"actionType":"PATCH","message":"Moved #1 deeper.","patch":{"update":[{"id":"a1","x":500,"y":700}]}}""")))
        val saved = ArrayList<Exercise>()
        val progressions = ArrayList<Exercise>()
        val start = Exercise(id = "ex-under-test", graphic = Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false))
        rule.setContent {
            CompositionLocalProvider(LocalAgentHub provides h) {
                OpenPitchAITheme(darkTheme = false) {
                    EditorScreen(
                        exercise = start, night = false, iconStyle = PlayerIconStyle.TACTICAL_PAWN,
                        workspace = WorkspacePrefs(), inSession = false,
                        onWorkspaceChange = {}, onNightChange = {}, onIconStyleChange = {},
                        onExerciseChange = { saved += it }, onStartSession = null, onBack = {},
                        onSaveProgression = { progressions += it }
                    )
                }
            }
        }
        fun ask(text: String) {
            rule.onNodeWithContentDescription("Ask Co-Coach").performTextInput(text)
            rule.onNodeWithContentDescription("Send to Co-Coach").performClick()
            rule.waitUntil(15_000) { rule.onAllNodes(hasText("Accept")).fetchSemanticsNodes().isNotEmpty() }
        }

        // 1. A new drill: previewed, then accepted as one step.
        ask("4v2 rondo")
        rule.onNodeWithContentDescription("Save as new progression").assertExists()
        rule.onNodeWithText("Accept").performClick()
        rule.waitUntil(5_000) { saved.lastOrNull()?.graphic?.players?.size == 6 }
        assertEquals("4v2 Rondo", saved.last().title)            // empty details filled from the suggestion

        // 2. A removal: rejected, nothing changes.
        ask("drop a defender")
        rule.onNodeWithText("Reject").performClick()
        rule.waitForIdle()
        rule.waitUntil(3_000) { rule.onAllNodes(hasText("Accept")).fetchSemanticsNodes().isEmpty() }
        Thread.sleep(600)
        assertEquals(6, saved.last().graphic.players.size)

        // 3. A move: saved as a new progression linked to this drill, this drill untouched.
        ask("move 1 deeper")
        rule.onNodeWithContentDescription("Save as new progression").performClick()
        rule.waitUntil(5_000) { progressions.isNotEmpty() }
        val p = progressions.single()
        assertEquals("ex-under-test", p.parentExerciseId)
        assertNotEquals("ex-under-test", p.id)
        assertEquals(700f, p.graphic.players.single { it.id == "a1" }.y, 0.01f)
        Thread.sleep(600)
        assertEquals(650f, saved.last().graphic.players.single { it.id == "a1" }.y, 0.01f)
        assertEquals(3, server.requestCount)

        // The thread remembers what happened to each suggestion.
        val outcomes = h.thread("ex-under-test").filter { !it.fromCoach }.map { it.outcome }
        assertEquals(listOf("Accepted", "Rejected", "Saved as progression"), outcomes)
        rule.onAllNodes(hasContentDescription("Undo")).fetchSemanticsNodes()
    }
}
