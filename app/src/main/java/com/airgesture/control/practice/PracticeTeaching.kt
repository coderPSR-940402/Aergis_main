package com.airgesture.control.practice

import com.airgesture.control.filtering.Point3D
import kotlin.math.sqrt

internal enum class TeachingPrompt { POSITIVE_EXAMPLE, NEGATIVE_EXAMPLE, TRY_MOVEMENT, TRY_ORDINARY }

internal data class PracticeTeachingState(
    val prompt: TeachingPrompt = TeachingPrompt.POSITIVE_EXAMPLE,
    val positiveExamples: Int = 0,
    val negativeExamples: Int = 0,
    val hits: Int = 0,
    val misses: Int = 0,
    val falseMatches: Int = 0,
    val correctRejections: Int = 0,
    val feedback: PracticeFeedback = PracticeFeedback.TEACH_READY,
    val phase: PracticeFeedback? = null
)

internal class PracticeTeaching {
    private data class Sample(val timeMs: Long, val exposureUptimeMs: Long, val center: Point3D, val width: Float)
    private data class Recording(
        val startMs: Long,
        val endMs: Long,
        val samples: MutableList<Sample> = mutableListOf(),
        var owner: String? = null,
        var interrupted: Boolean = false
    )

    var state = PracticeTeachingState()
        private set

    private var recording: Recording? = null
    private val positives = mutableListOf<List<Point3D>>()
    private val negatives = mutableListOf<List<Point3D>>()

    fun start(nowMs: Long): Boolean {
        if (recording != null) return false
        val start = nowMs + COUNTDOWN_MS
        recording = Recording(start, start + RECORDING_MS)
        setPhase(PracticeFeedback.COUNTDOWN)
        return true
    }

    fun observe(frame: PracticeFrame) {
        val current = recording ?: return
        val exposedAt = exposureUptime(frame)
        if (exposedAt in current.startMs until current.endMs && !current.interrupted) {
            val width = frame.palmWidth()
            val center = frame.visible(9)
            val owner = frame.ownerId
            val previous = current.samples.lastOrNull()
            if (width == null || center == null || owner == null ||
                (current.owner != null && current.owner != owner) ||
                (previous != null && frame.timestampMs - previous.timeMs > PracticeSession.MAX_GAP_MS)) {
                current.interrupted = true
            } else {
                if (current.owner == null) current.owner = owner
                current.samples += Sample(frame.timestampMs, exposedAt,
                    Point3D(center.x * frame.aspectRatio, center.y, center.z * frame.depthScale), width)
            }
        }
        tick(frame.observedUptimeMs)
    }

    fun missing(frame: PracticeFrame) {
        val current = recording ?: return
        if (current.owner != null && exposureUptime(frame) in current.startMs until current.endMs) {
            current.interrupted = true
        }
        tick(frame.observedUptimeMs)
    }

    fun tick(nowMs: Long) {
        val current = recording ?: return
        when {
            nowMs >= current.endMs -> {
                finish(current)
                recording = null
            }
            nowMs >= current.startMs -> setPhase(PracticeFeedback.RECORDING)
        }
    }

    private fun exposureUptime(frame: PracticeFrame) =
        frame.observedUptimeMs - frame.ageMs.coerceAtLeast(0L)

    private fun setPhase(feedback: PracticeFeedback) {
        state = state.copy(feedback = feedback, phase = feedback)
    }

    private fun finish(current: Recording) {
        val samples = current.samples
        val path = if (!current.interrupted && samples.size >= 5 &&
            samples.first().exposureUptimeMs - current.startMs <= PracticeSession.MAX_GAP_MS &&
            current.endMs - samples.last().exposureUptimeMs <= PracticeSession.MAX_GAP_MS &&
            samples.last().timeMs - samples.first().timeMs >= 1000L) resample(samples) else null
        if (path == null || (state.prompt == TeachingPrompt.POSITIVE_EXAMPLE &&
                path.maxOf { it.distanceTo(Point3D(0f, 0f)) } < .35f)) {
            state = state.copy(feedback = PracticeFeedback.RECORDING_REJECTED, phase = null)
            return
        }
        state = when (state.prompt) {
            TeachingPrompt.POSITIVE_EXAMPLE -> {
                positives += path
                state.copy(positiveExamples = positives.size, feedback = PracticeFeedback.EXAMPLE_SAVED,
                    prompt = if (positives.size == EXAMPLES) TeachingPrompt.NEGATIVE_EXAMPLE else state.prompt)
            }
            TeachingPrompt.NEGATIVE_EXAMPLE -> {
                negatives += path
                state.copy(negativeExamples = negatives.size, feedback = PracticeFeedback.EXAMPLE_SAVED,
                    prompt = if (negatives.size == EXAMPLES) TeachingPrompt.TRY_MOVEMENT else state.prompt)
            }
            TeachingPrompt.TRY_MOVEMENT -> {
                val match = matches(path)
                state.copy(hits = state.hits + if (match) 1 else 0, misses = state.misses + if (match) 0 else 1,
                    feedback = if (match) PracticeFeedback.MATCH else PracticeFeedback.NO_MATCH,
                    prompt = TeachingPrompt.TRY_ORDINARY)
            }
            TeachingPrompt.TRY_ORDINARY -> {
                val match = matches(path)
                state.copy(falseMatches = state.falseMatches + if (match) 1 else 0,
                    correctRejections = state.correctRejections + if (match) 0 else 1,
                    feedback = if (match) PracticeFeedback.MATCH else PracticeFeedback.NO_MATCH,
                    prompt = TeachingPrompt.TRY_MOVEMENT)
            }
        }.copy(phase = null)
    }

    private fun matches(path: List<Point3D>): Boolean {
        val nearestPositive = positives.minOf { rmsDistance(it, path) }
        val nearestNegative = negatives.minOf { rmsDistance(it, path) }
        return nearestPositive <= .38 && nearestPositive + .14 < nearestNegative
    }

    private fun resample(samples: List<Sample>): List<Point3D> {
        val first = samples.first()
        val span = samples.last().timeMs - first.timeMs
        var beforeIndex = 0
        return List(9) { index ->
            val time = first.timeMs + span * index / 8
            while (beforeIndex < samples.lastIndex - 1 && samples[beforeIndex + 1].timeMs < time) beforeIndex++
            val before = samples[beforeIndex]
            val after = samples[beforeIndex + 1]
            val fraction = (time - before.timeMs).toFloat() / (after.timeMs - before.timeMs)
            fun normalized(start: Float, end: Float, origin: Float) =
                (start + (end - start) * fraction - origin) / first.width
            Point3D(normalized(before.center.x, after.center.x, first.center.x),
                normalized(before.center.y, after.center.y, first.center.y),
                normalized(before.center.z, after.center.z, first.center.z))
        }
    }

    private fun rmsDistance(first: List<Point3D>, second: List<Point3D>): Double =
        sqrt(first.indices.sumOf { index ->
            val distance = first[index].distanceTo(second[index]).toDouble()
            distance * distance
        } / first.size)

    private companion object {
        const val EXAMPLES = 3
        const val COUNTDOWN_MS = 2000L
        const val RECORDING_MS = 1600L
    }
}
