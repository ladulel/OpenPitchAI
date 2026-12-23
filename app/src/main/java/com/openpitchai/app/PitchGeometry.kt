package com.openpitchai.app

import kotlin.math.max
import kotlin.math.min

/** Real-world proportions of each preset, in yards. "Pitch space": u runs across the width, v along the length from the top goal line. */
data class PitchSpec(
    val preset: PitchPreset,
    val widthYd: Float,
    val lengthYd: Float,
    val goalAtTop: Boolean = false,
    val goalAtBottom: Boolean = false,
    val penaltyW: Float = 0f,
    val penaltyD: Float = 0f,
    val goalAreaW: Float = 0f,
    val goalAreaD: Float = 0f,
    val spotYd: Float = 0f,
    val arcR: Float = 0f,
    val goalW: Float = 0f,
    val centreCircleR: Float = 0f,
    /** True when the end opposite the (only) goal is just a cut-off, drawn dashed instead of as a touchline. */
    val openFarEnd: Boolean = false,
    val halfwayLineAtFarEnd: Boolean = false,
    val showsLines: Boolean = true
) {
    /** units/yard at which the longest side exactly fills the 0..1000 world. */
    val fitUnitsPerYard: Float get() = 1000f / max(widthYd, lengthYd)
}

object PitchSpecs {
    private val all: Map<PitchPreset, PitchSpec> = listOf(
        PitchSpec(
            PitchPreset.FULL_11V11, 70f, 110f, goalAtTop = true, goalAtBottom = true,
            penaltyW = 44f, penaltyD = 18f, goalAreaW = 20f, goalAreaD = 6f, spotYd = 12f, arcR = 10f,
            goalW = 8f, centreCircleR = 10f
        ),
        PitchSpec(
            PitchPreset.HALF_PITCH, 70f, 55f, goalAtTop = true,
            penaltyW = 44f, penaltyD = 18f, goalAreaW = 20f, goalAreaD = 6f, spotYd = 12f, arcR = 10f,
            goalW = 8f, centreCircleR = 10f, halfwayLineAtFarEnd = true
        ),
        PitchSpec(
            PitchPreset.BUILD_UP_THIRD, 70f, 40f, goalAtBottom = true,
            penaltyW = 44f, penaltyD = 18f, goalAreaW = 20f, goalAreaD = 6f, spotYd = 12f, arcR = 10f,
            goalW = 8f, openFarEnd = true
        ),
        PitchSpec(
            PitchPreset.SET_PIECE_BOX, 70f, 36f, goalAtTop = true,
            penaltyW = 44f, penaltyD = 18f, goalAreaW = 20f, goalAreaD = 6f, spotYd = 12f, arcR = 10f,
            goalW = 8f, openFarEnd = true
        ),
        PitchSpec(
            PitchPreset.NINE_V_NINE, 60f, 80f, goalAtTop = true, goalAtBottom = true,
            penaltyW = 30f, penaltyD = 12f, goalAreaW = 14f, goalAreaD = 5f, spotYd = 9f, arcR = 8f,
            goalW = 6f, centreCircleR = 8f
        ),
        PitchSpec(
            PitchPreset.SEVEN_V_SEVEN, 45f, 60f, goalAtTop = true, goalAtBottom = true,
            penaltyW = 24f, penaltyD = 10f, spotYd = 8f, arcR = 6f, goalW = 6f, centreCircleR = 6f
        ),
        PitchSpec(
            PitchPreset.PENALTY_BOX, 54f, 28f, goalAtTop = true,
            penaltyW = 44f, penaltyD = 18f, goalAreaW = 20f, goalAreaD = 6f, spotYd = 12f, arcR = 10f,
            goalW = 8f, openFarEnd = true
        ),
        PitchSpec(PitchPreset.BLANK_GRASS, 40f, 40f, showsLines = false)
    ).associateBy { it.preset }

    fun of(preset: PitchPreset): PitchSpec = all.getValue(preset)
}

/** Where the pitch sits inside the 0..1000 world for a given graphic. The pitch is always centred on (500, 500). */
class PitchLayout(val spec: PitchSpec, val horizontal: Boolean, unitsPerYard: Float) {
    /** Never larger than what fits the world, so oversized unitsPerYard values cannot push the pitch off-canvas. */
    val upy: Float = min(unitsPerYard, spec.fitUnitsPerYard)
    private val wUnits = spec.widthYd * upy
    private val lUnits = spec.lengthYd * upy
    val left: Float = 500f - (if (horizontal) lUnits else wUnits) / 2f
    val top: Float = 500f - (if (horizontal) wUnits else lUnits) / 2f
    val right: Float = 500f + (if (horizontal) lUnits else wUnits) / 2f
    val bottom: Float = 500f + (if (horizontal) wUnits else lUnits) / 2f

    /** Pitch-space (yards) to world x. */
    fun worldX(uYd: Float, vYd: Float): Float = left + (if (horizontal) vYd else uYd) * upy
    fun worldY(uYd: Float, vYd: Float): Float = top + (if (horizontal) uYd else vYd) * upy

    companion object {
        fun of(g: Graphic) = PitchLayout(PitchSpecs.of(g.pitch), g.isHorizontalPitch, g.unitsPerYard)
    }
}

/** Uniform world-to-screen mapping: one scale for both axes, so geometry never distorts. */
/** Screen strips (px) covered by bars or floating pills, kept clear of the fitted pitch. */
data class FitInsets(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    companion object { val NONE = FitInsets() }
}

/** [refPpy]: dp per yard when this pitch is fitted on the reference phone view ([DesignTokens.Density]); 0 = unknown. */
data class ViewTransform(val k: Float, val cx: Float, val cy: Float, val vw: Float, val vh: Float, val zoom: Float = 1f, val refPpy: Float = 0f) {
    fun sx(wx: Float) = (wx - cx) * k + vw / 2f
    fun sy(wy: Float) = (wy - cy) * k + vh / 2f
    fun wx(sx: Float) = (sx - vw / 2f) / k + cx
    fun wy(sy: Float) = (sy - vh / 2f) / k + cy
    fun worldLen(px: Float) = px / k

    companion object {
        const val MARGIN = DesignTokens.PITCH_MARGIN_WORLD   // room for goal nets, not a frame of empty grass
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 4f

        /** Scale at zoom 1: the pitch plus a small margin fills the viewport, centred (letterboxed on the other axis). */
        fun fitScale(layout: PitchLayout, vw: Float, vh: Float): Float {
            val w = (layout.right - layout.left) + 2 * MARGIN
            val h = (layout.bottom - layout.top) + 2 * MARGIN
            return if (vw <= 0f || vh <= 0f) 1f else min(vw / w, vh / h)
        }

        /**
         * [insets] are screen strips covered by bars or floating pills. At zoom 1 the pitch is fitted into the space
         * they leave, then centred on the whole view and nudged only as far as needed to clear them, so a pitch
         * that is limited by width sits in the visual middle rather than hugging one bar.
         */
        fun build(
            layout: PitchLayout, vw: Float, vh: Float, zoom: Float, centerX: Float, centerY: Float,
            insets: FitInsets = FitInsets.NONE
        ): ViewTransform {
            val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
            val aw = (vw - insets.left - insets.right).coerceAtLeast(vw * 0.4f)
            val ah = (vh - insets.top - insets.bottom).coerceAtLeast(vh * 0.4f)
            val k = fitScale(layout, aw, ah) * z
            val ref = layout.upy * fitScale(layout, DesignTokens.Density.REF_W, DesignTokens.Density.REF_H)
            if (z <= 1.001f) {
                val pw = ((layout.right - layout.left) + 2 * MARGIN) * k
                val ph = ((layout.bottom - layout.top) + 2 * MARGIN) * k
                val sx = centred(vw, pw, insets.left, insets.right)
                val sy = centred(vh, ph, insets.top, insets.bottom)
                return ViewTransform(k, 500f - (sx - vw / 2f) / k, 500f - (sy - vh / 2f) / k, vw, vh, z, ref)
            }
            return ViewTransform(k, clampCenter(centerX, vw / k), clampCenter(centerY, vh / k), vw, vh, z, ref)
        }

        /** Screen centre for content of [size] in a view of [span] with covered strips [lo] and [hi]. */
        internal fun centred(span: Float, size: Float, lo: Float, hi: Float): Float {
            val free = span - lo - hi
            if (size >= free) return lo + free / 2f
            return (span / 2f).coerceIn(lo + size / 2f, span - hi - size / 2f)
        }

        /** Keeps the visible window within the world (plus margin); when the window is larger than the world it stays centred. */
        private fun clampCenter(c: Float, visibleSpan: Float): Float {
            val half = visibleSpan / 2f
            val lo = half - MARGIN
            val hi = 1000f + MARGIN - half
            return if (lo >= hi) 500f else c.coerceIn(lo, hi)
        }
    }
}

/**
 * Default orientation for a new pitch: North-South (goal at the top, the U.S. Soccer convention) on a
 * portrait screen; on a landscape screen the pitch's longer side runs across. Rotate Pitch 90 switches it afterwards.
 */
fun defaultHorizontal(portraitScreen: Boolean, spec: PitchSpec? = null): Boolean =
    // Portrait phones: goal at the top (North-South, attacking up). Landscape: lay the pitch's long side along the screen.
    if (portraitScreen) false else spec == null || spec.lengthYd > spec.widthYd
