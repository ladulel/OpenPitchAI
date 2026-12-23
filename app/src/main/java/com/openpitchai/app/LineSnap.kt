package com.openpitchai.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Angle snapping for lines while they are drawn. The pitch's axes are the world axes (turning the pitch turns the
 * items with it), so "straight relative to the pitch" is a multiple of 45 degrees in world space: along, across,
 * or exactly diagonal. The end point swings about the start and keeps its distance, so a snapped line is never
 * shorter than the coach dragged it. A drag more than [DesignTokens.Lines.SNAP_DEG] away from every multiple is
 * left exactly as drawn, so a deliberate diagonal at 30 or 60 degrees is never pulled.
 */
object LineSnap {
    /** [x]/[y] is the snapped end; [axisDeg] is the guide's direction in 0 until 180 (0 = across the screen, 90 = up and down). */
    data class Result(val x: Float, val y: Float, val axisDeg: Float)

    /** The snapped end for a drag from (sx, sy) to (ex, ey), or null when it is not within [withinDeg] of a multiple of 45. */
    fun snap(
        sx: Float, sy: Float, ex: Float, ey: Float,
        withinDeg: Float = DesignTokens.Lines.SNAP_DEG,
        stepDeg: Float = DesignTokens.Lines.SNAP_STEP_DEG
    ): Result? {
        val dx = ex - sx; val dy = ey - sy
        val len = hypot(dx, dy)
        if (len < 0.001f) return null
        val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val k = (angle / stepDeg).roundToInt()
        val target = k * stepDeg
        if (abs(angle - target) > withinDeg) return null
        val rad = Math.toRadians(target.toDouble())
        // Exact zeros on the axes, so a snapped horizontal line has the very same y at both ends.
        val c = if (abs(target % 180f) == 90f) 0f else cos(rad).toFloat()
        val s = if (target % 180f == 0f) 0f else sin(rad).toFloat()
        val axis = ((target % 180f) + 180f) % 180f
        return Result(sx + c * len, sy + s * len, axis)
    }

    /** True when the drag is already within the snap window but not exactly on the multiple (the guide is worth showing). */
    fun nearAxis(sx: Float, sy: Float, ex: Float, ey: Float) = snap(sx, sy, ex, ey) != null
}
