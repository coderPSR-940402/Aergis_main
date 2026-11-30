package com.airgesture.control.gaze

import com.airgesture.control.PointerCoordinateMapper.Point

/** Consecutive matching exposures are required after start, dropout or a large eye movement. */
internal class LiveGazeSignal {
    data class Snapshot(
        val stable: Boolean,
        val ageMs: Long?,
        val acceptedSamples: Long,
        val rejectedSamples: Long,
        val dropoutSamples: Long,
        val consecutiveStableSamples: Int
    )

    private var previous: Point? = null
    private var capturedAt = -1L
    private var stable = false
    private var acceptedSamples = 0L
    private var rejectedSamples = 0L
    private var dropoutSamples = 0L
    private var consecutiveStableSamples = 0

    fun accept(point: Point?, uptimeMs: Long, display: GazeDisplay) {
        if (uptimeMs <= capturedAt) {
            rejectedSamples++
            return
        }
        val before = previous
        stable = point != null && before != null && uptimeMs - capturedAt <= 320L &&
            display.distance(point.x - before.x, point.y - before.y) <= .055f
        previous = point
        capturedAt = uptimeMs
        acceptedSamples++
        if (point == null) dropoutSamples++
        consecutiveStableSamples = if (stable) consecutiveStableSamples + 1 else 0
    }

    fun estimate(now: Long): Point? =
        previous.takeIf { stable && now >= capturedAt && now - capturedAt <= 250L }

    fun snapshot(now: Long): Snapshot = Snapshot(
        stable = stable && now >= capturedAt && now - capturedAt <= 250L,
        ageMs = capturedAt.takeIf { it >= 0L }?.let { (now - it).coerceAtLeast(0L) },
        acceptedSamples = acceptedSamples,
        rejectedSamples = rejectedSamples,
        dropoutSamples = dropoutSamples,
        consecutiveStableSamples = consecutiveStableSamples
    )

    fun clear() {
        previous = null
        capturedAt = -1L
        stable = false
        acceptedSamples = 0L
        rejectedSamples = 0L
        dropoutSamples = 0L
        consecutiveStableSamples = 0
    }
}
