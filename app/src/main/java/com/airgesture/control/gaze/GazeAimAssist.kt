package com.airgesture.control.gaze

import com.airgesture.control.PointerCoordinateMapper.Point
import kotlin.math.hypot

/** A small translation of the existing fingertip trajectory; owns no input authority. */
internal class GazeAimAssist {
    private var previousHand: Point? = null
    private var previousAt = 0L
    private var offsetX = 0f
    private var offsetY = 0f

    fun update(hand: Point, timeMs: Long, gaze: Point?, hold: Boolean = false,
        display: GazeDisplay? = null): Point {
        val previous = previousHand
        val interval = timeMs - previousAt
        previousHand = hand
        previousAt = timeMs
        if (hold || previous == null || interval <= 0L) return applyOffset(hand, display)
        if (gaze == null && offsetX == 0f && offsetY == 0f) return hand

        val scaleX = display?.horizontalScale ?: 1f
        val scaleY = display?.verticalScale ?: 1f
        val handTravel = hypot((hand.x - previous.x) * scaleX, (hand.y - previous.y) * scaleY)
        var targetX = 0f
        var targetY = 0f
        if (gaze != null && interval <= MAX_FRAME_GAP_MS && handTravel <= MAX_HAND_SPEED * interval) {
            val dx = gaze.x - hand.x
            val dy = gaze.y - hand.y
            val gap = hypot(dx * scaleX, dy * scaleY)
            if (gap > 0f && gap <= NEARBY_RADIUS) {
                val weight = minOf(.6f, MAX_OFFSET / gap)
                targetX = dx * weight
                targetY = dy * weight
            }
        }
        val dx = targetX - offsetX
        val dy = targetY - offsetY
        val distance = hypot(dx * scaleX, dy * scaleY)
        val step = OFFSET_RATE * interval.coerceAtMost(50L)
        if (distance <= step) {
            offsetX = targetX
            offsetY = targetY
        } else {
            offsetX += dx * (step / distance)
            offsetY += dy * (step / distance)
        }
        return applyOffset(hand, display)
    }

    private fun applyOffset(hand: Point, display: GazeDisplay?): Point {
        if (offsetX == 0f && offsetY == 0f) return hand
        // Keep both screen endpoints reachable during a drag. Edge taper depends
        // only on hand motion, even when the gaze offset is frozen.
        val xWeight = minOf(hand.x, 1f - hand.x) * (display?.horizontalScale ?: 1f) / EDGE_TAPER
        val yWeight = minOf(hand.y, 1f - hand.y) * (display?.verticalScale ?: 1f) / EDGE_TAPER
        return Point(hand.x + offsetX * xWeight.coerceIn(0f, 1f),
            hand.y + offsetY * yWeight.coerceIn(0f, 1f))
    }

    fun reset() {
        previousHand = null
        previousAt = 0L
        offsetX = 0f
        offsetY = 0f
    }

    private companion object {
        // Distances are fractions of the shorter display edge.
        const val MAX_OFFSET = .020f
        const val NEARBY_RADIUS = .15f
        const val EDGE_TAPER = .10f
        const val MAX_HAND_SPEED = .0004f // per millisecond
        const val OFFSET_RATE = .00010f // per millisecond
        const val MAX_FRAME_GAP_MS = 125L
    }
}
