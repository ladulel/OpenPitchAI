package com.openpitchai.app

import androidx.compose.ui.graphics.toArgb
import com.openpitchai.app.ui.theme.DayAccent
import com.openpitchai.app.ui.theme.DayBackground
import com.openpitchai.app.ui.theme.DayInk
import com.openpitchai.app.ui.theme.NightAccent
import com.openpitchai.app.ui.theme.NightBackground
import com.openpitchai.app.ui.theme.NightInk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** docs/design-tokens.json is what the web port copies; it must match the Kotlin sources it mirrors. */
class DesignTokensTest {

    private val root: JsonObject by lazy {
        val f = listOf(File("../docs/design-tokens.json"), File("docs/design-tokens.json")).first { it.isFile }
        Json.parseToJsonElement(f.readText()).jsonObject
    }

    private fun at(path: String): JsonElement = path.split('.').fold<String, JsonElement>(root) { e, k -> e.jsonObject[k] ?: error("missing $path") }
    private fun num(path: String) = at(path).jsonPrimitive.float
    private fun str(path: String) = at(path).jsonPrimitive.content
    private fun strings(path: String) = at(path).jsonArray.map { it.jsonPrimitive.content }
    private fun hex(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

    @Test
    fun itemSizesMatch() {
        val I = DesignTokens.Item
        assertEquals(I.PLAYER_R, num("items.playerR"))
        assertEquals(I.BALL_R, num("items.ballR"))
        assertEquals(I.CONE_HALF, num("items.coneHalf"))
        assertEquals(I.DISC_R, num("items.discR"))
        assertEquals(I.SMALL_R, num("items.smallR"))
        assertEquals(I.ICON_ZOOM_EXP, num("items.iconZoomExp"))
        assertEquals(I.POLE_R, num("items.poleR"))
        assertEquals(I.LABEL_TEXT, num("items.labelText"))
        assertEquals(I.MIN_TOUCH, num("items.minTouch"))
        assertEquals(I.PAWN_SHOULDER_W, num("items.pawn.shoulderW"))
        assertEquals(I.PAWN_SHOULDER_H, num("items.pawn.shoulderH"))
        assertEquals(I.PAWN_HEAD, num("items.pawn.head"))
        assertEquals(I.SIZE_SMALL, num("items.itemSize.small"))
        assertEquals(I.SIZE_MEDIUM, num("items.itemSize.medium"))
        assertEquals(I.SIZE_LARGE, num("items.itemSize.large"))
        assertEquals(ItemSize.SMALL.scale, num("items.itemSize.small"))
        assertEquals(ItemSize.LARGE.scale, num("items.itemSize.large"))
        assertEquals(DesignTokens.Lines.SEQ_BADGE_R, num("lines.sequenceBadge.radius"))
        for ((k, v) in mapOf("GOAL_FULL" to I.GOAL_FULL_MIN, "GOAL_MINI" to I.GOAL_MINI_MIN, "HURDLE" to I.HURDLE_MIN,
                "LADDER_WIDTH" to I.LADDER_W_MIN, "LADDER_LENGTH" to I.LADDER_L_MIN, "REBOUNDER" to I.REBOUNDER_MIN))
            assertEquals(k, v, num("items.realSize.$k.minDp"))
        assertEquals(I.GOAL_FULL_YD, num("items.realSize.GOAL_FULL.yd"))
        assertEquals(I.GOAL_MINI_MIN, num("items.realSize.GOAL_MINI.minDp"))
        assertEquals(DesignTokens.Outline.BALL_WHITE_HALO, num("items.outline.ballWhiteHalo"))
        assertEquals(DesignTokens.Outline.LINE_UNDERSTROKE, num("items.outline.lineUnderstroke"))
        assertEquals(DesignTokens.PITCH_MARGIN_WORLD, num("pitch.marginWorld"))
    }

    @Test
    fun lineStylesMatch() {
        val L = DesignTokens.Lines
        assertEquals(LineStyle.entries.map { it.name }, strings("lines.doubleTapCycle"))
        assertEquals(LineStyle.entries.map { it.name }.toSet(), (at("lines.styles") as JsonObject).keys)
        for (style in LineStyle.entries) {
            assertEquals(style.name, Palette.lineDefault(style), str("lines.styles.${style.name}.defaultColor"))
            assertEquals(style.name, L.defaultStroke(style), num("lines.styles.${style.name}.strokeWidth"))
        }
        assertEquals(L.DASH_RUN.toList(), (at("lines.styles.DASHED_RUN.dash") as JsonArray).map { it.jsonPrimitive.float })
        assertEquals(L.DASH_COUNTER.toList(), (at("lines.styles.TRANSITION_COUNTER.dash") as JsonArray).map { it.jsonPrimitive.float })
        assertEquals(L.SNAKE_AMPLITUDE, num("lines.styles.SNAKED_DRIBBLE.snake.amplitude"))
        assertEquals(L.SNAKE_WAVELENGTH, num("lines.styles.SNAKED_DRIBBLE.snake.wavelength"))
        assertEquals(L.SHOT_GAP, num("lines.styles.SHOT.doubleRail.gapShare"))
        assertEquals(L.SHOT_ARROW_MIN, num("lines.styles.SHOT.arrow.min"))
        assertEquals(L.ARROW_PER_WIDTH, num("lines.arrow.perWidth"))
        assertEquals(L.WIDTH_FACTOR, num("lines.widthFactor"))
        // The plain Line tool and angle snapping.
        assertEquals(Palette.PLAIN_LINE, str("lines.plain.defaultColor"))
        assertEquals(L.PLAIN_STROKE, num("lines.plain.strokeWidth"))
        assertEquals(L.defaultStroke(LineStyle.SOLID_PASS), L.PLAIN_STROKE)
        assertEquals(LineStyle.SOLID_PASS.name, str("lines.plain.styles.solid"))
        assertEquals(LineStyle.DASHED_RUN.name, str("lines.plain.styles.dashed"))
        assertFalse(Palette.PLAIN_LINE.equals(Turf.MARKING.let { String.format("#%06X", it and 0xFFFFFF) }, true))
        assertEquals(L.SNAP_DEG, num("lines.snap.withinDeg"))
        assertEquals(L.SNAP_STEP_DEG, num("lines.snap.stepDeg"))
        assertEquals(L.SNAP_GUIDE_WIDTH, num("lines.snap.guide.width"))
        assertEquals(L.SNAP_GUIDE_EXTEND, num("lines.snap.guide.extendBeyondEnds"))
        assertEquals(L.SNAP_GUIDE_ALPHA / 255f, num("lines.snap.guide.alpha"), 0.01f)
        assertEquals(L.SNAP_GUIDE_DASH.toList(), (at("lines.snap.guide.dash") as JsonArray).map { it.jsonPrimitive.float })
        // Tray order: the two plain lines first, then every style with its arrowhead.
        val choices = at("tools.lineTray.choices").jsonArray.map { it as JsonObject }
        assertEquals(LINE_CHOICES.map { it.second }, choices.map { it["label"]!!.jsonPrimitive.content })
        assertEquals(LINE_CHOICES.map { it.first.style.name }, choices.map { it["style"]!!.jsonPrimitive.content })
        assertEquals(LINE_CHOICES.map { !it.first.plain }, choices.map { it["hasArrow"]!!.jsonPrimitive.boolean })
    }

    @Test
    fun coloursMatch() {
        assertEquals(Palette.KITS, strings("kits.presets"))
        assertEquals(Palette.CONES, strings("kits.cones"))
        assertEquals(Palette.MARKUP, strings("kits.markup"))
        assertEquals(Palette.INTENSITY, listOf("LOW", "MEDIUM", "HIGH").map { str("kits.intensity.$it") })
        assertEquals(Palette.HOME, str("kits.defaults.HOME"))
        assertEquals(Palette.GOALKEEPER, str("kits.defaults.GOALKEEPER"))
        assertEquals(hex(Turf.DAY), str("pitch.turf.day"))
        assertEquals(hex(Turf.NIGHT), str("pitch.turf.night"))
        assertEquals(hex(Turf.SURROUND_DAY), str("pitch.surround.day"))
        assertEquals(hex(Turf.BAND_NIGHT), str("pitch.mowBand.night"))
        assertEquals(hex(DayBackground.toArgb()), str("chrome.daylight.background"))
        assertEquals(hex(DayAccent.toArgb()), str("chrome.daylight.accent"))
        assertEquals(hex(DayInk.toArgb()), str("chrome.daylight.ink"))
        assertEquals(hex(NightBackground.toArgb()), str("chrome.night.background"))
        assertEquals(hex(NightAccent.toArgb()), str("chrome.night.accent"))
        assertEquals(hex(NightInk.toArgb()), str("chrome.night.ink"))
    }

    @Test
    fun toolOrderMatches() {
        val rows = at("tools.dockedPortrait.rows").jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }
        assertEquals(listOf(PLACE_ROW.map { it.name }, DRAW_ROW.map { it.name }), rows)
        assertEquals(PLACE_RAIL.map { it.name }, strings("tools.landscapeRails.placement"))
        assertEquals(DRAW_RAIL.map { it.name }, strings("tools.landscapeRails.drawing"))
        assertEquals(DockSlot.entries.map { it.name }.toSet(), (at("tools.labels") as JsonObject).keys)
    }

    @Test
    fun chromeNumbersMatch() {
        assertEquals(DesignTokens.Chrome.FLOATING_PILL_RADIUS, num("chrome.floatingPill.radius"))
        assertEquals(DesignTokens.Chrome.FLOATING_PILL_ALPHA, num("chrome.floatingPill.surfaceAlpha"))
        assertEquals(DesignTokens.Chrome.TOUCH_TARGET, num("chrome.touchTarget"))
        assertEquals(DesignTokens.Chrome.DOCK_LABEL_MAX_SP, num("chrome.dock.labelMaxSp"))
        assertEquals(DesignTokens.Chrome.OVERLAY_RESERVE, num("chrome.dock.overlayReserve"))
        assertEquals(DesignTokens.Chrome.SIDE_LANE, num("chrome.sideLane"))
        assertEquals(11f, num("typography.scale.labelSmall.size"))
    }

    @Test
    fun cocoachAndDensityNumbersMatch() {
        val m = DesignTokens.Markings
        assertEquals(m.OVERLAY_ALPHA.toFloat(), num("pitch.overlays.alpha"))
        assertEquals(m.OVERLAY_WIDTH_FACTOR, num("pitch.overlays.widthFactor"))
        assertEquals(m.OVERLAY_MIN_WIDTH, num("pitch.overlays.minWidth"))
        assertEquals(m.OVERLAY_DASH.toList(), at("pitch.overlays.dash").jsonArray.map { it.jsonPrimitive.float })
        assertEquals(m.BAND_CALM, num("pitch.overlays.bandCalm"))
        assertEquals(DesignTokens.Item.FIT_SHRINK_MIN, num("items.fitShrinkMin"))
        assertEquals(DesignTokens.Gestures.TURN_TO_FIT_MIN_AREA_GAIN, num("gestures.turnToFit.minAreaGain"))
        assertEquals(DesignTokens.Item.PITCH_REF_PPY, num("items.pitchRefPpy"))
        assertEquals(DesignTokens.Item.PITCH_SHRINK_MIN, num("items.pitchShrinkMin"))
        assertEquals(DesignTokens.Density.MIN_GAP_YD, num("density.minGapYd"))
        assertEquals(DesignTokens.Density.MAX_GAP_YD, num("density.maxGapYd"))
        assertEquals(DesignTokens.Density.REF_W, num("density.referenceViewDp.width"))
        assertEquals(DesignTokens.Density.REF_H, num("density.referenceViewDp.height"))
        val gd = DesignTokens.GhostDiff
        assertEquals(hex(gd.ADDED), str("ghostDiff.added"))
        assertEquals(hex(gd.MOVED), str("ghostDiff.moved"))
        assertEquals(hex(gd.REMOVED), str("ghostDiff.removed"))
        assertEquals(gd.HALO_WIDTH, num("ghostDiff.haloWidth"))
        assertEquals(gd.HALO_FILL_ALPHA.toFloat(), num("ghostDiff.haloFillAlpha"))
        assertEquals(gd.REMOVED_ALPHA, num("ghostDiff.removedAlpha"))
        assertEquals(gd.FROM_ALPHA, num("ghostDiff.fromAlpha"))
        assertEquals(gd.TRAIL_DASH.toList(), at("ghostDiff.trailDash").jsonArray.map { it.jsonPrimitive.float })
        assertEquals(DesignTokens.CoCoach.BAR_HEIGHT, num("coCoach.barHeight"))
        assertEquals(DesignTokens.CoCoach.FIELD_RADIUS, num("coCoach.fieldRadius"))
        assertEquals(DesignTokens.CoCoach.MAX_BUBBLE_LINES.toFloat(), num("coCoach.maxBubbleLines"))
    }

    @Test
    fun gestureNumbersMatch() {
        assertEquals(DesignTokens.Gestures.TWIST_DEAD_ZONE_DEG, num("gestures.twist.deadZoneDeg"))
        assertEquals(DesignTokens.Gestures.TWIST_MAX_SCALE_CHANGE, num("gestures.twist.maxLogScaleChange"))
        assertEquals(DesignTokens.Gestures.TWIST_SETTLE_STEP_DEG, num("gestures.twist.settleStepDeg"))
        assertEquals(DesignTokens.Gestures.TWIST_SETTLE_WITHIN_DEG, num("gestures.twist.settleWithinDeg"))
        assertEquals(DesignTokens.Gestures.AUTO_ORIENT_HYSTERESIS, num("gestures.autoOrientation.hysteresis"))
    }
}
