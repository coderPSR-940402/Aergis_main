package com.airgesture.control

import com.airgesture.control.filtering.AdaptiveKalmanFilter
import com.airgesture.control.filtering.KinematicValidator
import com.airgesture.control.filtering.LandmarkSmoother2D
import com.airgesture.control.filtering.Point3D
import com.airgesture.control.filtering.PoseGeometryEvidence
import com.airgesture.control.filtering.PoseGeometryEvidenceEvaluator
import com.airgesture.control.pointer.ClickHysteresisStateMachine
import com.airgesture.control.pointer.SwipeDirection
import com.airgesture.control.pointer.SwipeGestureEngine

data class ProcessedGestureResult(
    val smoothedX: Float,
    val smoothedY: Float,
    val isClickEngaged: Boolean,
    val detectedSwipe: SwipeDirection,
    val normalizedDistance: Float,
    val poseEvidence: PoseGeometryEvidence,
    val isPinchApproaching: Boolean = false,
    val isPinchPressed: Boolean = false
)

class GestureInterpreter(
    private val mappings: ActionMappingStore? = null,
    private val smoother: LandmarkSmoother2D = LandmarkSmoother2D(),
    private val validator: KinematicValidator = KinematicValidator(),
    private val clickStateMachine: ClickHysteresisStateMachine = ClickHysteresisStateMachine(),
    private val swipeEngine: SwipeGestureEngine = SwipeGestureEngine(),
    private val pointerFilter: AdaptiveKalmanFilter = AdaptiveKalmanFilter(),
    private val poseEvidenceEvaluator: PoseGeometryEvidenceEvaluator = PoseGeometryEvidenceEvaluator()
) {
    private var lastStablePointer: Point3D? = null
    // A confirmation is a one-shot event. Keep it briefly if the actual visible
    // pointer hotspot was not dispatchable in the confirmation frame.
    private var pendingTapAt: Long? = null
    private var pickupQualified = false
    private var verifiedHoldAt: Long? = null
    private var lastEvidenceAt: Long? = null

    internal fun contactTrace() = clickStateMachine.contactTrace()
        .put("pendingLimitMs", PENDING_TAP_MAX_MS)
        .put("pending", hasPendingTap)

    internal val cancelledApproach get() = clickStateMachine.suppressBand
    internal val contactRejection: String? get() = clickStateMachine.contactRejection
    val hasPendingTap: Boolean get() = pendingTapAt != null

    /** A confirmed contact is a one-shot tap even if it is released before the overlay catches up.
     * Never create a tap from release: only a prior observed and confirmed contact can be pending.
     * The engine independently requires the same visible frozen hotspot and live action authority.
     */
    fun takePendingTap(timestampMs: Long, targetDispatchable: Boolean): Boolean {
        val confirmedAt = pendingTapAt ?: return false
        if (timestampMs < confirmedAt || timestampMs - confirmedAt > PENDING_TAP_MAX_MS) {
            pendingTapAt = null
            return false
        }
        if (!targetDispatchable) return false
        pendingTapAt = null
        return true
    }

    internal fun takePointerAction(timestampMs: Long, targetReady: Boolean, holdToDrag: Boolean): AirAction {
        val confirmedAt = pendingTapAt ?: return AirAction.NONE
        if (timestampMs - confirmedAt > PENDING_TAP_MAX_MS) {
            // processFrame admitted one decisive sample. Never queue it while
            // waiting for the overlay, or allow a second delivery attempt.
            pendingTapAt = null
            if (!holdToDrag || !targetReady || timestampMs != lastEvidenceAt) return AirAction.NONE
            return if (clickStateMachine.dragReady) AirAction.POINTER_DRAG else AirAction.TAP
        }
        verifiedHoldAt = timestampMs.takeIf {
            holdToDrag && targetReady && it == lastEvidenceAt && it > confirmedAt &&
                clickStateMachine.awaitingHoldDecision(confirmedAt)
        }
        // Once a hold qualifies, losing the hotspot must never convert it to a click.
        if (holdToDrag && clickStateMachine.dragReady) pickupQualified = true
        val action = when {
            pickupQualified && (!holdToDrag || !clickStateMachine.dragReady) -> {
                pendingTapAt = null
                return AirAction.NONE
            }
            !holdToDrag -> AirAction.TAP
            clickStateMachine.dragReady -> AirAction.POINTER_DRAG
            clickStateMachine.isPointerLocked -> return AirAction.NONE
            else -> AirAction.TAP
        }
        return if (takePendingTap(timestampMs, targetReady)) action else AirAction.NONE
    }

    fun interpret(signal: GestureSignal): GestureDecision {
        val gesture = RegisteredGesture.fromSignal(signal.name)
            ?: return GestureDecision(AirAction.NONE, signal.score)
        return GestureDecision(mappings?.mapping(gesture) ?: gesture.defaultAction, signal.score)
    }

    fun processFrame(landmarks: List<Point3D>, timestampMs: Long, actionsAllowed: Boolean = true,
        aspectRatio: Float = 1f, depthScale: Float = aspectRatio, allowIndexRefit: Boolean = false,
        anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): ProcessedGestureResult? {
        if (landmarks.size <= KinematicValidator.INDEX_TIP) {
            resetActions()
            return null
        }
        // A duplicate, regressing, or discontinuous camera timestamp cannot carry a
        // confirmed tap forward into a new inference sequence.
        val previousEvidence = lastEvidenceAt
        val priorHold = verifiedHoldAt
        verifiedHoldAt = null
        if (timestampMs < 0L || (previousEvidence != null &&
                (timestampMs <= previousEvidence || timestampMs - previousEvidence > 350L)))
            resetActions()
        lastEvidenceAt = timestampMs
        val poseEvidence = poseEvidenceEvaluator.evaluatePointer(landmarks, aspectRatio, requireIndexTip = anchor == PointerAnchor.INDEX_FINGERTIP && !allowIndexRefit,
            indexMiddle = anchor == PointerAnchor.PALM_CENTER)
        val position = anchor.position(landmarks) ?: run {
            resetActions()
            return null
        }
        val tipInFrame = position.x in 0f..1f && position.y in 0f..1f
        val refitting = anchor == PointerAnchor.INDEX_FINGERTIP && allowIndexRefit && !tipInFrame
        // The selected anchor drives motion; contact still has an independent geometry check.
        // Finite off-frame refits are invalid measurements too. Reject them before
        // either filter learns a bad position/velocity and moves the next valid tip.
        if (!tipInFrame && (!refitting || lastStablePointer == null)) {
            resetActions()
            return null
        }
        val stabilized = if (refitting && lastStablePointer != null) lastStablePointer!! else {
            val smoothedPoint = smoother.filter(position.x, position.y, timestampMs)
            pointerFilter.filter(smoothedPoint.x, smoothedPoint.y, timestampMs).also { lastStablePointer = it }
        }
        val dNorm = validator.calculateNormalizedFingerDistance(landmarks, aspectRatio, anchor.contactTip).coerceIn(0f, 1.5f)
        if (!poseEvidence.accepted || !actionsAllowed) {
            // Rejected geometry or blocked actions must not carry dwell/swipe history forward.
            clickStateMachine.reset()
            pendingTapAt = null
            swipeEngine.reset()
            return ProcessedGestureResult(
                stabilized.x,
                stabilized.y,
                false,
                SwipeDirection.NONE,
                dNorm.takeIf { it.isFinite() } ?: 1.5f,
                poseEvidence
            )
        }
        val depthSeparation = validator.calculateNormalizedFingerDepthDistance(landmarks, aspectRatio, depthScale, anchor.contactTip)
        val clickState = clickStateMachine.processFrame(anchor.contactSignal(dNorm), timestampMs, depthSeparation)
        if (!dNorm.isFinite() || !depthSeparation.isFinite()) {
            // Invalid contact resets the detector. That reset is never an opening.
            pendingTapAt = null
        } else if (clickState) {
            pendingTapAt = timestampMs
            pickupQualified = false
        } else if (pendingTapAt?.let { timestampMs < it || timestampMs - it > PENDING_TAP_MAX_MS } == true) {
            // An interval can straddle both the 125 ms hold threshold and the
            // 250 ms expiry. Only a fresh release or a proven hold may resolve it.
            if (priorHold == null || !clickStateMachine.resolvesHoldAfter(priorHold))
                pendingTapAt = null
        }
        val approaching = clickStateMachine.isPointerLocked
        val pressed = clickStateMachine.getCurrentState() == ClickHysteresisStateMachine.State.CLICKED
        val swipeState = if (approaching) {
            swipeEngine.reset()
            SwipeDirection.NONE
        } else swipeEngine.processFrame(Point3D(stabilized.x, stabilized.y, position.z), timestampMs)
        return ProcessedGestureResult(stabilized.x, stabilized.y, clickState, swipeState, dNorm,
            poseEvidence, approaching, pressed)
    }

    fun reset() {
        lastStablePointer = null
        smoother.reset()
        resetActions()
        pointerFilter.reset()
    }

    fun resetActions() {
        clickStateMachine.reset()
        pendingTapAt = null
        verifiedHoldAt = null
        lastEvidenceAt = null
        swipeEngine.reset()
    }

    companion object {
        internal const val PENDING_TAP_MAX_MS = 250L
    }
}
