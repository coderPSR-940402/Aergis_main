package com.airgesture.control.gaze

import kotlin.math.hypot

/**
 * Held-out accuracy measurement. All estimates and targets use normalized full-display
 * coordinates, but the Euclidean error must be weighted by the actual screen pixel dimensions.
 * This code never authorizes an Android action.
 */
internal object GazeValidation {
    data class Target(val label: String, val x: Float, val y: Float)

    // Held out from the nine calibration pairs (.15, .50, .85); positions are within
    // the Gaze Lab canvas, not the entire Android display's reachable corners.
    val targets: List<Target> = listOf(
        Target("Top-left", .10f, .10f),
        Target("Top edge", .52f, .10f),
        Target("Top-right", .90f, .10f),
        Target("Right edge", .90f, .52f),
        Target("Bottom-right", .90f, .90f),
        Target("Bottom edge", .48f, .90f),
        Target("Bottom-left", .10f, .90f),
        Target("Left edge", .10f, .48f),
        Target("Center", .54f, .54f)
    )
    val confirmationTargets: List<Target> = listOf(
        Target("Confirmation center", .46f, .46f),
        Target("Confirmation bottom-left", .12f, .88f),
        Target("Confirmation right edge", .88f, .47f),
        Target("Confirmation top-left", .12f, .12f),
        Target("Confirmation bottom edge", .55f, .88f),
        Target("Confirmation top-right", .88f, .12f),
        Target("Confirmation left edge", .12f, .55f),
        Target("Confirmation bottom-right", .88f, .88f),
        Target("Confirmation top edge", .45f, .12f)
    )

    /** Signed prediction minus target: positive x is right, positive y is down. */
    data class Error(
        val diagonalPercent: Double,
        val horizontalPx: Double,
        val verticalPx: Double,
        val distancePx: Double
    )
    data class Summary(val medianPercent: Double, val worstPercent: Double, val worstIndex: Int)
    data class AvailableSummary(
        val measurableCount: Int, val unavailableCount: Int,
        val medianPercent: Double?, val worstPercent: Double?, val worstIndex: Int?
    )

    fun measure(predictedX: Float, predictedY: Float, targetX: Float, targetY: Float,
        widthPx: Float, heightPx: Float): Error? {
        if (listOf(predictedX, predictedY, targetX, targetY, widthPx, heightPx).any { !it.isFinite() } ||
            widthPx <= 0f || heightPx <= 0f ||
            listOf(predictedX, predictedY, targetX, targetY).any { it !in 0f..1f }) return null
        val dx = (predictedX.toDouble() - targetX.toDouble()) * widthPx.toDouble()
        val dy = (predictedY.toDouble() - targetY.toDouble()) * heightPx.toDouble()
        val distance = hypot(dx, dy)
        val diagonal = hypot(widthPx.toDouble(), heightPx.toDouble())
        return Error(distance / diagonal * 100.0, dx, dy, distance)
    }

    fun summarize(errors: List<Error>): Summary? {
        if (errors.isEmpty() || errors.any { !it.diagonalPercent.isFinite() }) return null
        val ordered = errors.map { it.diagonalPercent }.sorted()
        val middle = ordered.size / 2
        val median = if (ordered.size % 2 == 1) ordered[middle]
            else (ordered[middle - 1] + ordered[middle]) / 2.0
        val worstIndex = errors.indices.maxByOrNull { errors[it].diagonalPercent } ?: return null
        return Summary(median, errors[worstIndex].diagonalPercent, worstIndex)
    }
    fun passesAssistCheck(errors: List<Error?>): Boolean {
        if (errors.size != targets.size || errors.any { it == null }) return false
        val summary = summarize(errors.filterNotNull()) ?: return false
        return summary.medianPercent <= 5.0 && summary.worstPercent <= 10.0
    }

    /** Bounds all observed usable exposures and reserves one percent of the short edge. */
    fun empiricalRadius(display: GazeDisplay, exposures: List<List<Error>?>): Float? {
        if (exposures.size != targets.size || exposures.any { it.isNullOrEmpty() }) return null
        val worst = exposures.filterNotNull().flatten().maxOf(Error::distancePx)
        val radius = (worst / minOf(display.width, display.height)).toFloat() + .01f
        return radius.takeIf { it.isFinite() && it > 0f && it < GazeAimAssist.NEARBY_RADIUS }
    }

    fun isCovered(display: GazeDisplay, radius: Float, exposures: List<Error>?): Boolean =
        !exposures.isNullOrEmpty() && radius.isFinite() && radius > 0f &&
            exposures.all { it.distancePx.isFinite() && it.distancePx <= radius * minOf(display.width, display.height) }

    /**
     * Validation rejection is evidence of non-coverage, never an ignorable missing value.
     * Median is computed over measurable targets only and must be labeled with its count.
     * The worst index always refers to the original target sequence, not a filtered list.
     */
    fun summarizeAvailable(errors: List<Error?>): AvailableSummary {
        val measured = errors.mapIndexedNotNull { index, error ->
            error?.takeIf { it.diagonalPercent.isFinite() }?.let { index to it.diagonalPercent }
        }
        val missing = errors.size - measured.size
        if (measured.isEmpty()) return AvailableSummary(0, missing, null, null, null)
        val ordered = measured.map { it.second }.sorted()
        val n = ordered.size
        val median = if (n % 2 == 1) ordered[n / 2]
            else (ordered[n / 2 - 1] + ordered[n / 2]) / 2.0
        val worst = measured.maxBy { it.second }
        return AvailableSummary(measured.size, missing, median, worst.second, worst.first)
    }

}
