package com.airgesture.control.gaze

import kotlin.math.abs

/** Exposure-time fixation evidence for one painted target. */
internal object GazeCapturePolicy {
    const val MIN_SAMPLES = 5
    private const val MIN_DWELL_MS = 400L
    internal const val FINAL_SAMPLE_MS = 250L

    enum class Pace(val settleMs: Long, val windowMs: Long, val maxGapMs: Long, val timeoutMs: Long) {
        STANDARD(800L, 1_550L, 330L, 6_500L),
        EXTRA_TIME(1_250L, 2_000L, 430L, 9_000L)
    }

    data class Fixation(
        val features: DoubleArray,
        val posture: GazeCalibration.Posture?,
        val exposures: List<GazeLab.Observation>
    )

    fun fixation(observations: List<GazeLab.Observation>, nowMs: Long, targetShownAtMs: Long,
        pace: Pace, automatic: Boolean): Fixation? {
        if (nowMs - targetShownAtMs !in 0L until pace.timeoutMs) return null
        val start = targetShownAtMs + if (automatic) pace.settleMs else 0L
        val tail = ArrayList<GazeLab.Observation>()
        for (sample in observations.asReversed()) {
            if (sample.uptimeMs < start || nowMs - sample.uptimeMs > pace.windowMs) break
            if (sample.uptimeMs > nowMs || sample.features?.let { it.size == 4 && it.all(Double::isFinite) } != true) break
            val later = tail.lastOrNull()
            if (later == null && nowMs - sample.uptimeMs > FINAL_SAMPLE_MS ||
                later != null && later.uptimeMs - sample.uptimeMs !in 1L..pace.maxGapMs) break
            tail.add(sample)
        }
        if (tail.size < MIN_SAMPLES || tail.first().uptimeMs - tail.last().uptimeMs < MIN_DWELL_MS) return null
        val center = DoubleArray(4) { i -> median(tail.map { it.features!![i] }) }
        if (tail.any { sample -> center.indices.any { i ->
                abs(sample.features!![i] - center[i]) > if (i < 2) .04 else .035
            } }) return null
        val postures = tail.mapNotNull(GazeLab.Observation::posture)
        val posture = if (postures.size == tail.size) {
            GazeCalibration.Posture(median(postures.map { it.scale }), median(postures.map { it.yaw }),
                median(postures.map { it.pitch }), median(postures.map { it.roll })).also { middle ->
                if (postures.any { !middle.near(it) }) return null
            }
        } else null
        return Fixation(center, posture, tail.asReversed().toList())
    }

    fun stableMedian(observations: List<GazeLab.Observation>, nowMs: Long, targetShownAtMs: Long): DoubleArray? =
        fixation(observations, nowMs, targetShownAtMs, Pace.STANDARD, automatic = false)?.features

    fun automaticCapture(observations: List<GazeLab.Observation>, nowMs: Long, targetShownAtMs: Long): DoubleArray? =
        fixation(observations, nowMs, targetShownAtMs, Pace.STANDARD, automatic = true)?.features

    private fun median(values: List<Double>): Double = values.sorted()[values.size / 2]
}
