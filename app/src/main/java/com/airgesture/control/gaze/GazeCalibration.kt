package com.airgesture.control.gaze

import kotlin.math.abs
import kotlin.math.max

/** Experimental local fit; an estimate never carries click/gesture authority. */
internal class GazeCalibration {
    data class Sample(val features: DoubleArray, val x: Double, val y: Double, val posture: Posture? = null)
    data class Posture(val scale: Double, val yaw: Double, val pitch: Double, val roll: Double) {
        fun near(other: Posture): Boolean =
            scale > 0.0 && other.scale > 0.0 && abs(scale - other.scale) <= max(scale, other.scale) * .18 &&
                yaw.isFinite() && pitch.isFinite() && roll.isFinite() &&
                other.yaw.isFinite() && other.pitch.isFinite() && other.roll.isFinite() &&
                abs(yaw - other.yaw) <= .065 &&
                abs(pitch - other.pitch) <= .065 && abs(roll - other.roll) <= .065
    }
    var model: Model? = null
        private set

    fun fit(samples: List<Sample>): Boolean {
        model = null
        if (samples.size < 9 || samples.any {
                !valid(it.features) || !it.x.isFinite() || !it.y.isFinite() ||
                    it.x !in 0.0..1.0 || it.y !in 0.0..1.0
            }) return false

        val limits = (0..3).map { i -> samples.minOf { it.features[i] } to samples.maxOf { it.features[i] } }
        if ((0..1).any { limits[it].second - limits[it].first < .01 }) return false

        val irisOnly = robustFit(samples, limits, includeHead = false)
        val withHead = robustFit(samples, limits, includeHead = true)
        val fitted = when {
            irisOnly == null -> withHead
            withHead == null -> irisOnly
            else -> {
                // A nine-point sweep can correlate head movement with target order.
                // Keep head translation only when it improves out-of-sample targets.
                val irisError = crossValidatedError(samples, limits, includeHead = false)
                val headError = crossValidatedError(samples, limits, includeHead = true)
                if (headError.isFinite() && headError + MIN_HEAD_IMPROVEMENT < irisError) withHead else irisOnly
            }
        } ?: return false
        val postureSamples = samples.mapNotNull(Sample::posture)
        if (postureSamples.isNotEmpty() && (postureSamples.size != samples.size ||
                postureSamples.any { !it.scale.isFinite() || !it.yaw.isFinite() ||
                    !it.pitch.isFinite() || !it.roll.isFinite() || it.scale <= 0.0 } ||
                postureSamples.drop(1).any { !it.near(postureSamples.first()) })) return false
        model = Model(fitted, limits, postureSamples)
        return true
    }
    fun estimate(features: DoubleArray, posture: Posture? = null): Pair<Float, Float>? =
        model?.estimate(features, posture)

    class Model internal constructor(
        private val weights: Array<DoubleArray>,
        private val limits: List<Pair<Double, Double>>,
        private val postures: List<Posture> = emptyList()
    ) {
        fun acceptsPosture(posture: Posture?): Boolean =
            postures.isEmpty() || posture != null && postures.any { it.near(posture) }

        fun estimate(features: DoubleArray, posture: Posture? = null): Pair<Float, Float>? {
            if (!acceptsPosture(posture)) return null
            if (!valid(features) || features.indices.any { i ->
                    val tolerance = if (i < 2) .02 else .045
                    features[i] !in (limits[i].first - tolerance)..(limits[i].second + tolerance)
                }) return null
            val f = doubleArrayOf(1.0, *features)
            val x = predict(weights[0], f)
            val y = predict(weights[1], f)
            if (!x.isFinite() || !y.isFinite() || x !in 0.0..1.0 || y !in 0.0..1.0) return null
            return x.toFloat() to y.toFloat()
        }
    }

    private companion object {
        const val FEATURE_COUNT = 5
        const val RIDGE_LAMBDA = .01
        const val ROBUST_ITERATIONS = 3
        const val HUBER_DELTA = .035
        const val MIN_INLIER_WEIGHT = .5
        const val MIN_INLIERS = 7
        const val MAX_TRAINING_ERROR = .15
        const val MIN_HEAD_IMPROVEMENT = .01

        fun valid(features: DoubleArray) = features.size == 4 && features.all { it.isFinite() }

        fun predict(weights: DoubleArray, features: DoubleArray): Double =
            weights.indices.sumOf { weights[it] * features[it] }

        fun crossValidatedError(samples: List<Sample>, limits: List<Pair<Double, Double>>, includeHead: Boolean): Double {
            val errors = samples.indices.map { index ->
                val training = samples.filterIndexed { i, _ -> i != index }
                val fit = robustFit(training, limits, includeHead) ?: return@map Double.POSITIVE_INFINITY
                val sample = samples[index]
                val f = doubleArrayOf(1.0, *sample.features)
                max(abs(predict(fit[0], f) - sample.x), abs(predict(fit[1], f) - sample.y))
            }.sorted()
            // One corrupted fixation should not determine the selected model.
            return errors.dropLast(1).average()
        }

        fun robustFit(samples: List<Sample>, limits: List<Pair<Double, Double>>,
            includeHead: Boolean): Array<DoubleArray>? {
            // Start with equal weights, then down-weight samples with a large residual.
            // This keeps a single blink/landmark glitch from dominating a small calibration set.
            var weights = DoubleArray(samples.size) { 1.0 }
            var candidate: Array<DoubleArray>? = null
            repeat(ROBUST_ITERATIONS) {
                candidate = fitWeighted(samples, weights, limits, includeHead) ?: return null
                val current = candidate
                weights = samples.map { sample ->
                    val f = doubleArrayOf(1.0, *sample.features)
                    val dx = predict(current[0], f) - sample.x
                    val dy = predict(current[1], f) - sample.y
                    val residual = max(abs(dx), abs(dy))
                    // Huber-style influence: retain good points, reduce outlier influence.
                    if (residual <= HUBER_DELTA) 1.0 else HUBER_DELTA / residual
                }.toDoubleArray()
            }

            val fitted = candidate ?: return null
            val reliable = samples.indices.filter { weights[it] >= MIN_INLIER_WEIGHT }
            if (reliable.size < MIN_INLIERS) return null
            val inlierError = reliable.maxOf { index ->
                val sample = samples[index]
                val f = doubleArrayOf(1.0, *sample.features)
                max(abs(predict(fitted[0], f) - sample.x), abs(predict(fitted[1], f) - sample.y))
            }
            // Training residual rejects a broken fit, but intentionally excludes samples
            // whose robust weight identifies them as isolated corrupted observations.
            if (inlierError > MAX_TRAINING_ERROR) return null
            if (fitted.any { row -> row.any { !it.isFinite() } }) return null
            return fitted
        }

        /** Solves two weighted ridge regressions using pivoted Gauss-Jordan elimination. */
        fun fitWeighted(samples: List<Sample>, weights: DoubleArray,
            limits: List<Pair<Double, Double>>, includeHead: Boolean): Array<DoubleArray>? {
            val matrix = Array(FEATURE_COUNT) { DoubleArray(FEATURE_COUNT + 2) }
            samples.forEachIndexed { index, sample ->
                val weight = weights[index].coerceIn(.05, 1.0)
                val f = doubleArrayOf(1.0, *sample.features)
                if (!includeHead) {
                    f[3] = 0.0
                    f[4] = 0.0
                }
                for (i in 0 until FEATURE_COUNT) {
                    for (j in 0 until FEATURE_COUNT) matrix[i][j] += weight * f[i] * f[j]
                    matrix[i][FEATURE_COUNT] += weight * f[i] * sample.x
                    matrix[i][FEATURE_COUNT + 1] += weight * f[i] * sample.y
                }
            }
            // Penalize a coefficient's effect across its measured range. A fixed
            // penalty in raw landmark units would flatten valid small eye movement.
            for (i in 1 until FEATURE_COUNT) {
                val (min, max) = limits[i - 1]
                val span = (max - min).coerceAtLeast(.001)
                matrix[i][i] += if (!includeHead && i >= 3) 1.0 else RIDGE_LAMBDA * span * span
            }

            for (column in 0 until FEATURE_COUNT) {
                val pivot = (column until FEATURE_COUNT).maxBy { abs(matrix[it][column]) }
                if (abs(matrix[pivot][column]) < 1e-9) return null
                val swap = matrix[column]
                matrix[column] = matrix[pivot]
                matrix[pivot] = swap
                val divisor = matrix[column][column]
                for (j in column until matrix[column].size) matrix[column][j] /= divisor
                for (i in 0 until FEATURE_COUNT) if (i != column) {
                    val factor = matrix[i][column]
                    for (j in column until matrix[i].size) matrix[i][j] -= factor * matrix[column][j]
                }
            }
            return Array(2) { output ->
                DoubleArray(FEATURE_COUNT) { matrix[it][FEATURE_COUNT + output] }
            }
        }
    }
}
