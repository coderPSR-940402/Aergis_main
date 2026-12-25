package com.airgesture.control.gaze

import com.airgesture.control.PointerCoordinateMapper.Point
import kotlin.math.abs

/** Matched local counterfactuals over the same observed hand path. */
internal class GazeAimComparison(private val display: GazeDisplay, private val radius: Float?) {
    enum class Policy(val label: String) {
        HAND_ONLY("Hand only"), LOWER_HAND_GAIN("65% hand gain"),
        INCUMBENT("Incumbent assist"), VALIDATED_RADIUS("Uncertainty assist")
    }

    data class Result(val targets: Int, val unavailableHandTargets: Int, val samples: Int,
        val unavailableGaze: Int, val toward: Int, val away: Int, val neutral: Int,
        val outsideRadius: Int, val eyeFrames: Int, val modeledEyeFrames: Int,
        val meanErrorPx: Map<Policy, Double>, val usableSamples: Map<Policy, Int>)

    private val gazeSignal = LiveGazeSignal()
    private val incumbent = GazeAimAssist()
    private val uncertainty = GazeAimAssist(uncertaintyAware = true)
    private val totals = DoubleArray(Policy.entries.size)
    private var target: Point? = null
    private var shownAt = 0L
    private var previousTime = -1L
    private var previousObservedAt = -1L
    private var previousHand: Point? = null
    private var steadySince = 0L
    private var owner: String? = null
    private var anchor: Point? = null
    private var targetSamples = 0
    private var targets = 0
    private var unavailableHandTargets = 0
    private var samples = 0
    private var unavailableGaze = 0
    private var toward = 0
    private var away = 0
    private var neutral = 0
    private var outsideRadius = 0
    private var eyeFrames = 0
    private var modeledEyeFrames = 0
    private val usableSamples = IntArray(Policy.entries.size)

    fun startTarget(point: Point, drawnAt: Long) {
        target = point
        shownAt = drawnAt
        previousTime = -1L
        previousObservedAt = -1L
        previousHand = null
        owner = null
        anchor = null
        targetSamples = 0
        gazeSignal.clear()
        incumbent.reset()
        uncertainty.reset()
    }

    fun observeGaze(point: Point?, capturedAt: Long) {
        if (target == null || capturedAt < shownAt) return
        eyeFrames++
        if (point != null) modeledEyeFrames++
        gazeSignal.accept(point, capturedAt, display)
    }

    fun observeHand(hand: Point, timestamp: Long, observedAt: Long, handOwner: String) {
        val goal = target ?: return
        if (observedAt < shownAt || timestamp <= previousTime || observedAt < previousObservedAt || handOwner.isBlank() ||
            owner?.let { it != handOwner } == true || !hand.x.isFinite() || !hand.y.isFinite()) return
        owner = handOwner
        val start = anchor ?: hand.also { anchor = it }
        val previous = previousHand
        if (previous == null || timestamp - previousTime > 125L ||
            display.distance(hand.x - previous.x, hand.y - previous.y) > .020f) steadySince = observedAt
        previousTime = timestamp
        previousObservedAt = observedAt
        previousHand = hand
        val gaze = gazeSignal.estimate(observedAt)
        val incumbentPoint = incumbent.update(hand, timestamp, gaze, display = display)
        val uncertaintyPoint = uncertainty.update(hand, timestamp, gaze, display = display, uncertaintyRadius = radius)
        if (observedAt - shownAt < 650L || observedAt - steadySince < 350L) return
        val lowGain = Point(start.x + .65f * (hand.x - start.x), start.y + .65f * (hand.y - start.y))
        addError(Policy.HAND_ONLY, hand, goal)
        addError(Policy.LOWER_HAND_GAIN, lowGain, goal)
        targetSamples++
        samples++
        if (gaze == null) {
            unavailableGaze++
            return
        }
        addError(Policy.INCUMBENT, incumbentPoint, goal)
        addError(Policy.VALIDATED_RADIUS, uncertaintyPoint, goal)
        val aimX = (goal.x - hand.x) * display.horizontalScale
        val aimY = (goal.y - hand.y) * display.verticalScale
        val gazeX = (gaze.x - hand.x) * display.horizontalScale
        val gazeY = (gaze.y - hand.y) * display.verticalScale
        val dot = aimX * gazeX + aimY * gazeY
        when {
            abs(dot) <= .000001f -> neutral++
            dot > 0f -> toward++
            else -> away++
        }
        if (radius != null && display.distance(gaze.x - goal.x, gaze.y - goal.y) > radius) outsideRadius++
    }

    fun finishTarget() {
        if (target == null) return
        target = null
        targets++
        if (targetSamples == 0) unavailableHandTargets++
    }

    fun result(): Result {
        val policies = Policy.entries.filter { policy -> when (policy) {
            Policy.HAND_ONLY, Policy.LOWER_HAND_GAIN -> true
            Policy.INCUMBENT -> usableSamples[policy.ordinal] > 0
            Policy.VALIDATED_RADIUS -> usableSamples[policy.ordinal] > 0 && radius != null
        } }
        val means = policies.associateWith { policy ->
            totals[policy.ordinal] / usableSamples[policy.ordinal]
        }
        return Result(targets, unavailableHandTargets, samples, unavailableGaze, toward, away,
            neutral, outsideRadius, eyeFrames, modeledEyeFrames, means,
            policies.associateWith { usableSamples[it.ordinal] })
    }

    private fun addError(policy: Policy, point: Point, goal: Point) {
        totals[policy.ordinal] += display.distance(point.x - goal.x, point.y - goal.y) * minOf(display.width, display.height)
        usableSamples[policy.ordinal]++
    }
}
