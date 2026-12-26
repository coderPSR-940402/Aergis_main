package com.airgesture.control.pointer

import kotlin.math.hypot

/** Thumb-middle contact. Tracking must observe separation before accepting a click. */
class ClickHysteresisStateMachine(
    private val engageThreshold: Float = 0.18f,
    private val releaseThreshold: Float = 0.32f,
    private val confirmationMs: Long = 40L,
    private val refractoryPeriodMs: Long = 110L
) {
    enum class State { IDLE, ENGAGING, CLICKED, REFRACTORY }

    private var currentState = State.IDLE
    private var observedOpen = false
    private var contactSince: Long? = null
    private var approachSince: Long? = null
    internal var suppressBand = false
        private set
    internal var contactRejection: String? = null
        private set
    private var contactSampleIntervalMs = 0L
    private var lastClickAt: Long? = null
    private var lastTimestampMs: Long? = null

    private var heldSince: Long? = null
    internal val dragReady: Boolean
        get() = heldSince?.let { lastTimestampMs!! - it >= DRAG_HOLD_MS } == true

    // Only the original, uninterrupted contact can bridge a slow decision frame.
    internal fun awaitingHoldDecision(confirmedAt: Long): Boolean =
        heldSince == confirmedAt && !dragReady

    internal fun resolvesHoldAfter(previousMs: Long): Boolean {
        val now = lastTimestampMs ?: return false
        return now - previousMs in 1L..MAX_HOLD_SAMPLE_MS && (observedOpen || dragReady)
    }

    val isPointerLocked: Boolean
        get() = currentState == State.ENGAGING || currentState == State.CLICKED

    fun processFrame(dNorm: Float, timestampMs: Long, depthSeparation: Float = 0f): Boolean {
        contactRejection = null
        val previous = lastTimestampMs
        if (!dNorm.isFinite() || dNorm < 0f || !depthSeparation.isFinite() || depthSeparation < 0f || timestampMs < 0L ||
            (previous != null && (timestampMs <= previous || timestampMs - previous > MAX_GAP_MS))) {
            reset()
            return false
        }
        lastTimestampMs = timestampMs
        val coolingDown = lastClickAt?.let { timestampMs - it < refractoryPeriodMs } ?: false

        if (dNorm >= releaseThreshold) {
            heldSince = null
            // Release is evidence for the next occurrence, never an output command.
            observedOpen = true
            clearCandidate()
            currentState = if (coolingDown) State.REFRACTORY else State.IDLE
            return false
        }
        val spatialDistance = hypot(dNorm, depthSeparation)
        if (currentState == State.CLICKED) {
            // CLICKED stays latched through refits to prevent duplicate taps. Only
            // uninterrupted positive contact evidence can authorize a pickup.
            heldSince = when {
                dNorm >= engageThreshold || spatialDistance >= releaseThreshold -> null
                previous == null || timestampMs - previous > MAX_HOLD_SAMPLE_MS -> timestampMs
                else -> heldSince ?: timestampMs
            }
            return false
        }
        if (!observedOpen || coolingDown) return false

        // Projection can hide separation when the hand tilts. Use the existing
        // clearly-open boundary to veto spatially separated contact, tolerating the
        // smaller inferred-z discrepancies seen at visible contact. A depth refit
        // never rearms a consumed click or supplies projected opening evidence.
        if (spatialDistance >= releaseThreshold) {
            currentState = State.IDLE
            clearCandidate()
            contactRejection = "DEPTH_SEPARATION"
            return false
        }

        // Bound the pointer freeze from the first approach, even when no sample
        // crosses engage. The deadline is checked on the first available frame.
        if (approachSince?.let { timestampMs - it >= APPROACH_LIMIT_MS } == true) {
            clearCandidate()
            currentState = State.IDLE
            suppressBand = true
            contactRejection = "AMBIGUOUS_ENGAGEMENT_TIMEOUT"
            return false
        }
        // A continuing band cannot relock. A real crossing after cancellation
        // begins fresh evidence, preserving slow approaches in recorded replays.
        if (suppressBand && dNorm >= engageThreshold) return false
        suppressBand = false
        if (approachSince == null) approachSince = timestampMs
        currentState = State.ENGAGING
        if (dNorm >= engageThreshold) return false
        val start = contactSince ?: timestampMs.also {
            contactSince = it
            contactSampleIntervalMs = previous?.let { prior -> timestampMs - prior } ?: 0L
        }
        // At slow cadence a contact may occupy one frame: accept the already observed
        // open-to-contact transition now. High-rate one-frame glitches still need
        // short internal evidence; there is no user-facing hold command or release tap.
        if (contactSampleIntervalMs < 80L && timestampMs - start < confirmationMs) return false

        clearCandidate()
        currentState = State.CLICKED
        observedOpen = false
        heldSince = timestampMs
        lastClickAt = timestampMs
        return true
    }

    // Only constructed while recording. Report the actual configured gates,
    // independently of the interpreter's post-confirmation dispatch budget.
    internal fun contactTrace() = org.json.JSONObject()
        .put("state", currentState.name)
        .put("rejection", contactRejection ?: org.json.JSONObject.NULL)
        .put("waitingForCrossing", suppressBand)
        .put("engage", engageThreshold.toDouble())
        .put("release", releaseThreshold.toDouble())
        .put("confirmationMs", confirmationMs)
        .put("approachLimitMs", APPROACH_LIMIT_MS)
        .put("refractoryMs", refractoryPeriodMs)
        .put("holdMs", DRAG_HOLD_MS)

    fun getCurrentState(): State = currentState

    private fun clearCandidate() {
        approachSince = null
        suppressBand = false
        contactSince = null
        contactSampleIntervalMs = 0L
    }

    fun reset() {
        currentState = State.IDLE
        observedOpen = false
        clearCandidate()
        contactRejection = null
        heldSince = null
        lastClickAt = null
        lastTimestampMs = null
    }

    private companion object {
        // Half the pending action budget leaves room for camera frame quantization.
        const val DRAG_HOLD_MS = 125L
        const val MAX_HOLD_SAMPLE_MS = 200L
        const val MAX_GAP_MS = 350L
        // The recorded interruption spans 233 ms of sensor time (two band samples).
        const val APPROACH_LIMIT_MS = 250L
    }
}
