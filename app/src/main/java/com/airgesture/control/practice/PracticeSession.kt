package com.airgesture.control.practice

import com.airgesture.control.VisionResultFreshnessPolicy
import com.airgesture.control.filtering.Point3D
import kotlin.math.abs
import kotlin.math.hypot

internal enum class PracticeTrial { THUMB_INDEX, PALM_TILTS, PERSONAL_MOVEMENT, ISOLATED_TIP }

internal enum class PracticeFeedback {
    SHOW_HAND, AMBIGUOUS, STALE, OPEN, CONTACT, RELEASE, THUMB_INDEX,
    NEUTRAL, TILT, LEFT, RIGHT, ACQUIRE_TIP, ISOLATE_TIP, AIM_TIP, PREVIEW, SELECTED,
    TEACH_READY, COUNTDOWN, RECORDING, EXAMPLE_SAVED, RECORDING_REJECTED, MATCH, NO_MATCH
}

/** Coordinates are used in memory for Practice only. None of these states represent an AirAction. */
internal data class PracticeFrame(
    val timestampMs: Long,
    val observedUptimeMs: Long,
    val ageMs: Long,
    val ownerId: String?,
    val hand: List<Point3D>,
    val aspectRatio: Float,
    val depthScale: Float,
    val imageTip: Point3D? = null,
    val tipCanAcquire: Boolean = false,
    val ambiguous: Boolean = false,
    val accepted: Boolean = true
) {
    fun visible(index: Int): Point3D? = hand.getOrNull(index)?.takeIf(Point3D::isVisible)

    fun palmWidth(): Float? {
        val index = visible(5) ?: return null
        val pinky = visible(17) ?: return null
        return index.distance2DTo(pinky, aspectRatio).takeIf { it.isFinite() && it >= .025f }
    }
}

internal fun Point3D.isVisible() = x in 0f..1f && y in 0f..1f && z.isFinite()

internal data class PracticeState(
    val trial: PracticeTrial,
    val feedback: PracticeFeedback,
    val attempts: Int = 0,
    val lastAttempt: PracticeFeedback? = null,
    val tip: Point3D? = null,
    val anchor: Point3D? = null,
    val teaching: PracticeTeachingState? = null
)

internal class PracticeSession(private val trial: PracticeTrial) {
    private val freshness = VisionResultFreshnessPolicy(FRESH_MS, MAX_GAP_MS)
    private val teaching = PracticeTeaching().takeIf { trial == PracticeTrial.PERSONAL_MOVEMENT }
    var state = PracticeState(trial, when (trial) {
        PracticeTrial.PERSONAL_MOVEMENT -> PracticeFeedback.TEACH_READY
        PracticeTrial.ISOLATED_TIP -> PracticeFeedback.ACQUIRE_TIP
        else -> PracticeFeedback.SHOW_HAND
    }, teaching = teaching?.state)
        private set

    private var ownerId: String? = null
    private var readyForGesture = false
    private var candidateSince: Long? = null
    private var candidateTilt: PracticeFeedback? = null
    private var acquiredTipAt: Long? = null
    private var tipHoldStart: Long? = null
    private var tipHoldPoint: Point3D? = null
    private var previewAt: Long? = null
    private var tipConfirmed = false

    fun observe(frame: PracticeFrame) {
        if (frame.timestampMs < 0L || frame.ageMs < 0L) {
            interrupt(PracticeFeedback.STALE, frame)
            return
        }
        val decision = freshness.evaluate(frame.timestampMs, frame.timestampMs + frame.ageMs)
        if (!frame.accepted || !decision.accepted || frame.ageMs > FRESH_MS) {
            interrupt(PracticeFeedback.STALE, frame)
            return
        }
        if (frame.ambiguous || (frame.ownerId != null && ownerId != null && ownerId != frame.ownerId)) {
            interrupt(PracticeFeedback.AMBIGUOUS, frame)
            return
        }
        if (frame.ownerId != null) ownerId = frame.ownerId
        when (trial) {
            PracticeTrial.THUMB_INDEX -> thumbIndex(frame)
            PracticeTrial.PALM_TILTS -> palmTilt(frame)
            PracticeTrial.PERSONAL_MOVEMENT -> {
                teaching?.observe(frame)
                refreshTeaching()
            }
            PracticeTrial.ISOLATED_TIP -> isolatedTip(frame)
        }
    }

    fun startRecording(nowUptimeMs: Long): Boolean {
        if (teaching?.start(nowUptimeMs) != true) return false
        refreshTeaching()
        return true
    }

    fun tick(nowUptimeMs: Long) {
        teaching?.tick(nowUptimeMs)
        refreshTeaching()
    }

    fun expireEvidence() {
        clearTransientEvidence()
        state = state.copy(feedback = PracticeFeedback.STALE, anchor = null, tip = null)
    }

    private fun refreshTeaching() {
        teaching?.state?.let { state = state.copy(feedback = it.feedback, teaching = it) }
    }

    private fun interrupt(feedback: PracticeFeedback, frame: PracticeFrame) {
        clearTransientEvidence()
        teaching?.missing(frame)
        state = state.copy(feedback = feedback, anchor = null, tip = null, teaching = teaching?.state)
    }

    private fun clearTransientEvidence() {
        ownerId = null
        resetGesture()
        acquiredTipAt = null
        resetTipHold()
    }

    private fun resetGesture() {
        readyForGesture = false
        candidateSince = null
        candidateTilt = null
    }

    private fun thumbIndex(frame: PracticeFrame) {
        val palm = frame.palmWidth()
        val thumb = frame.visible(4)
        val index = frame.visible(8)
        val middle = frame.visible(12)
        if (frame.ownerId == null || palm == null || thumb == null || index == null || middle == null) {
            interrupt(PracticeFeedback.SHOW_HAND, frame)
            return
        }
        fun gap(other: Point3D) = hypot(thumb.distance2DTo(other, frame.aspectRatio),
            (thumb.z - other.z) * frame.depthScale) / palm
        val indexGap = gap(index)
        val middleGap = gap(middle)
        val timestamp = frame.timestampMs
        val heldFor = candidateSince?.let { timestamp - it }
        when {
            !indexGap.isFinite() || !middleGap.isFinite() || middleGap < .30f ->
                interrupt(PracticeFeedback.AMBIGUOUS, frame)
            indexGap >= .39f -> {
                if (heldFor != null && heldFor in CONTACT_HOLD_MS..CONTACT_MAX_MS &&
                    state.feedback == PracticeFeedback.RELEASE) {
                    record(PracticeFeedback.THUMB_INDEX)
                } else state = state.copy(feedback = PracticeFeedback.CONTACT)
                readyForGesture = true
                candidateSince = null
            }
            !readyForGesture -> state = state.copy(feedback = PracticeFeedback.OPEN)
            heldFor != null && heldFor > CONTACT_MAX_MS -> {
                resetGesture()
                state = state.copy(feedback = PracticeFeedback.OPEN)
            }
            indexGap <= .22f -> {
                if (candidateSince == null) candidateSince = timestamp
                state = state.copy(feedback = if (heldFor != null && heldFor >= CONTACT_HOLD_MS)
                    PracticeFeedback.RELEASE else PracticeFeedback.CONTACT)
            }
            state.feedback != PracticeFeedback.RELEASE -> candidateSince = null
        }
    }

    private fun palmTilt(frame: PracticeFrame) {
        val wrist = frame.visible(0)
        val middleBase = frame.visible(9)
        if (frame.ownerId == null || frame.palmWidth() == null || wrist == null || middleBase == null) {
            interrupt(PracticeFeedback.SHOW_HAND, frame)
            return
        }
        val dx = (wrist.x - middleBase.x) * frame.aspectRatio // Mirrored camera preview.
        val dy = wrist.y - middleBase.y
        val length = hypot(dx, dy)
        if (length < .035f || dy < .02f) {
            interrupt(PracticeFeedback.AMBIGUOUS, frame)
            return
        }
        val tilt = dx / length
        val direction = when {
            tilt < -.40f -> PracticeFeedback.LEFT
            tilt > .40f -> PracticeFeedback.RIGHT
            else -> null
        }
        when {
            abs(tilt) <= .16f -> {
                readyForGesture = true
                candidateSince = null
                candidateTilt = null
                state = state.copy(feedback = PracticeFeedback.TILT)
            }
            !readyForGesture -> state = state.copy(feedback = PracticeFeedback.NEUTRAL)
            direction == null -> {
                candidateSince = null
                candidateTilt = null
            }
            direction != candidateTilt -> {
                candidateSince = frame.timestampMs
                candidateTilt = direction
            }
            frame.timestampMs - (candidateSince ?: frame.timestampMs) >= CONTACT_HOLD_MS -> {
                record(direction)
                resetGesture()
            }
        }
    }

    private fun isolatedTip(frame: PracticeFrame) {
        val timestamp = frame.timestampMs
        val handTip = frame.visible(8)?.let { it.copy(x = 1f - it.x) }
        if (frame.tipCanAcquire && frame.ownerId != null && handTip != null) {
            acquiredTipAt = timestamp
            resetTipHold()
            state = state.copy(feedback = PracticeFeedback.ISOLATE_TIP, tip = handTip, anchor = null)
            return
        }
        val tip = frame.imageTip?.takeIf(Point3D::isVisible)
        val acquired = acquiredTipAt
        if (acquired == null || timestamp - acquired > TIP_ACQUISITION_MS || tip == null) {
            interrupt(PracticeFeedback.ACQUIRE_TIP, frame)
            return
        }
        if (tip.distance2DTo(TIP_TARGET) > .15f) {
            resetTipHold()
            state = state.copy(feedback = PracticeFeedback.AIM_TIP, tip = tip, anchor = null)
            return
        }
        val holdPoint = tipHoldPoint
        if (holdPoint == null || tip.distance2DTo(holdPoint) > .035f) {
            resetTipHold()
            tipHoldPoint = tip
            tipHoldStart = timestamp
        }
        val previewStartedAt = previewAt
        when {
            tipConfirmed -> state = state.copy(tip = tip)
            previewStartedAt != null && timestamp - previewStartedAt >= TIP_CONFIRM_MS -> {
                record(PracticeFeedback.SELECTED)
                tipConfirmed = true
                state = state.copy(tip = tip)
            }
            timestamp - (tipHoldStart ?: timestamp) >= TIP_PREVIEW_MS -> {
                if (previewAt == null) previewAt = timestamp
                state = state.copy(feedback = PracticeFeedback.PREVIEW, tip = tip, anchor = tipHoldPoint)
            }
            else -> state = state.copy(feedback = PracticeFeedback.AIM_TIP, tip = tip, anchor = null)
        }
    }

    private fun resetTipHold() {
        tipHoldStart = null
        tipHoldPoint = null
        previewAt = null
        tipConfirmed = false
    }

    private fun record(feedback: PracticeFeedback) {
        state = state.copy(feedback = feedback, lastAttempt = feedback, attempts = state.attempts + 1)
    }

    companion object {
        const val FRESH_MS = VisionResultFreshnessPolicy.DEFAULT_MAX_AGE_MS
        const val MAX_GAP_MS = 350L
        const val TIP_ACQUISITION_MS = 2600L
        val TIP_TARGET = Point3D(.5f, .5f)
        private const val CONTACT_HOLD_MS = 90L
        private const val CONTACT_MAX_MS = 1400L
        private const val TIP_PREVIEW_MS = 350L
        private const val TIP_CONFIRM_MS = 650L
    }
}
