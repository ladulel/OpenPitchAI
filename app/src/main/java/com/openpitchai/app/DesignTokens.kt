package com.openpitchai.app

/**
 * The one place for the drawing numbers a second renderer (the planned web app) must copy exactly.
 * docs/design-tokens.json mirrors these values and DesignTokensTest keeps the two in step.
 *
 * Units: `dp` values are density-independent pixels at zoom 1 (item art grows with zoom^0.75, see [Sizing]);
 * `world` values are in the 0..1000 world space; `yd` values are real yards.
 * Colours live in [Palette] (canvas) and ui/theme/Color.kt (chrome); turf colours are in [Turf].
 */
object DesignTokens {

    /** Item art sizes (dp at zoom 1), before each item's own `scale`. */
    object Item {
        // Medium (default) art sizes in dp; Small / Large multiply them by SIZE_SMALL / SIZE_LARGE.
        const val PLAYER_R = 12f
        const val BALL_R = 6.5f
        const val CONE_HALF = 9f
        const val DISC_R = 5.5f
        const val SMALL_R = 9.5f         // mannequin, coach
        const val POLE_R = 5.5f
        const val LABEL_TEXT = 12f
        /** Real-size items: width in yards, floored at a minimum dp so they stay visible when zoomed out. */
        const val GOAL_FULL_YD = 8f; const val GOAL_FULL_MIN = 35f
        const val GOAL_MINI_YD = 3f; const val GOAL_MINI_MIN = 21f
        const val HURDLE_YD = 2.5f; const val HURDLE_MIN = 24f
        const val LADDER_W_YD = 2f; const val LADDER_W_MIN = 18f
        const val LADDER_L_YD = 8f; const val LADDER_L_MIN = 58f
        const val REBOUNDER_YD = 3f; const val REBOUNDER_MIN = 27f
        /** Tactical pawn proportions (of PLAYER_R): shoulder oval half-width and half-height, head/number disc radius. */
        const val PAWN_SHOULDER_W = 1.18f
        const val PAWN_SHOULDER_H = 0.5f
        const val PAWN_HEAD = 0.8f
        /** "Item size" display setting (WorkspacePrefs): multipliers on all item art. Large is the pre-round-4 size. */
        const val SIZE_SMALL = 0.85f
        const val SIZE_MEDIUM = 1f
        const val SIZE_LARGE = 1.25f
        /** Item art grows with zoom^ICON_ZOOM_EXP so it stays legible without swamping the pitch. */
        const val ICON_ZOOM_EXP = 0.75f
        /** Smallest share of full size item art shrinks to when the fitted pitch is smaller than the reference fit. */
        const val FIT_SHRINK_MIN = 0.8f
        /**
         * Big pitches get smaller art so 22 players don't swamp an 11v11: art scales by sqrt(refPpy / PITCH_REF_PPY),
         * clamped to PITCH_SHRINK_MIN..1, where refPpy is the preset's dp per yard on the reference phone view.
         * Half pitch, 7v7, boxes and grids stay at 1; 9v9 is about 0.9 and 11v11 about 0.8.
         */
        const val PITCH_REF_PPY = 5f
        const val PITCH_SHRINK_MIN = 0.75f
        /** Hit radius floor in dp (a 48dp target), whatever the art size. */
        const val MIN_TOUCH = 24f
    }

    /** The contrast treatment every item gets: a soft dark drop under a crisp white rim (dp). */
    object Outline {
        const val SHADOW_ALPHA = 0x40          // #00000040
        const val SHADOW_OFFSET_Y = 1.2f
        const val PLAYER_SHADOW = 2.2f
        const val PLAYER_RIM = 1.5f
        const val BALL_SHADOW = 2.6f
        const val BALL_WHITE_HALO = 2.1f
        const val BALL_INK_RING = 1.1f
        const val LINE_UNDERSTROKE = 2.4f      // extra width of the dark #00000073 stroke under every line
        const val LINE_UNDERSTROKE_ALPHA = 0x73
    }

    /** Line styles. Stroke widths are the saved `strokeWidth` defaults; screen width = max(2dp, sw * WIDTH_FACTOR dp). */
    object Lines {
        const val WIDTH_FACTOR = 0.62f
        const val MIN_WIDTH = 2f
        const val ARROW_MIN = 10f              // dp
        const val ARROW_PER_WIDTH = 3.6f       // arrow length = max(ARROW_MIN, width * ARROW_PER_WIDTH), capped at 45% of the chord
        const val ARROW_HALF_WIDTH = 0.52f     // of arrow length
        const val ARROW_NOTCH = 0.78f          // back notch position along the arrow length
        val DASH_RUN = floatArrayOf(9f, 6f)                 // dp on, off
        val DASH_COUNTER = floatArrayOf(16f, 5f, 4f, 5f)    // dash-dot
        const val SNAKE_WAVELENGTH = 13f       // dp
        const val SNAKE_AMPLITUDE = 4f         // dp
        const val SNAKE_STEP = 2.5f            // dp between path samples
        /** Shot: two parallel rails with a see-through gap, and a bigger solid head. */
        const val SHOT_GAP = 0.34f             // gap as a share of the total shot width
        const val SHOT_ARROW_MIN = 16f         // dp
        const val SHOT_ARROW_PER_WIDTH = 3.0f
        const val SEQ_BADGE_R = 8.5f           // dp at Medium; scales with item size and fit, within 0.75..1.3
        /** Plain line (no arrowhead): boundaries, offside and defensive lines. Same stroke as a pass. */
        const val PLAIN_STROKE = 4f
        /** Angle snap while drawing any line: within SNAP_DEG of a multiple of SNAP_STEP_DEG (world axes = pitch axes). */
        const val SNAP_DEG = 4f
        const val SNAP_STEP_DEG = 45f
        const val SNAP_GUIDE_WIDTH = 1.4f      // dp
        const val SNAP_GUIDE_ALPHA = 0x99      // white, 60%
        const val SNAP_GUIDE_EXTEND = 48f      // dp beyond each end
        val SNAP_GUIDE_DASH = floatArrayOf(4f, 5f)          // dp on, off

        fun defaultStroke(style: LineStyle): Float = when (style) {
            LineStyle.SOLID_PASS, LineStyle.DASHED_RUN, LineStyle.SNAKED_DRIBBLE -> 4f
            LineStyle.TRANSITION_COUNTER -> 6f
            LineStyle.SHOT -> 12f
        }
    }

    /** Chrome geometry (dp). */
    object Chrome {
        const val TOUCH_TARGET = 48f
        const val DOCK_CELL_HEIGHT = 54f
        const val RAIL_CELL = 50f
        const val RAIL_WIDTH = 116f
        const val DOCK_LABEL_MAX_SP = 11f
        const val DOCK_LABEL_MIN_SP = 8f
        const val FLOATING_PILL_RADIUS = 16f
        const val FLOATING_PILL_ALPHA = 0.92f
        const val FLOATING_PILL_ELEVATION = 6f
        const val TRAY_RADIUS = 26f
        const val CELL_RADIUS = 14f
        const val CARD_RADIUS = 20f
        const val OVERLAY_RESERVE = 76f        // grass kept clear above the dock for option pills (portrait)
        const val SIDE_LANE = 84f              // landscape: strip beside the drawing rail kept clear for the vertical option lane
    }

    /** Two-finger twist and automatic orientation. */
    object Gestures {
        const val TWIST_DEAD_ZONE_DEG = 12f        // fingers must turn this far before items rotate
        const val TWIST_MAX_SCALE_CHANGE = 0.2f    // |ln(span ratio)| above this makes it a pinch, not a twist
        const val TWIST_SETTLE_STEP_DEG = 45f      // settle on multiples of this...
        const val TWIST_SETTLE_WITHIN_DEG = 2f     // ...only when this close
        const val AUTO_ORIENT_HYSTERESIS = 0.02f   // switch orientation only if the other is >2% larger
        /** "Turn to fit" is offered on a drawn drill when the other orientation shows the pitch this much larger (area). */
        const val TURN_TO_FIT_MIN_AREA_GAIN = 1.25f
    }

    /** Pitch markings under the drawing: touchlines crisp, thirds/channels overlays and mowing bands quieter. */
    object Markings {
        const val OVERLAY_ALPHA = 0x52              // ~32% white; touchlines are 100%
        const val OVERLAY_WIDTH_FACTOR = 0.55f      // of the touchline width
        const val OVERLAY_MIN_WIDTH = 1f            // dp
        val OVERLAY_DASH = floatArrayOf(4f, 6f)     // dp on, dp off
        /** Share of the mowing-band contrast kept while thirds or channels are on. */
        const val BAND_CALM = 0.35f
    }

    /** Spacing kept in drills the app generates (offline parser, agent replies, re-balancer, Tidy). */
    object Density {
        const val MIN_GAP_YD = 3f
        const val MAX_GAP_YD = 10f
        /** Reference view (dp) the gap is tuned for: a 360dp phone with docked bars. */
        const val REF_W = 360f
        const val REF_H = 400f
    }

    /** Co-Coach suggestions previewed over the pitch before they are applied. */
    object GhostDiff {
        const val ADDED = 0xFF22C55E.toInt()       // green halo: new in the suggestion
        const val MOVED = 0xFFF59E0B.toInt()       // amber halo + dashed trail from the old spot
        const val REMOVED = 0xFFEF4444.toInt()     // red dashed ring over the faded item
        const val HALO_WIDTH = 3f                  // dp
        const val HALO_FILL_ALPHA = 0x40           // soft disc under the halo ring
        const val REMOVED_ALPHA = 0.35f            // removed items are drawn at this opacity
        const val FROM_ALPHA = 0.3f                // moved items at their old position
        val TRAIL_DASH = floatArrayOf(6f, 5f)      // dp on, off
    }

    /** Co-Coach bar (docked under the pitch, or a floating pill above the dock). */
    object CoCoach {
        const val BAR_HEIGHT = 56f                 // dp, docked and floating
        const val FIELD_RADIUS = 22f
        const val MAX_BUBBLE_LINES = 4
    }

    /** World-space framing around the pitch (room for goal nets). */
    const val PITCH_MARGIN_WORLD = 36f
}

/** Turf and marking colours, shared by the canvas renderer and chrome previews. */
object Turf {
    const val DAY = 0xFF2E8B57.toInt()
    const val NIGHT = 0xFF1E6B3C.toInt()
    const val SURROUND_DAY = 0xFF27794C.toInt()
    const val SURROUND_NIGHT = 0xFF14442A.toInt()
    const val BAND_DAY = 0xFF329460.toInt()
    const val BAND_NIGHT = 0xFF217242.toInt()
    const val MARKING = 0xFFFFFFFF.toInt()
}
