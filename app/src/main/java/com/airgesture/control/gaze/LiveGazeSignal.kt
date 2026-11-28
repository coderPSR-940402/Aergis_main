package com.airgesture.control.gaze

import com.airgesture.control.PointerCoordinateMapper.Point

/** Consecutive matching exposures are required after start, dropout or a large eye movement. */
internal class LiveGazeSignal {
    private var previous: Point? = null
    private var capturedAt = -1L
    private var stable = false

    fun accept(point: Point?, uptimeMs: Long, display: GazeDisplay) {
        if (uptimeMs <= capturedAt) return
        val before = previous
        stable = point != null && before != null && uptimeMs - capturedAt <= 320L &&
            display.distance(point.x - before.x, point.y - before.y) <= .055f
        previous = point
        capturedAt = uptimeMs
    }

    fun estimate(now: Long): Point? =
        previous.takeIf { stable && now >= capturedAt && now - capturedAt <= 250L }

    fun clear() {
        previous = null
        capturedAt = -1L
        stable = false
    }
}
