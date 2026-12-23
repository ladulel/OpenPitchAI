package com.openpitchai.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openpitchai.app.ui.theme.OpenPitchAITheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Two-finger gestures on the real canvas: pinch zoom, two-finger pan, and twist to rotate a selection. */
@RunWith(AndroidJUnit4::class)
class CanvasMultiTouchTest {

    @get:Rule
    val rule = createComposeRule()

    private val player = Player(id = "p1", x = 500f, y = 500f, team = Team.HOME, label = "1")

    private fun setUp(graphic: Graphic = Graphic(pitch = PitchPreset.HALF_PITCH, isHorizontalPitch = false, players = listOf(player))): EditorController {
        val ctrl = EditorController(graphic, startTool = Tool.Select)
        rule.setContent {
            OpenPitchAITheme(darkTheme = false) {
                PitchCanvas(ctrl, onRequestLabel = { _, _ -> }, onDeleted = {}, modifier = Modifier.fillMaxSize().testTag("canvas"))
            }
        }
        rule.waitForIdle()
        return ctrl
    }

    private fun pinchOut(scale: Float = 1f) {
        rule.onNodeWithTag("canvas").performTouchInput {
            val c = center
            pinch(
                start0 = c + Offset(-60f, 0f), end0 = c + Offset(-260f * scale, 0f),
                start1 = c + Offset(60f, 0f), end1 = c + Offset(260f * scale, 0f),
                durationMillis = 400
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun pinchOutZoomsIn() {
        val ctrl = setUp()
        assertEquals(1f, ctrl.zoom, 0.001f)
        pinchOut()
        assertTrue("zoom should grow, was ${ctrl.zoom}", ctrl.zoom > 1.5f)
        assertTrue(ctrl.zoom <= ViewTransform.MAX_ZOOM)
    }

    @Test
    fun pinchInBelowFitStopsAtFit() {
        val ctrl = setUp()
        rule.onNodeWithTag("canvas").performTouchInput {
            val c = center
            pinch(c + Offset(-300f, 0f), c + Offset(-40f, 0f), c + Offset(300f, 0f), c + Offset(40f, 0f), 400)
        }
        rule.waitForIdle()
        assertEquals(1f, ctrl.zoom, 0.001f)
    }

    @Test
    fun pinchDoesNotMoveOrRotateItems() {
        val ctrl = setUp()
        val before = ctrl.graphic
        pinchOut()
        assertEquals(before, ctrl.graphic)
    }

    @Test
    fun twoFingerDragPansWhenZoomed() {
        val ctrl = setUp()
        pinchOut()
        val cx = ctrl.centerX; val cy = ctrl.centerY
        rule.onNodeWithTag("canvas").performTouchInput {
            val c = center
            // Both fingers move the same way: a pan.
            pinch(c + Offset(-100f, 0f), c + Offset(-100f, 220f), c + Offset(100f, 0f), c + Offset(100f, 220f), 400)
        }
        rule.waitForIdle()
        assertTrue("camera should move, was ($cx,$cy) now (${ctrl.centerX},${ctrl.centerY})", abs(ctrl.centerY - cy) > 5f)
        // Dragging the fingers down shows what lay above: the camera centre moves up in world units.
        assertTrue(ctrl.centerY < cy)
        assertEquals(cx, ctrl.centerX, 6f)
        assertEquals(player, ctrl.graphic.players.single())
    }

    /** Twists two fingers by [degrees] around the selected player and returns its final facing angle. */
    private fun twistSelectedPlayer(degrees: Double): Pair<EditorController, Float> {
        val ctrl = setUp()
        rule.runOnIdle { ctrl.select(setOf("p1")) }
        val tr = rule.runOnIdle { ctrl.transform() }
        val pc = Offset(tr.sx(player.x), tr.sy(player.y))
        rule.onNodeWithTag("canvas").performTouchInput {
            val r = 160f
            down(0, pc + Offset(-r, 0f)); down(1, pc + Offset(r, 0f))
            val steps = 20
            for (i in 1..steps) {
                val a = Math.toRadians(degrees * i / steps)
                val d = Offset((r * cos(a)).toFloat(), (r * sin(a)).toFloat())
                updatePointerTo(0, pc - d); updatePointerTo(1, pc + d); move()
            }
            up(0); up(1)
        }
        rule.waitForIdle()
        return ctrl to (ctrl.graphic.players.single().facingAngle ?: 0f)
    }

    @Test
    fun twistRotatesTheSelectedPlayerExactlyWithTheFingers() {
        val (ctrl, angle) = twistSelectedPlayer(60.0)
        // The 12° dead-zone only unlocks the twist; the final angle matches the full finger twist.
        assertEquals("facing after a 60° twist", 60f, angle, 1f)
        val p = ctrl.graphic.players.single()
        assertEquals("a single player turns in place", player.x, p.x, 0.5f)
        assertEquals(player.y, p.y, 0.5f)
        assertEquals(1f, ctrl.zoom, 0.05f)
        assertEquals("one undo step", 1, ctrl.undoDepth)
    }

    @Test
    fun twistOfAnOddAngleIsNotRoundedOff() {
        val (_, angle) = twistSelectedPlayer(-33.0)
        assertEquals(-33f, angle, 1f)
    }

    @Test
    fun twistInsideTheDeadZoneRotatesNothing() {
        val (ctrl, angle) = twistSelectedPlayer(8.0)
        assertEquals(0f, angle, 0.01f)
        assertEquals(0, ctrl.undoDepth)
    }

    @Test
    fun twistWithNothingSelectedOnlyMovesTheView() {
        val ctrl = setUp()
        val before = ctrl.graphic
        rule.onNodeWithTag("canvas").performTouchInput {
            val c = center; val r = 160f
            down(0, c + Offset(-r, 0f)); down(1, c + Offset(r, 0f))
            for (i in 1..15) {
                val a = Math.toRadians(60.0 * i / 15)
                val d = Offset((r * cos(a)).toFloat(), (r * sin(a)).toFloat())
                updatePointerTo(0, c - d); updatePointerTo(1, c + d); move()
            }
            up(0); up(1)
        }
        rule.waitForIdle()
        assertEquals(before, ctrl.graphic)
        assertEquals(0, ctrl.undoDepth)
    }
}
