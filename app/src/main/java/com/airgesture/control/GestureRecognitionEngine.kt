package com.airgesture.control

import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import android.util.Log
import com.airgesture.control.filtering.KinematicValidator
import com.airgesture.control.filtering.Point3D
import com.airgesture.control.filtering.PoseGeometryEvidenceEvaluator
import com.airgesture.control.gaze.GazeAimAssist
import com.airgesture.control.gaze.GazeDisplay
import com.airgesture.control.gaze.GazeLab
import com.airgesture.control.practice.PracticeRuntime
import com.airgesture.control.practice.PracticeVision
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer.GestureRecognizerOptions
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

/** On-device MediaPipe gesture and hand-landmark inference. */
class GestureRecognitionEngine(private val context: Context) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val mappings = ActionMappingStore(context)
    private val calibrationStore = PointerCalibrationStore(context)
    private val pointerMapper = LivePointerMapper {
        calibrationStore.activeProfile(
            AirRuntime.handPreference,
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
            AirRuntime.pointerAnchor
        )
    }
    private val gazeAimAssist = GazeAimAssist(uncertaintyAware = true)
    @Volatile internal var gazeDisplay: GazeDisplay? = null
    @Volatile internal var gazeCaptureId: Long? = null
    private var gazeInputEpoch: Long? = null
    private val fingertipPatch = FingertipPatchTracker()
    private var practiceVision: PracticeVision? = null
    private val palmTipFallback = PalmRelativeTipFallback()
    private var patchEpoch = -1L
    private var reacquireFrom: PointerCoordinateMapper.Point? = null
    private var currentPixels: RgbaFrameData? = null
    private var publishingFrame: CapturedCameraFrame? = null
    private var pointerAgeMs = -1L

    // Sample the runtime coordinate publication itself. Visibility-only holds and
    // no-hand results have no new coordinate, and dispatch/rendering happen later.
    private fun publishCoordinate(x: Float, y: Float, tracking: Boolean) {
        AirRuntime.setPointerState(x, y, tracking)
        val frame = publishingFrame ?: return
        pointerAgeMs = CameraClock.ageMs(timeSource ?: return, frame.timestampNs,
            frame.receivedUptimeMs, SystemClock.uptimeMillis(), SystemClock.elapsedRealtime())
    }

    private val pointerVisibility = PointerVisibilityGrace()
    private var lastAppliedCalibration: PointerCalibrationProfile? = null
    private var lastCalibrationContext: Triple<ControlHandPreference, Boolean, PointerAnchor>? = null
    private val interpreter = GestureInterpreter(mappings)
    // A delayed confirmed tap belongs to the frozen screen-space contact location,
    // not the cursor position on the subsequent release or reacquisition frame.
    private var pinchDragRequested = false
    private var pendingTapTarget: PointerCoordinateMapper.Point? = null
    private var pendingTapContact: PointerTapContactEvidence? = null
    private val pinchPointer = PointerPinchController()
    private val selectionPinch = com.airgesture.control.pointer.ClickHysteresisStateMachine()
    private val pinchValidator = KinematicValidator()
    private var lastPointerActionEpoch: Long? = null
    private val poseEvidenceEvaluator = PoseGeometryEvidenceEvaluator()
    private var recognizer: GestureRecognizer? = null
    private var recognizerDelegate = "UNAVAILABLE"
    private var handLandmarker: HandLandmarker? = null
    private var handLandmarkerDelegate = "UNAVAILABLE"
    private var handModelBuffer: ByteBuffer? = null
    private var handLandmarkerUnavailable = false
    private var activeDelegate = "UNAVAILABLE"
    private val lineageComparison = PointerLineageComparison()
    private var lastPointerOwnerId: String? = null
    private var diagnosticOwnerId: String? = null
    private var diagnosticFrameGapMs: Long? = null
    private var lastPointerHandedness: String? = null
    private var lastFilterMode = PointerFilterMode.CURRENT
    private var lastPointerAt = 0L
    private var lastPointerObservedAt = 0L
    private var lastFrameRotationDegrees: Int? = null
    private var frameAspectRatio = 1f
    private var lastFrameAspectRatio: Float? = null
    private val handOwnership = HandOwnershipTracker()
    private val directMotion = DirectMotionController()
    private val staticConfirmation = StaticPoseConfirmation()
    private val gestureTransaction = GestureTransactionStateMachine()
    private val supplementalGestures = SupplementalGestureDetector()
    private var supplementalAnchor: PointerCoordinateMapper.Point? = null
    // Camera age remains bounded for every pointer sample. Classifier commands use the
    // stricter age limit; deliberate pointer pinches follow the displayed pointer stream.
    private val freshnessPolicy = VisionResultFreshnessPolicy(POINTER_MAX_AGE_MS, POINTER_MAX_GAP_MS)
    private var timeSource: FrameTimeSource? = null
    private var sensorTimeline: Boolean? = null
    @Volatile internal var cameraTimestampsRealtime = false
    @Volatile internal var expectedCameraRotationDegrees: Int? = null
    private var lastSubmittedTimestampMs = Long.MIN_VALUE
    private var lastPipelineAgeMs = -1L
    private val delegateRecovery = VisionDelegateRecovery()
    private var recognizerFailureCount = 0
    private var nextRecognizerRetryAt = 0L
    private var diagnosticTrace: org.json.JSONObject? = null

    // Reusable buffers to avoid heap allocations per frame
    private val reusablePointsList = ArrayList<Point3D>(21)
    private val handednessList = ArrayList<String>(2)

    init {
        AirRuntime.visionReady = false
        AirRuntime.visionError = null
        AirRuntime.resetVisionTelemetry()
        PipelineMetrics.shared.reset()
    }

    private fun nowIn(source: FrameTimeSource): Long = when (source) {
        FrameTimeSource.CAMERA_ELAPSED_REALTIME -> SystemClock.elapsedRealtime()
        FrameTimeSource.CAMERA_UPTIME, FrameTimeSource.ANALYZER_UPTIME -> SystemClock.uptimeMillis()
    }

    private fun useLandmarksOnly(): Boolean = HandInferencePolicy.landmarksOnly(
        AirRuntime.gesturesEnabled, AirRuntime.controlMode,
        // A consumed custom occurrence still needs actual classifier None evidence to rearm.
        classifierRequired = gestureTransaction.currentState() != GestureTransactionStateMachine.State.NEUTRAL ||
            RegisteredGesture.entries.any { !it.isLandmarkPose && mappings.mapping(it) != AirAction.NONE })

    // VIDEO calls are serialized. Options are immutable and usually unchanged for a session.
    private var optionsRotation: Int? = null
    private var cachedOptions: ImageProcessingOptions? = null

    private fun optionsForRotation(rotation: Int): ImageProcessingOptions {
        cachedOptions?.let { if (rotation == optionsRotation) return it }
        return ImageProcessingOptions.builder().setRotationDegrees(rotation).build().also {
            cachedOptions = it
            optionsRotation = rotation
        }
    }

    internal fun analyze(frame: CapturedCameraFrame) {
        if (closed.get()) return
        if (frame.inputEpoch != AirRuntime.state.value.inputEpoch) {
            recordFrameAdmissionRejection(FrameAdmissionPolicy.Rejection.SOURCE_CONTEXT_CHANGED)
            return
        }
        var diagnosticImage: RgbaFrameData? = null
        val diagnosticStartedAt = SystemClock.uptimeMillis()
        var diagnosticResult: GestureRecognizerResult? = null
        var diagnosticError: String? = null
        var measuredInferenceMs = -1L
        var handOnlyInference = false
        diagnosticTrace = if (TestingTools.needsFrames(diagnosticStartedAt)) org.json.JSONObject() else null
        diagnosticTrace?.put("inputEpoch",frame.inputEpoch)
        lastPipelineAgeMs = -1L
        try {
            val metrics = PipelineMetrics.shared
            val analysisStartUptime = SystemClock.uptimeMillis()
            // One clock domain for the whole pipeline: the camera frame's own timestamp. Detected once
            // per session so frame age, inter-frame gaps and every filter dt describe physical time.
            val cameraNs = frame.timestampNs
            if ((cameraTimestampsRealtime || sensorTimeline == true) && cameraNs <= 0L) {
                metrics.recordOutOfOrderSkip()
                return
            }
            val useSensorTimeline = sensorTimeline ?: (cameraNs > 0L).also { sensorTimeline = it }
            val source = timeSource ?: CameraClock.detect(cameraNs, frame.receivedUptimeMs,
                frame.receivedElapsedMs, cameraTimestampsRealtime).also { timeSource = it }
            // Never change sample-clock origin mid-session after a missing timestamp.
            val timestamp = if (useSensorTimeline) CameraClock.sampleTimestampMs(cameraNs, frame.receivedUptimeMs)
                else frame.receivedUptimeMs
            fun frameAge() = CameraClock.ageMs(source, cameraNs, frame.receivedUptimeMs,
                SystemClock.uptimeMillis(), SystemClock.elapsedRealtime())
            val frameAgeAtStart = frameAge().coerceAtLeast(0L)
            val sensorDeliveryMs = CameraClock.deliveryMs(source, cameraNs, frame.receivedElapsedMs)
            val workerQueueMs = analysisStartUptime - frame.receivedUptimeMs
            fun sourceContextChanged(state: AirRuntimeState): Boolean =
                frame.inputEpoch != state.inputEpoch ||
                    CameraClock.exposedBefore(source, cameraNs, state.inputEpochStartedElapsedNs) ||
                    expectedCameraRotationDegrees?.let { frame.rotationDegrees != it } == true
            // MediaPipe VIDEO mode needs strictly increasing timestamps; never submit older work.
            if (timestamp <= lastSubmittedTimestampMs) {
                metrics.recordOutOfOrderSkip()
                return
            }
            fun discardUnusableExposure(): Boolean {
                val age = frameAge()
                val state = AirRuntime.state.value
                val rejection = if (sourceContextChanged(state))
                    FrameAdmissionPolicy.Rejection.SOURCE_CONTEXT_CHANGED
                else FrameAdmissionPolicy.rejection(frame.inputEpoch, state.inputEpoch, age,
                    state.pointerEnabled, state.controlMode) ?: return false
                // Source changes already revoked authority. Do not invalidate the new
                // source again and starve the next waiting exposure. Age/clock failures
                // retain the existing tracking-gap cancellation behavior.
                if (rejection != FrameAdmissionPolicy.Rejection.SOURCE_CONTEXT_CHANGED) {
                    synchronized(this) { if (!closed.get()) handlePointerGap(nowIn(source),
                        PointerTrackingPolicy.isActive(AirRuntime.pointerEnabled, AirRuntime.controlMode,
                            AirRuntime.state.value.foregroundContext.safety), true, rejection.name, PointerFeedback.VISION_REJECTED) }
                    val freshness = freshnessPolicy.evaluate(timestamp, timestamp + age)
                    AirRuntime.recordVisionResult(if (freshness.accepted &&
                        rejection == FrameAdmissionPolicy.Rejection.STALE_BEFORE_INFERENCE)
                        freshness.copy(accepted = false, reason = VisionResultFreshnessPolicy.RejectionReason.STALE_RESULT,
                            requiresRecovery = true) else freshness)
                }
                lastSubmittedTimestampMs = timestamp
                recordFrameAdmissionRejection(rejection, timestamp, age)
                return true
            }
            if (discardUnusableExposure()) return
            val landmarksOnly = useLandmarksOnly()
            ensureRecognizer(analysisStartUptime, landmarksOnly)
            val currentLandmarker = if (landmarksOnly && !handLandmarkerUnavailable) handLandmarker else null
            val currentRecognizer = if (currentLandmarker == null) recognizer else null
            if (currentLandmarker == null && currentRecognizer == null) return
            activeDelegate = if (currentLandmarker != null) handLandmarkerDelegate else recognizerDelegate
            handOnlyInference = currentLandmarker != null
            diagnosticTrace?.put("inferenceMode", if (currentLandmarker != null) "LANDMARKS_ONLY" else "GESTURE_RECOGNIZER")
            // Model creation can use the remaining age budget. Avoid converting stale YUV.
            if (closed.get() || discardUnusableExposure()) return
            lastSubmittedTimestampMs = timestamp
            val preStart = SystemClock.uptimeMillis()
            val image = frame.data
            val pixelsReady = SystemClock.uptimeMillis()
            diagnosticImage = image
            val mpImage = frame.createImage()
            val preEnd = SystemClock.uptimeMillis()
            try {
                val imageProcessingOptions = optionsForRotation(image.rotationDegrees)
                // Lazy GPU/model initialization and conversion can outlive the
                // exposure's remaining budget. Skip this native call and drain the
                // latest waiting frame; never reset its timestamp to make it fresh.
                if (discardUnusableExposure() || closed.get()) return
                val inferenceStart = SystemClock.uptimeMillis()
                val result = delegateRecovery.infer(onGpu = activeDelegate == Delegate.GPU.name) {
                    if (currentLandmarker != null) LandmarkOnlyGestureResult(
                        currentLandmarker.detectForVideo(mpImage, imageProcessingOptions, timestamp))
                    else currentRecognizer!!.recognizeForVideo(mpImage, imageProcessingOptions, timestamp)
                }
                val inferenceEnd = SystemClock.uptimeMillis()
                val inferenceMs = inferenceEnd - inferenceStart
                measuredInferenceMs = inferenceMs
                if (closed.get()) return
                if (sourceContextChanged(AirRuntime.state.value)) {
                    recordFrameAdmissionRejection(FrameAdmissionPolicy.Rejection.SOURCE_CONTEXT_CHANGED, timestamp, frameAge())
                    return
                }
                if (currentLandmarker != null && !useLandmarksOnly()) {
                    // Commands were enabled during inference. Do not publish missing
                    // classifier evidence into the new authority epoch.
                    synchronized(this) { if (!closed.get()) resetTrackingState() }
                    return
                }
                diagnosticResult = result
                frameAspectRatio = CameraCoordinateTransform.uprightAspectRatio(image.width, image.height, image.rotationDegrees)
                pointerAgeMs = -1L
                currentPixels = image
                diagnosticOwnerId = null
                diagnosticFrameGapMs = null
                val captureElapsedNs = cameraNs.takeIf { source == FrameTimeSource.CAMERA_ELAPSED_REALTIME }
                AirAccessibilityService.instance?.setScanExposureClock(captureElapsedNs != null)
                try {
                    val sampleElapsedMs = captureElapsedNs?.div(1_000_000L) ?: frame.receivedElapsedMs
                    publishingFrame = frame
                    publishWithAge(result, timestamp, nowIn(source), image.rotationDegrees, frameAge(),
                        frame.inputEpoch, captureElapsedNs, sampleElapsedMs)
                }
                finally { currentPixels = null; publishingFrame = null }
                // End the publication timer before optional gaze and diagnostic work.
                val publishEnd = SystemClock.uptimeMillis()
                val decisionAge = frameAge()
                lastPipelineAgeMs = decisionAge.coerceAtLeast(0L)
                val gazeState = AirRuntime.state.value
                val gazeCapture = gazeCaptureId
                if (!closed.get() && gazeCapture != null && frame.inputEpoch == gazeState.inputEpoch) {
                    val display = gazeDisplay
                    val live = if (display != null && GazeLab.settings.value.enabled &&
                        gazeState.pointerEnabled && gazeState.controlMode == ControlMode.ARMED &&
                        gazeState.foregroundContext.safety == ForegroundSafety.SAFE) {
                        GazeLab.LiveContext(display, frame.inputEpoch, gazeState.actionEpoch)
                    } else null
                    GazeLab.offer(gazeCapture, context, image, timestamp, frameAge(), live, gazeState.pointerTracking)
                }
                metrics.recordFrame(publishEnd, frameAgeAtStart, preEnd - preStart,
                    inferenceMs, publishEnd - inferenceEnd, pointerAgeMs)
                if (AergisDevLoop.isObservingFrames()) runCatching {
                    val observed = AirRuntime.state.value
                    AergisDevLoop.sampleFrame(LiveDiagnosticSample(publishEnd, System.currentTimeMillis(),
                        frameId = timestamp, sessionEpoch = observed.actionEpoch, inputEpoch = frame.inputEpoch,
                        handId = diagnosticOwnerId, pointerX = observed.pointer.x, pointerY = observed.pointer.y,
                        gesture = observed.lastGesture, contactState = observed.pointerInteraction.name,
                        cameraAgeMs = lastPipelineAgeMs, analyzedFrameGapMs = diagnosticFrameGapMs,
                        inferenceMs = inferenceMs, sensorDeliveryMs = sensorDeliveryMs,
                        workerQueueMs = workerQueueMs),
                        observed.rawPointer.x, observed.rawPointer.y, observed.rawPointer.tracking)
                }
                diagnosticTrace?.put("frameId", timestamp)?.put("timing", org.json.JSONObject()
                    .put("timeSource", source.name).put("frameAgeAtStartMs", frameAgeAtStart)
                    .put("captureToAnalysisMs", workerQueueMs)
                    .put("analyzerExecutorQueueMs", frame.analyzerQueueMs)
                    .put("analyzerGapMs", frame.analyzerGapMs)
                    .put("captureCopyAndReleaseMs", frame.handoffUptimeMs?.minus(frame.receivedUptimeMs))
                    .put("inferenceQueueMs", frame.handoffUptimeMs?.let { analysisStartUptime - it })
                    .put("copyFailuresTotal", frame.copyFailures)
                    .put("latestReplacementsBeforeOffer", frame.replacementsBeforeOffer)
                    // CameraX native YUV conversion for RGBA delivery is upstream of the
                    // analyzer. This only times lazy pixel preparation in our worker.
                    .put("workerPixelPreparationMs", pixelsReady - preStart)
                    .put("mpImageBuildMs", preEnd - pixelsReady)
                    .put("decisionMs", publishEnd - inferenceEnd)
                    .put("ageAtDecisionMs", decisionAge)
                    .put("sensorDeliveryMs", sensorDeliveryMs ?: org.json.JSONObject.NULL)
                    .put("workerQueueMs", workerQueueMs)
                    .put("preprocessMs", preEnd - preStart).put("inferenceMs", inferenceMs)
                    .put("publishMs", publishEnd - inferenceEnd).put("frameToPointerMs",
                        if (pointerAgeMs >= 0L) pointerAgeMs else org.json.JSONObject.NULL))
            } finally {
                mpImage.close()
            }
        } catch (t: Throwable) {
            diagnosticError = t.message ?: t.javaClass.simpleName
            Log.e(TAG, "Gesture recognition failed for frame", t)
            runCatching { recognizer?.close() }
            recognizer = null
            runCatching { handLandmarker?.close() }
            handLandmarker = null
            handModelBuffer = null
            if (handOnlyInference) handLandmarkerUnavailable = true
            recognizerFailureCount = (recognizerFailureCount + 1).coerceAtMost(MAX_RETRY_FAILURES)
            nextRecognizerRetryAt = SystemClock.uptimeMillis() +
                VisionRetryPolicy.delayForFailure(recognizerFailureCount)
            synchronized(this) {
                if (!closed.get()) {
                    AirRuntime.visionError = diagnosticError
                    AirRuntime.visionReady = false
                    AirRuntime.revokeVisionAuthority()
                    resetTrackingState()
                }
            }
        } finally {
            synchronized(this) {
                val image = diagnosticImage
                if (!closed.get() && image != null && TestingTools.needsFrames(diagnosticStartedAt)) runCatching {
                    TestingTools.onFrame(context, image, diagnosticResult, diagnosticStartedAt,
                        measuredInferenceMs, diagnosticTrace, diagnosticError,
                        lastPipelineAgeMs)
                }.onFailure { Log.w(TAG, "Testing frame capture failed", it) }
            }
            diagnosticTrace = null
        }
    }

    private fun recordFrameAdmissionRejection(reason: FrameAdmissionPolicy.Rejection,
        timestamp: Long? = null, ageMs: Long? = null) {
        AirAccessibilityService.instance?.revokeScanHand()
        PipelineMetrics.shared.recordRejection(reason.name)
        diagnosticTrace?.put("frameAdmissionRejection",reason.name)
        TestingTools.event("frame_skipped", org.json.JSONObject().put("reason", reason.name)
            .put("resultTimestampMs", timestamp ?: org.json.JSONObject.NULL)
            .put("ageMs", ageMs ?: org.json.JSONObject.NULL))
    }

    private fun ensureRecognizer(now: Long, landmarksOnly: Boolean = false) {
        if (closed.get() || now < nextRecognizerRetryAt) return
        if (landmarksOnly && !handLandmarkerUnavailable && handLandmarker == null) {
            runCatching { handLandmarker = createHandLandmarker() }.onFailure {
                handLandmarkerUnavailable = true
                handModelBuffer = null
                Log.w(TAG, "Optional hand-only path unavailable; preserving full recognizer", it)
            }
        }
        if ((!landmarksOnly || handLandmarker == null) && recognizer == null) {
            recognizer = createRecognizerWithGpuFallback()
            recognizerDelegate = activeDelegate
        }
        recognizerFailureCount = 0
        nextRecognizerRetryAt = 0L
        synchronized(this) {
            if (!closed.get()) {
                markVisionReady()
            }
        }
    }

    // Avoid copying the full runtime state at model selection and again after every result.
    private fun markVisionReady() {
        if (AirRuntime.visionError != null) AirRuntime.visionError = null
        if (!AirRuntime.visionReady) AirRuntime.visionReady = true
    }

    private fun createHandLandmarker(): HandLandmarker {
        val model = handModelBuffer ?: HandModelBundle.extract(context.assets.open(MODEL_ASSET)).also { handModelBuffer = it }
        fun create(delegate: Delegate): HandLandmarker {
            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(model.duplicate().apply { rewind() })
                    .setDelegate(delegate).build())
                .setRunningMode(RunningMode.VIDEO).setNumHands(MAX_HANDS)
                .setMinHandDetectionConfidence(.45f).setMinHandPresenceConfidence(.4f)
                .setMinTrackingConfidence(.4f).build()
            return HandLandmarker.createFromOptions(context, options).also { handLandmarkerDelegate = delegate.name }
        }
        if (!delegateRecovery.preferGpu) return create(Delegate.CPU)
        return runCatching { create(Delegate.GPU) }.getOrElse { create(Delegate.CPU) }
    }

    private fun createRecognizerWithGpuFallback(): GestureRecognizer {
        if (!delegateRecovery.preferGpu) return createRecognizer(Delegate.CPU)
        return runCatching { createRecognizer(Delegate.GPU) }
            .onFailure { Log.w(TAG, "GPU delegate unavailable; falling back to CPU", it) }
            .getOrElse { createRecognizer(Delegate.CPU) }
    }

    private fun createRecognizer(delegate: Delegate): GestureRecognizer {
        val options = GestureRecognizerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath(MODEL_ASSET)
                    .setDelegate(delegate)
                    .build()
            )
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(MAX_HANDS)
            .setMinHandDetectionConfidence(0.45f)
            .setMinHandPresenceConfidence(0.4f)
            .setMinTrackingConfidence(0.4f)
            .build()
        return GestureRecognizer.createFromOptions(context, options).also { activeDelegate = delegate.name }
    }

    @Synchronized
    private fun publish(
        result: GestureRecognizerResult,
        timestamp: Long,
        observedAtMs: Long,
        rotationDegrees: Int
    ) = publishWithAge(result, timestamp, observedAtMs, rotationDegrees, observedAtMs - timestamp)

    @Synchronized
    private fun publishWithAge(result: GestureRecognizerResult, timestamp: Long,
        observedAtMs: Long, rotationDegrees: Int, ageMs: Long) =
        publishWithAge(result, timestamp, observedAtMs, rotationDegrees, ageMs, AirRuntime.state.value.inputEpoch)

    @Synchronized
    private fun publishWithAge(result: GestureRecognizerResult, timestamp: Long,
        observedAtMs: Long, rotationDegrees: Int, ageMs: Long, inputEpoch: Long) =
        publishWithAge(result, timestamp, observedAtMs, rotationDegrees, ageMs, inputEpoch, null,
            SystemClock.elapsedRealtime() - ageMs)

    @Synchronized
    private fun publishWithAge(result: GestureRecognizerResult, timestamp: Long,
        observedAtMs: Long, rotationDegrees: Int, ageMs: Long, inputEpoch: Long, captureElapsedNs: Long?,
        sampleElapsedMs: Long) {
        if (closed.get()) return
        val inputState = AirRuntime.state.value
        if (inputEpoch != inputState.inputEpoch) {
            recordFrameAdmissionRejection(FrameAdmissionPolicy.Rejection.SOURCE_CONTEXT_CHANGED, timestamp, ageMs)
            return
        }
        // Ordering and filter dt use the sensor clock. Age uses only comparable clocks;
        // UNKNOWN cameras have no reliable absolute exposure-to-delivery measurement.
        if (AirRuntime.controlMode != ControlMode.READY) AirRuntime.setCalibrationGesture(null)
        val freshness = freshnessPolicy.evaluate(timestamp, (timestamp + ageMs).coerceAtLeast(0L))
        diagnosticFrameGapMs = freshness.gapMs
        diagnosticTrace?.put("freshness", org.json.JSONObject().put("reason", freshness.reason.name)
            .put("ageMs", freshness.ageMs).put("gapMs", freshness.gapMs))
        AirRuntime.recordVisionResult(freshness)
        val practiceTarget = PracticeRuntime.captureTarget(inputEpoch)
        if (practiceTarget == null) {
            practiceVision = null
        } else {
            val vision = practiceVision ?: PracticeVision().also { practiceVision = it }
            val observedUptime = SystemClock.uptimeMillis()
            val sample = vision.sample(practiceTarget, result, currentPixels, AirRuntime.handPreference,
                timestamp, observedUptime, rotationDegrees, frameAspectRatio, freshness)
            val deliveryUptime = SystemClock.uptimeMillis()
            PracticeRuntime.observe(practiceTarget, sample.copy(observedUptimeMs = deliveryUptime,
                ageMs = sample.ageMs + deliveryUptime - observedUptime))
        }
        if (!freshness.accepted) PipelineMetrics.shared.recordRejection("VISION_${freshness.reason.name}")
        // Bounded command latency includes sensor delivery and inference; cursor motion tolerates more.
        val actionsFresh = freshness.accepted &&
            freshness.ageMs <= VisionResultFreshnessPolicy.DEFAULT_MAX_AGE_MS
        // Carry the remaining source budget across the main-thread queue. Use elapsed time
        // for the deadline so a command also expires if the device sleeps before dispatch.
        val elapsedAtPublication = SystemClock.elapsedRealtime()
        val commandDeadlineMs = elapsedAtPublication + VisionResultFreshnessPolicy.DEFAULT_MAX_AGE_MS - freshness.ageMs
        val pointerTapDeadlineMs = elapsedAtPublication + POINTER_MAX_AGE_MS - freshness.ageMs
        val rawPointerDeadlineMs = sampleElapsedMs + POINTER_MAX_AGE_MS
        diagnosticTrace?.put("actionsFresh", actionsFresh)
        if (!freshness.accepted) {
            Log.d(TAG, "Vision result rejected: ${freshness.reason}")
            handlePointerGap(observedAtMs,
                PointerTrackingPolicy.isActive(AirRuntime.pointerEnabled, AirRuntime.controlMode,
                    AirRuntime.state.value.foregroundContext.safety),
                coastAllowed = true, reason = "VISION_${freshness.reason.name}",
                feedback = PointerFeedback.VISION_REJECTED)
            return
        }
        if (lastFrameRotationDegrees != rotationDegrees || lastFrameAspectRatio != frameAspectRatio) {
            resetTrackingState()
            lastFrameRotationDegrees = rotationDegrees
            lastFrameAspectRatio = frameAspectRatio
            Log.d(TAG, "Camera landmark rotation: $rotationDegrees degrees clockwise")
        }
        val landmarks = result.landmarks()
        AirRuntime.handsDetected = landmarks.size

        // Populate handedness without creating new list/string objects
        handednessList.clear()
        val rawHandedness = result.handedness()
        for (i in rawHandedness.indices) {
            val category = rawHandedness[i].firstOrNull()?.categoryName()
            val mapped = when (category) {
                "Left" -> "Right"
                "Right" -> "Left"
                else -> "Unknown"
            }
            handednessList.add(mapped)
        }
        AirRuntime.handedness = handednessList.firstOrNull() ?: "Unknown"

        if (patchEpoch != AirRuntime.actionEpoch) {
            fingertipPatch.reset()
            reacquireFrom = null
        }
        val controlSafe = AirRuntime.controlMode == ControlMode.ARMED &&
            AirRuntime.state.value.foregroundContext.safety == ForegroundSafety.SAFE
        val pointerActive = PointerTrackingPolicy.isActive(
            AirRuntime.pointerEnabled, AirRuntime.controlMode,
            AirRuntime.state.value.foregroundContext.safety
        )
        val handSelection = selectPointerHand(landmarks, handednessList, timestamp, rotationDegrees)
        val pointerHandIndex = handSelection?.index ?: PointerHandFallback.selectIndex(
            landmarks.mapIndexed { index, hand ->
                val tip = hand.getOrNull(INDEX_TIP)
                PointerHandCandidate(
                    index,
                    handednessList.getOrNull(index) ?: "Unknown",
                    tip?.let { Point3D(it.x(), it.y(), it.z()) }
                )
            },
            AirRuntime.handPreference
        )
        val selectedHand = pointerHandIndex?.let(landmarks::getOrNull)
        val gesture = OwnedGestureEvidenceSelector.select(
            result.gestures(),
            handSelection?.index
        )
        val categoryName = gesture?.categoryName()?.takeIf { it.isNotBlank() }
        var gestureName = categoryName ?: "None"
        // Missing labels are not a confident neutral classification.
        var gestureScore = if (categoryName != null) gesture?.score() ?: 0f else 0f
        val indexTip = selectedHand?.getOrNull(INDEX_TIP)
        val commandOwnerId = handSelection?.ownerId
        diagnosticOwnerId = commandOwnerId
        diagnosticTrace?.put("selectedHandIndex", pointerHandIndex ?: org.json.JSONObject.NULL)
            ?.put("commandOwnerId", commandOwnerId ?: org.json.JSONObject.NULL)

        reusablePointsList.clear()
        if (selectedHand != null) {
            for (i in selectedHand.indices) {
                val lm = selectedHand[i]
                reusablePointsList.add(
                    CameraCoordinateTransform.toUpright(lm.x(), lm.y(), lm.z(), rotationDegrees)
                )
            }
        }
        val anchor = inputState.pointerAnchor
        val indexMiddle = anchor == PointerAnchor.PALM_CENTER
        val fingertipAim = anchor == PointerAnchor.INDEX_FINGERTIP
        val pointerSample = if (fingertipAim || handSelection != null) anchor.position(reusablePointsList) else null
        diagnosticTrace?.put("pointerAnchor", anchor.name)
        AergisDevLoop.recordContactGeometry(reusablePointsList, frameAspectRatio,
            if (rotationDegrees % 180 != 0) 1f else frameAspectRatio,
            timestamp, commandOwnerId, AirRuntime.actionEpoch, inputEpoch,
            when {
                !controlSafe -> "control_not_armed_or_safe"
                !AirRuntime.pointerClickingEnabled -> "clicking_disabled"
                commandOwnerId == null -> "no_controlling_owner"
                else -> "before_recognition_gates"
            }, anchor)
        if (handSelection != null) {
            val directionalEnabled = RegisteredGesture.entries.any { it.isDirectionalGun && mappings.mapping(it) != AirAction.NONE }
            val generic = LandmarkGestureRecognizer.recognize(reusablePointsList, frameAspectRatio)
            val directional = if (directionalEnabled) LandmarkGestureRecognizer.recognizeDirectional(reusablePointsList, frameAspectRatio, generic) else null
            val custom = directional?.takeIf {
                it.name == "Double_Gun_Ambiguous" || RegisteredGesture.fromSignal(it.name)?.let { pose -> mappings.mapping(pose) != AirAction.NONE } == true
            } ?: generic
            custom?.let {
                gestureName = it.name
                gestureScore = it.score
            }
        }
        AirRuntime.lastGesture = gestureName
        val selectedPoseEvidence = if (selectedHand != null) {
            poseEvidenceEvaluator.evaluateGesture(reusablePointsList, RegisteredGesture.fromSignal(gestureName), frameAspectRatio)
        } else {
            null
        }
        diagnosticTrace?.put("commandGeometry", selectedPoseEvidence?.rejectionReason?.name ?: "NO_POSE")
            ?.put("commandScore", DiagnosticFrameData.number(gestureScore))
            ?.put("commandOwner", commandOwnerId ?: org.json.JSONObject.NULL)
        if (selectedPoseEvidence != null) {
            AirRuntime.recordPoseEvidence(selectedPoseEvidence)
        } else {
            AirRuntime.clearPoseEvidence()
        }
        val frameCalibration = pointerMapper.snapshot()
        val calibrationContext = Triple(AirRuntime.handPreference,
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE, anchor)
        val mappingChanged = frameCalibration != lastAppliedCalibration || calibrationContext != lastCalibrationContext
        if (mappingChanged) {
            gazeAimAssist.reset()
            fingertipPatch.reset()
            palmTipFallback.reset()
            reacquireFrom = null
            resetPointerTouch()
            gestureTransaction.reset()
            directMotion.reset()
            staticConfirmation.reset()
            pointerVisibility.reset()
            interpreter.reset()
            lineageComparison.reset()
            AirRuntime.invalidatePendingActions(invalidateFrames = false)
            lastAppliedCalibration = frameCalibration
            lastCalibrationContext = calibrationContext
        }
        val filterMode = TestingTools.state.value.filterMode
        val selectedHandedness = pointerHandIndex?.let { handednessList.getOrNull(it) } ?: "Unknown"
        val ownerChanged = (commandOwnerId != null && lastPointerOwnerId != null && commandOwnerId != lastPointerOwnerId) ||
            (commandOwnerId == null && selectedHand != null && lastPointerHandedness != null &&
                selectedHandedness != lastPointerHandedness && !fingertipPatch.hasReference)
        val filterChanged = filterMode != lastFilterMode
        if (ownerChanged || filterChanged) {
            gazeAimAssist.reset()
            fingertipPatch.reset()
            palmTipFallback.reset()
            reacquireFrom = null
            resetPointerTouch()
            interpreter.reset()
            lineageComparison.reset()
            pointerVisibility.reset()
            gestureTransaction.reset()
            directMotion.reset()
            staticConfirmation.reset()
            AirRuntime.invalidatePendingActions(invalidateFrames = false)
        }
        lastFilterMode = filterMode
        if (selectedHand != null) {
            if (ownerChanged) lastPointerOwnerId = null
            if (commandOwnerId != null) lastPointerOwnerId = commandOwnerId
            lastPointerHandedness = selectedHandedness
        }
        diagnosticTrace?.put("ownerChanged", ownerChanged)?.put("filterMode", filterMode.name)
        val commandTracking = actionsFresh && !mappingChanged && !ownerChanged && !filterChanged && CommandTrackingEligibility.isEligible(
            controlSafe = controlSafe,
            handSelected = handSelection != null,
            pointerEnabled = AirRuntime.pointerEnabled,
            indexTipPresent = pointerSample != null,
            poseEvidence = selectedPoseEvidence
        )
        diagnosticTrace?.put("commandsAllowed", commandTracking)?.put("delegate", activeDelegate)
            ?.put("commandPoseReason", selectedPoseEvidence?.rejectionReason?.name ?: "NO_POSE")

        // Pinch control follows the visible cursor, while classifier commands retain the
        // stricter 350 ms rule. Ordered results over 600 ms old are rejected above; a gap
        // over 350 ms cannot carry a pointer-touch transaction into the next sample.
        // A pause/resume or permission/owner change between frames must not preserve
        // an open/contact history and replay it in the new authority epoch.
        if (lastPointerActionEpoch != AirRuntime.actionEpoch) {
            interpreter.resetActions()
            resetPointerTouch()
            lastPointerActionEpoch = AirRuntime.actionEpoch
        }
        val publicationState = AirRuntime.state.value
        if (inputEpoch != publicationState.inputEpoch) return
        if (gazeInputEpoch != inputEpoch) {
            gazeAimAssist.reset()
            gazeInputEpoch = inputEpoch
        }
        val pointerEpoch = publicationState.actionEpoch
        // A moving palm may carry a briefly missing index tip for cursor visibility.
        // This estimate is never fed into click, gesture, drag or calibration inputs.
        fun palmMotionOnly(): Point3D? = if (fingertipAim && controlSafe && pointerActive && handSelection != null)
            palmTipFallback.predict(reusablePointsList, frameAspectRatio, commandOwnerId,
                inputEpoch, pointerEpoch, timestamp) else null
        // Only a target from this authority epoch may bridge a brief index refit.
        val refitAnchor = if (fingertipAim) pinchPointer.refitAnchor(timestamp) else null
        val pointerEvidence = if (handSelection != null && selectedHand != null) {
            poseEvidenceEvaluator.evaluatePointer(reusablePointsList, frameAspectRatio,
                requireIndexTip = fingertipAim && refitAnchor == null, indexMiddle = indexMiddle)
        } else null
        val pointerTouchTracking = freshness.gapMs <= 350L && !mappingChanged && !ownerChanged && !filterChanged &&
            CommandTrackingEligibility.isEligible(controlSafe, handSelection != null,
                AirRuntime.pointerEnabled, pointerSample != null, pointerEvidence)
        diagnosticTrace?.put("pointerTouchAllowed", pointerTouchTracking && AirRuntime.pointerClickingEnabled)
        // A previously acquired fingertip has its own image identity. A missing
        // palm, wrist, contact joint or handedness label cannot veto cursor motion.
        // Keep the original protected-pinch path when its required joints remain valid.
        val partialHand = pointerEvidence?.accepted != true
        val dragService = AirAccessibilityService.instance
        if (pinchDragRequested && DragActionArbitration.freezePinch(
                active = pointerActive && controlSafe && AirRuntime.pointerClickingEnabled &&
                    mappings.pointerDraggingEnabled() && dragService?.pinchDragActive == true &&
                    dragService.precisionDragActive,
                fresh = actionsFresh && freshness.gapMs <= 350L,
                hands = landmarks.size,
                sameOwner = commandOwnerId != null && commandOwnerId == lastPointerOwnerId,
                geometryMissing = partialHand || pointerSample == null)) {
            // No pointer publication: neither extrapolate motion nor refresh
            // the native 350 ms idle watchdog. Keep the contact interpreter
            // intact so a valid open observation can still release this drag.
            supplementalGestures.reset()
            supplementalAnchor = null
            gestureTransaction.reset()
            directMotion.reset()
            staticConfirmation.reset()
            dragService?.revokeScanHand()
            AirRuntime.setCalibrationGesture(null)
            AirRuntime.pointerFeedback = PointerFeedback.COASTING
            diagnosticTrace?.put("pointerRejection", "DRAG_FROZEN_TRACKING_GAP")
            return
        }
        if (pointerActive && landmarks.size <= 1 && partialHand &&
            !mappingChanged && !ownerChanged && !filterChanged) {
            val imageTip = trackVisibleFingertip()
            if (imageTip != null) {
                handlePointerGap(observedAtMs, pointerActive, true, "PARTIAL_HAND",
                    PointerFeedback.COASTING, trackedFingertip = imageTip, sampledAtMs = timestamp, sampleAgeMs = freshness.ageMs)
                markVisionReady()
                return
            }
        }
        val motionWasActive = directMotion.active
        val touchBlocksMotion = motionWasActive && (AirAccessibilityService.instance?.nativeTouchInFlight == true ||
            pinchDragRequested || interpreter.hasPendingTap || selectionPinch.isPointerLocked)
        val motionDirection = if (motionWasActive) {
            val motionCenter = reusablePointsList.getOrNull(0)?.let { Point3D(1f - it.x, it.y, it.z) }
            val motionScale = if (reusablePointsList.size > 17)
                reusablePointsList[5].distance2DTo(reusablePointsList[17], frameAspectRatio) else 0f
            directMotion.process(motionCenter, motionScale, frameAspectRatio, timestamp,
                commandOwnerId, pointerEpoch, commandTracking && AirRuntime.gesturesEnabled && !touchBlocksMotion)
        } else null
        val motionBlocksTouch = motionWasActive && !touchBlocksMotion
        val registeredGesture = RegisteredGesture.fromSignal(gestureName)
        val gestureTuning = registeredGesture?.let(mappings::tuning)?.let {
            // Landmark poses use geometric evidence, not a classifier confidence score.
            if (registeredGesture.isLandmarkPose) it.copy(confidencePercent = 65) else it
        }
        val mappedDecision = interpreter.interpret(GestureSignal(gestureName, gestureScore))
        val decision = mappedDecision.copy(action = GestureActionPolicy.resolve(mappedDecision.action, pointerActive))
        val hasSupplementalMapping = RegisteredGesture.supplemental.any { mappings.mapping(it) != AirAction.NONE }
        val serviceAtFrame = AirAccessibilityService.instance
        fun eligibleSupplemental(gesture: RegisteredGesture): Boolean {
            val action = GestureActionPolicy.resolve(mappings.mapping(gesture), pointerActive)
            return GestureActionPolicy.isClassifierActionEnabled(AirRuntime.gesturesEnabled, action, pointerActive, gesture) &&
                (!action.usesPointerTouch || AirRuntime.pointerClickingEnabled)
        }
        val supplemental = if (hasSupplementalMapping && AirRuntime.gesturesEnabled && controlSafe && actionsFresh &&
            handSelection != null && !mappingChanged && !ownerChanged && !filterChanged && !motionWasActive &&
            !partialHand && !pinchDragRequested && !interpreter.hasPendingTap &&
            serviceAtFrame?.nativeTouchInFlight != true && !selectionPinch.isPointerLocked) {
            val depthScale = if (rotationDegrees % 180 != 0) 1f else frameAspectRatio
            val contact = SupplementalGestureGeometry.contact(reusablePointsList, frameAspectRatio, depthScale, anchor)
            val tilt = SupplementalGestureGeometry.tilt(reusablePointsList, frameAspectRatio)
            val legacyCanFire = gestureScore.isFinite() && gestureScore >= (gestureTuning?.confidencePercent ?: 65) / 100f &&
                GestureActionPolicy.isClassifierActionEnabled(true, decision.action, pointerActive, registeredGesture)
            supplementalGestures.update(timestamp, commandOwnerId, pointerEpoch, contact, tilt, legacyCanFire,
                ::eligibleSupplemental)
        } else {
            supplementalGestures.reset()
            null
        }
        val supplementalAction = supplemental?.let { GestureActionPolicy.resolve(mappings.mapping(it.gesture), pointerActive) }
        if (supplemental == null || supplemental.started) supplementalAnchor = null
        if (supplemental?.started == true && supplementalAction?.usesPointerTouch == true) {
            val cursor = AirRuntime.pointerSnapshot()
            if (cursor.tracking && serviceAtFrame?.isVisibleTapTargetReady(pointerEpoch, cursor.x, cursor.y) == true)
                supplementalAnchor = PointerCoordinateMapper.Point(cursor.x, cursor.y)
        }
        if (supplemental != null) AirRuntime.lastGesture = supplemental.gesture.signalName
        var scanConfirmation: ScanConfirmation? = null
        var pinchInProgress = motionWasActive
        var pointerTouchSubmitted = false
        if (pointerActive && pointerSample != null) {
            val dragMode = mappings.pointerDraggingEnabled()
            val service = AirAccessibilityService.instance
            val dragging = service?.precisionDragActive == true
            val mappedDragging = dragging && service?.pinchDragActive != true
            val touchAllowed = pointerTouchTracking && AirRuntime.pointerClickingEnabled && !motionBlocksTouch && !mappedDragging && reacquireFrom == null
            // toUpright rotates x/y but preserves MediaPipe's sensor-width z.
            // Upright height equals sensor width for quarter-turn buffers.
            val depthScale = if (rotationDegrees == 90 || rotationDegrees == 270) 1f else frameAspectRatio
            val processed = interpreter.processFrame(reusablePointsList, timestamp,
                actionsAllowed = touchAllowed, aspectRatio = frameAspectRatio, depthScale = depthScale,
                allowIndexRefit = touchAllowed && refitAnchor != null, anchor = anchor) ?: run {
                handlePointerGap(observedAtMs, pointerActive, landmarks.size <= 1,
                    "NON_FINITE_OR_MISSING_TIP", PointerFeedback.INVALID_TIP,
                    palmFallback = palmMotionOnly(), sampledAtMs = timestamp, sampleAgeMs = freshness.ageMs)
                return
            }
            AirRuntime.recordPoseEvidence(processed.poseEvidence)
            val rawTip = pointerSample
            val tipUsable = rawTip.x in 0f..1f && rawTip.y in 0f..1f
            val mappedTip = pointerMapper.map(rawTip.x, rawTip.y, frameCalibration)
            val currentPoint = pointerMapper.map(processed.smoothedX, processed.smoothedY, frameCalibration)
            val comparison = if (tipUsable) lineageComparison.update(mappedTip, currentPoint, timestamp, resultAgeMs = freshness.ageMs)
                else lineageComparison.latest ?: run {
                    handlePointerGap(observedAtMs, pointerActive, false, "INVALID_TIP", PointerFeedback.INVALID_TIP,
                    palmFallback = palmMotionOnly())
                    return
                }
            val targetCandidate = comparison.selected(filterMode)
            val fromFallback = reacquireFrom
            val candidate = if (fromFallback != null) {
                val dx = targetCandidate.x - fromFallback.x
                val dy = targetCandidate.y - fromFallback.y
                val distance = kotlin.math.hypot(dx, dy)
                val fraction = if (distance <= .04f) 1f else .04f / distance
                PointerCoordinateMapper.Point(fromFallback.x + dx * fraction, fromFallback.y + dy * fraction).also {
                    reacquireFrom = if (fraction == 1f) null else it
                }
            } else targetCandidate
            val trusted = tipUsable && (filterMode !in setOf(PointerFilterMode.PRECISION, PointerFilterMode.CLASSIC) || comparison.precisionTrusted)
            val anchorProtected = !trusted && refitAnchor != null && touchAllowed && processed.poseEvidence.accepted &&
                (processed.isPinchApproaching || processed.isPinchPressed)
            val targetTrusted = trusted || anchorProtected
            AergisDevLoop.recordContactDecision(timestamp, when {
                !touchAllowed -> "touch_gate_blocked"
                !processed.poseEvidence.accepted -> "geometry_rejected"
                interpreter.contactRejection != null -> requireNotNull(interpreter.contactRejection)
                !targetTrusted -> "pointer_untrusted"
                !processed.isClickEngaged && !interpreter.hasPendingTap -> "awaiting_contact_confirmation_or_release"
                AirAccessibilityService.instance == null -> "accessibility_unavailable"
                else -> "confirmed_or_pending_hotspot_check"
            })
            if (AirRuntime.actionEpoch != pointerEpoch) { resetTrackingState(); return }
            if (!tipUsable && !anchorProtected) {
                val imageTip = if (landmarks.size <= 1) trackVisibleFingertip() else null
                handlePointerGap(observedAtMs, pointerActive, imageTip != null, "INVALID_TIP", PointerFeedback.INVALID_TIP,
                    palmFallback = palmMotionOnly(), trackedFingertip = imageTip, sampledAtMs = timestamp, sampleAgeMs = freshness.ageMs)
                return
            }
            if (tipUsable) AirRuntime.setRawPointerState(rawTip.x, rawTip.y, trusted, inputEpoch, rawPointerDeadlineMs)
            else AirRuntime.rawPointerSnapshot().let { AirRuntime.setRawPointerState(it.x, it.y, false) }
            val display = gazeDisplay
            val gaze = if (display != null && GazeLab.settings.value.enabled && trusted &&
                handSelection != null && fromFallback == null && controlSafe && actionsFresh &&
                !motionWasActive && !dragging && !partialHand) {
                GazeLab.estimate(GazeLab.LiveContext(display, inputEpoch, pointerEpoch), SystemClock.uptimeMillis())
            } else null
            if (fromFallback != null) gazeAimAssist.reset()
            // Hold the last translation during native touch. Only hand motion can
            // move an active drag or alter the existing pinch/dispatch state.
            val aimed = gazeAimAssist.update(candidate, timestamp, gaze?.point,
                hold = !trusted || dragging || supplementalAnchor != null || service?.nativeTouchInFlight == true || (touchAllowed &&
                    (processed.isPinchApproaching || processed.isPinchPressed || interpreter.hasPendingTap)),
                display = display, uncertaintyRadius = gaze?.radius)
            val standardStabilized = if (dragging && pointerTouchTracking && trusted) {
                AirRuntime.pointerInteraction = PointerInteractionPhase.DRAGGING
                // A drag no longer uses the pickup anchor. Clearing it prevents
                // the next open-hand frame from snapping back to the pickup point.
                pinchPointer.reset()
                pinchInProgress = pinchInProgress || service?.pinchDragActive == true || pinchDragRequested
                aimed
            } else if (touchAllowed && processed.poseEvidence.accepted && targetTrusted) {
                val interaction = pinchPointer.update(if (anchorProtected) refitAnchor!! else aimed,
                    processed.isPinchApproaching, processed.isPinchPressed, timestamp, positionTrusted = trusted,
                    cancelledApproach = interpreter.cancelledApproach)
                pinchInProgress = pinchInProgress || processed.isPinchApproaching || processed.isClickEngaged
                AirRuntime.pointerInteraction = interaction.phase
                interaction.point
            } else if (touchAllowed && processed.poseEvidence.accepted && !trusted) {
                // Hold a suspect position without accepting a command. Separation may
                // release the visual anchor, but it never dispatches an action.
                pinchInProgress = true
                val heldPoint = AirRuntime.pointerSnapshot().let { PointerCoordinateMapper.Point(it.x, it.y) }
                if (!processed.isPinchPressed) {
                    pinchPointer.update(heldPoint, false, false, timestamp, positionTrusted = false)
                    AirRuntime.pointerInteraction = PointerInteractionPhase.AIMING
                }
                heldPoint
            } else {
                if (!motionWasActive) resetPointerTouch()
                aimed
            }
            // Keep the displayed target still through a deliberate alternate contact.
            // Main pointer actions keep priority and can never share this anchor.
            if (!trusted || pinchInProgress || processed.isPinchApproaching || processed.isPinchPressed ||
                service?.nativeTouchInFlight == true) supplementalAnchor = null
            val stabilized = supplementalAnchor ?: standardStabilized
            fun point(p: PointerCoordinateMapper.Point) = org.json.JSONObject()
                .put("x", DiagnosticFrameData.number(p.x)).put("y", DiagnosticFrameData.number(p.y))
            diagnosticTrace?.put("uprightTip", point(PointerCoordinateMapper.Point(rawTip.x, rawTip.y)))
                ?.put("currentFilteredUpright", point(PointerCoordinateMapper.Point(processed.smoothedX, processed.smoothedY)))
                ?.put("comparison", org.json.JSONObject().put("mappedTip", point(mappedTip))
                    .put("current", point(comparison.current)).put("vc49", point(comparison.vc49))
                    .put("precision", point(comparison.precision)).put("classic", point(comparison.classic)))
                ?.put("precisionTrusted", comparison.precisionTrusted)?.put("geometryAspectRatio", frameAspectRatio)
                ?.put("pointerInteraction", AirRuntime.pointerInteraction.name)
                ?.put(if (indexMiddle) "indexMiddleDistance" else "thumbMiddleDistance", DiagnosticFrameData.number(processed.normalizedDistance))
                ?.put("contact", interpreter.contactTrace())
                ?.put("pointerGeometry", processed.poseEvidence.rejectionReason.name)
                ?.put("contactConfirmedNow", processed.isClickEngaged)
                ?.put("pinchPressed", processed.isPinchPressed)
                ?.put("cursorVisible", true)?.put("anchorProtected", anchorProtected)
                ?.put("pointerRejection", if (trusted) "NONE" else if (anchorProtected) "PINCH_ANCHOR_REFIT" else "POINTER_OUTLIER")
                ?.put("pointerRejectionDetail", org.json.JSONObject()
                    .put("reason", comparison.precisionRejection.name)
                    .put("jumpDistance", DiagnosticFrameData.number(comparison.precisionJumpDistance))
                    .put("jumpLimit", DiagnosticFrameData.number(comparison.precisionJumpLimit))
                    .put("dtMs", timestamp - (lastPointerAt.takeIf { it > 0L } ?: timestamp)))
            // Motion-only recovery follows trusted fingertip evidence, not whole-hand
            // gesture geometry. Unrelated off-screen landmarks must not erase the
            // fallback template; handlePointerGap still cancels every action channel.
            if (fingertipAim && trusted && handSelection != null && indexTip != null &&
                indexTip.x().isFinite() && indexTip.y().isFinite() &&
                indexTip.x() in 0f..1f && indexTip.y() in 0f..1f
            ) {
                currentPixels?.let { pixels ->
                    fingertipPatch.seedNormalized(pixels.width, pixels.height,
                        indexTip.x(), indexTip.y(),
                        { x, y -> luminance(pixels, x, y) })
                    patchEpoch = AirRuntime.actionEpoch
                }
            }
            if (trusted) {
                // Only a real, trusted fingertip may train the visual recovery frame.
                if (fingertipAim && handSelection != null && processed.poseEvidence.accepted)
                    palmTipFallback.observe(reusablePointsList, frameAspectRatio,
                        commandOwnerId, inputEpoch, pointerEpoch, timestamp)
                pointerVisibility.record(stabilized, observedAtMs)
                lastPointerAt = timestamp
                lastPointerObservedAt = observedAtMs
                PipelineMetrics.shared.recordAcceptedPointer(SystemClock.uptimeMillis())
            } else {
                if (anchorProtected) pointerVisibility.record(stabilized, observedAtMs)
                PipelineMetrics.shared.recordRejection("POINTER_OUTLIER_${comparison.precisionRejection.name}")
            }
            AirRuntime.pointerFeedback = if (targetTrusted) PointerFeedback.TRACKING else PointerFeedback.COASTING
            publishCoordinate(stabilized.x, stabilized.y, targetTrusted)
            // Contact owns its command channel until separation. In drag mode
            // release is a discrete edge, never an aim sample or a second tap.
            if (dragMode && pinchDragRequested && !processed.isPinchPressed) {
                service?.releasePointerDrag(pointerEpoch)
                pinchDragRequested = false
            }
            if (dragMode && (pinchDragRequested || processed.isPinchApproaching || processed.isPinchPressed))
                pinchInProgress = true
            val tapService = AirAccessibilityService.instance
            if (processed.isClickEngaged) {
                pendingTapTarget = stabilized
                pendingTapContact = commandOwnerId?.let { PointerTapContactEvidence(timestamp, it, pointerEpoch, inputEpoch) }
                AergisDevLoop.recordPendingPointerTap(pendingTapContact)
            }
            if (!interpreter.hasPendingTap) {
                pendingTapTarget = null
                clearPendingTapContact()
            }
            val pendingTarget = pendingTapTarget
            val target = if (touchAllowed && targetTrusted && pendingTarget != null)
                tapService?.checkedPointerTarget(pointerEpoch, pendingTarget, stabilized) else null
            val pointerAction = interpreter.takePointerAction(timestamp, target != null, dragMode)
            if (pointerAction != AirAction.NONE && target != null && tapService != null) {
                pointerTouchSubmitted = true
                pendingTapTarget = null
                val contactEvidence = pendingTapContact
                pendingTapContact = null
                // The visible hotspot, not just the raw camera estimate, is the
                // coordinate source snapshotted by the accessibility dispatcher.
                if (pointerAction == AirAction.POINTER_DRAG) {
                    pinchDragRequested = true
                    tapService.dispatchPointerDrag(pointerEpoch, pointerTapDeadlineMs, contactEvidence, target)
                } else tapService.dispatchPointerTap(pointerEpoch, pointerTapDeadlineMs, contactEvidence, target)
            }

            // Held movement continues the existing stroke through the applied hotspot.
            AirAccessibilityService.instance?.updatePointer(
                stabilized.x,
                stabilized.y,
                true,
                processed.isPinchPressed, frameId = timestamp, captureElapsedNs = captureElapsedNs
            )
            PipelineMetrics.shared.recordCursorUpdate(SystemClock.uptimeMillis())
        } else if (AirRuntime.controlMode == ControlMode.READY &&
            AirRuntime.state.value.foregroundContext.safety == ForegroundSafety.SAFE &&
            freshness.accepted && handSelection != null && pointerSample != null &&
            pointerSample.let { it.x.isFinite() && it.y.isFinite() && it.x in 0f..1f && it.y in 0f..1f }) {
            // Read-only calibration uses the bounded tracking stream, independent of
            // pointer/action switches and the stricter command age. READY never grants pointer or action
            // authority; retain hand ownership so a stable preview can be acquired.
            resetPointerTouch()
            interpreter.reset()
            lineageComparison.reset()
            pointerVisibility.reset()
            lastPointerAt = 0L
            lastPointerObservedAt = 0L
            val rawTip = pointerSample
            AirRuntime.setRawPointerState(rawTip.x, rawTip.y, true, inputEpoch, rawPointerDeadlineMs)
            if (actionsFresh && poseEvidenceEvaluator.evaluatePointer(reusablePointsList, frameAspectRatio,
                    requireIndexTip = fingertipAim, indexMiddle = indexMiddle).accepted) {
                val depthScale = if (rotationDegrees % 180 != 0) 1f else frameAspectRatio
                AirRuntime.setCalibrationGesture(CalibrationGestureFrame(timestamp, pointerEpoch,
                    handSelection.ownerId, rawTip.x, rawTip.y,
                    anchor.contactSignal(pinchValidator.calculateNormalizedFingerDistance(reusablePointsList, frameAspectRatio, anchor.contactTip)),
                    pinchValidator.calculateNormalizedFingerDepthDistance(reusablePointsList, frameAspectRatio, depthScale, anchor.contactTip),
                    if (selectedPoseEvidence?.accepted == true && gestureScore >= .7f) gestureName else "None",
                    // UI delivery-age checks use uptime even when camera timing includes sleep.
                    observedAtMs = SystemClock.uptimeMillis()))
            } else AirRuntime.setCalibrationGesture(null)
            AirRuntime.setPointerState(AirRuntime.pointerX, AirRuntime.pointerY, false)
            AirRuntime.pointerFeedback = PointerFeedback.DISABLED
            AirAccessibilityService.instance?.updatePointer(0f, 0f, false)
            diagnosticTrace?.put("pointerRejection", "CALIBRATION_PREVIEW_ONLY")?.put("cursorVisible", false)
        } else if (!AirRuntime.pointerEnabled && controlSafe && handSelection != null) {
            // A hidden cursor uses the explicit highlighted selection, never stale coordinates.
            // Require both active contact tips even without a visible pointer.
            val selectionTouchAllowed = actionsFresh && freshness.gapMs <= 350L &&
                !mappingChanged && !ownerChanged && !filterChanged && AirRuntime.pointerClickingEnabled &&
                !motionBlocksTouch && AirAccessibilityService.instance?.nativeTouchInFlight != true &&
                poseEvidenceEvaluator.evaluatePointer(reusablePointsList, frameAspectRatio, requireIndexTip = false, indexMiddle = indexMiddle).accepted
            diagnosticTrace?.put("selectionPinchAllowed", selectionTouchAllowed)
            val depthScale = if (rotationDegrees % 180 != 0) 1f else frameAspectRatio
            val separation = if (selectionTouchAllowed)
                anchor.contactSignal(pinchValidator.calculateNormalizedFingerDistance(reusablePointsList, frameAspectRatio, anchor.contactTip)) else null
            val depth = if (selectionTouchAllowed)
                pinchValidator.calculateNormalizedFingerDepthDistance(reusablePointsList, frameAspectRatio, depthScale, anchor.contactTip) else null
            val service = AirAccessibilityService.instance
            if (service?.scanConfirmationActive == true) {
                val confidentPose = commandTracking && gestureScore in (gestureTuning?.confidencePercent ?: 65) / 100f..1f
                val semanticPose = decision.action in SCAN_CONFIRMATION_ACTIONS
                val clearContact = separation != null && depth != null && separation >= 0f && depth >= 0f &&
                    hypot(separation, depth) < SELECTION_OPEN_DISTANCE
                val pinchOpen = !AirRuntime.pointerClickingEnabled ||
                    (separation != null && separation.isFinite() && separation >= SELECTION_OPEN_DISTANCE)
                val signal = when {
                    motionWasActive || !actionsFresh -> ScanHandSignal.Uncertain
                    clearContact -> ScanHandSignal.Candidate(AirAction.SELECT_ITEM, ActionOrigin.POINTER, if (indexMiddle) "index_middle" else "thumb_middle")
                    pinchOpen && supplemental != null && supplementalAction != null &&
                        supplementalAction in SCAN_CONFIRMATION_ACTIONS ->
                        ScanHandSignal.Candidate(supplementalAction, ActionOrigin.GESTURE, supplemental.gesture.name)
                    pinchOpen && semanticPose && confidentPose && registeredGesture != null && AirRuntime.gesturesEnabled ->
                        ScanHandSignal.Candidate(decision.action, ActionOrigin.GESTURE, registeredGesture.name)
                    pinchOpen && confidentPose && !semanticPose && (registeredGesture != null || gestureName == "None") ->
                        ScanHandSignal.Neutral
                    else -> ScanHandSignal.Uncertain
                }
                scanConfirmation = service.observeScanHand(captureElapsedNs, pointerEpoch, commandOwnerId, signal)
            }
            if (separation != null && depth != null) {
                val clicked = selectionPinch.processFrame(separation, timestamp, depth)
                pinchInProgress = pinchInProgress || selectionPinch.isPointerLocked
                AergisDevLoop.recordContactDecision(timestamp, when {
                    selectionPinch.contactRejection != null -> requireNotNull(selectionPinch.contactRejection)
                    !clicked -> "awaiting_contact_confirmation_or_release"
                    AirAccessibilityService.instance == null -> "accessibility_unavailable"
                    else -> "recognized_for_selection_dispatch"
                })
                diagnosticTrace?.put("contact", selectionPinch.contactTrace())
                    ?.put("contactConfirmedNow", clicked)
                    ?.put("pinchPressed", selectionPinch.getCurrentState() ==
                    com.airgesture.control.pointer.ClickHysteresisStateMachine.State.CLICKED)
                if (clicked) {
                    pointerTouchSubmitted = true
                    service?.dispatchSelectionPinch(pointerEpoch, commandDeadlineMs, scanConfirmation = scanConfirmation)
                }
            } else {
                AergisDevLoop.recordContactDecision(timestamp, "selection_touch_gate_blocked")
                selectionPinch.reset()
            }
            pinchPointer.reset()
            AirRuntime.pointerInteraction = PointerInteractionPhase.IDLE
            interpreter.reset()
            lineageComparison.reset()
            pointerVisibility.reset()
            lastPointerAt = 0L
            lastPointerObservedAt = 0L
            AirRuntime.setRawPointerState(AirRuntime.rawPointerSnapshot().x, AirRuntime.rawPointerSnapshot().y, false)
            AirRuntime.setPointerState(AirRuntime.pointerX, AirRuntime.pointerY, false)
            AirRuntime.pointerFeedback = PointerFeedback.DISABLED
            AirAccessibilityService.instance?.updatePointer(0f, 0f, false)
            diagnosticTrace?.put("pointerRejection", "POINTER_DISABLED")?.put("cursorVisible", false)
        } else {
            val reason = when {
                !pointerActive -> "POINTER_SAFETY_OR_DISABLED"
                landmarks.isEmpty() -> "RAW_LANDMARK_DROPOUT"
                !fingertipAim && handSelection != null -> "PALM_UNAVAILABLE"
                selectedHand != null -> "MISSING_TIP"
                else -> "HAND_SELECTION_REJECTED"
            }
            handlePointerGap(observedAtMs, pointerActive,
                landmarks.isEmpty() || (selectedHand != null && landmarks.size <= 1), reason,
                when {
                    !pointerActive -> PointerFeedback.DISABLED
                    landmarks.size > 1 -> PointerFeedback.AMBIGUOUS
                    else -> PointerFeedback.NO_HAND
                }, palmFallback = if (reason == "MISSING_TIP") palmMotionOnly() else null,
                sampledAtMs = timestamp, sampleAgeMs = freshness.ageMs)
        }

        // Keep recognition identity separate from action availability. A disabled,
        // unknown or pointer-restricted pose is not neutral. Only an actual confident
        // MediaPipe None category may supply release evidence (missing categories score 0).
        val retainClassifierReadiness = actionsFresh && !mappingChanged && !ownerChanged && !filterChanged &&
            CommandTrackingEligibility.canRetainReadiness(controlSafe, handSelection != null,
                AirRuntime.pointerEnabled, pointerSample != null, selectedPoseEvidence)
        val confirmedPose = staticConfirmation.accept(registeredGesture?.name ?: gestureName.takeUnless { it == "None" },
            commandOwnerId, pointerEpoch, timestamp,
            commandTracking && !pinchInProgress && supplemental == null && gestureScore.isFinite() &&
                gestureScore >= (gestureTuning?.confidencePercent ?: 65) / 100f,
            gestureTuning?.holdMs ?: 100L)
        val confirmedStaticAction = gestureTransaction.process(
            GestureTransactionStateMachine.Input(
                action = decision.action,
                confidence = gestureScore,
                timestampMs = timestamp,
                tracking = (commandTracking || retainClassifierReadiness) && AirRuntime.gesturesEnabled && !pinchInProgress,
                ownershipId = commandOwnerId,
                gestureId = registeredGesture?.name ?: gestureName.takeUnless { it == "None" },
                tuning = gestureTuning,
                actionEpoch = pointerEpoch,
                evidenceValid = commandTracking,
                confirmationReady = confirmedPose,
                occurrenceSuppressed = pinchInProgress || supplemental != null
            )
        )
        val alternateTarget = supplementalAnchor
        val confirmedSupplemental = supplementalAction?.takeIf { action ->
            supplemental?.completed == true && !pinchInProgress && !pointerTouchSubmitted && !pinchDragRequested &&
                !interpreter.hasPendingTap && serviceAtFrame?.nativeTouchInFlight != true &&
                (!action.usesPointerTouch || (alternateTarget != null &&
                    serviceAtFrame?.isVisibleTapTargetReady(pointerEpoch, alternateTarget.x, alternateTarget.y) == true))
        }
        val confirmedAction = confirmedStaticAction ?: confirmedSupplemental
        val confirmedGesture = if (confirmedSupplemental != null) supplemental?.gesture else registeredGesture
        val actionTuning = if (confirmedSupplemental != null) confirmedGesture?.let(mappings::tuning) else gestureTuning
        if (supplemental?.completed == true) supplementalAnchor = null
        if (confirmedAction != null &&
            inputEpoch == AirRuntime.state.value.inputEpoch && pointerEpoch == AirRuntime.actionEpoch &&
            GestureActionPolicy.isClassifierActionEnabled(AirRuntime.gesturesEnabled, confirmedAction, pointerActive, confirmedGesture)
        ) {
            if (confirmedAction == AirAction.ARM_MOTION && commandOwnerId != null) {
                if (pointerTouchSubmitted || pinchDragRequested || interpreter.hasPendingTap ||
                    AirAccessibilityService.instance?.nativeTouchInFlight == true) {
                    AirRuntime.recordActionDispatchOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
                    return
                }
                directMotion.arm(commandOwnerId, pointerEpoch, timestamp)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (pointerEpoch == AirRuntime.actionEpoch)
                        android.widget.Toast.makeText(context, R.string.motion_armed_help, android.widget.Toast.LENGTH_SHORT).show()
                }
                resetPointerTouch(cancelPlatformInput = false)
                interpreter.resetActions()
            } else if (confirmedSupplemental != null) {
                serviceAtFrame?.dispatchSupplementalGesture(confirmedAction, actionTuning ?: GestureTuning(),
                    pointerEpoch, commandDeadlineMs, scanConfirmation)
            } else AirAccessibilityService.instance?.dispatch(confirmedAction, actionTuning ?: GestureTuning(),
                pointerEpoch, commandDeadlineMs, scanConfirmation = scanConfirmation)
        }
        if (motionDirection != null && inputEpoch == AirRuntime.state.value.inputEpoch &&
            pointerEpoch == AirRuntime.actionEpoch) {
            AirAccessibilityService.instance?.dispatchArmedMotion(mappings.motionMapping(motionDirection),
                pointerEpoch, commandDeadlineMs)
        }
        markVisionReady()
    }

    private fun selectPointerHand(
        landmarks: List<List<NormalizedLandmark>>,
        physicalHandedness: List<String>,
        timestampMs: Long,
        rotationDegrees: Int
    ): HandOwnershipTracker.Selection? {
        val observations = landmarks.mapIndexedNotNull { index, hand ->
            if (hand.size <= PINKY_MCP) return@mapIndexedNotNull null
            // Palm anchors do not include fingertips that move/refit during contact.
            // A close or clipped hand can lose its wrist while both palm-width
            // anchors remain reliable. Keep identity independent of unused joints;
            // per-gesture and pinch evidence still apply their own visibility gates.
            val palm = intArrayOf(INDEX_MCP, PINKY_MCP).map { joint ->
                val raw = hand[joint]
                CameraCoordinateTransform.toUpright(raw.x(), raw.y(), raw.z(), rotationDegrees)
            }
            val centerX = palm.sumOf { it.x.toDouble() }.toFloat() / palm.size
            val centerY = palm.sumOf { it.y.toDouble() }.toFloat() / palm.size
            val palmSize = palm[0].distance2DTo(palm[1], frameAspectRatio)
            if (!centerX.isFinite() || !centerY.isFinite() || !palmSize.isFinite() || palmSize <= 0f) {
                return@mapIndexedNotNull null
            }
            HandObservation(
                index = index,
                handedness = physicalHandedness.getOrNull(index) ?: "Unknown",
                centerX = centerX,
                centerY = centerY,
                palmSize = palmSize
            )
        }
        return handOwnership.select(observations, AirRuntime.handPreference, timestampMs)
    }

    /** Retention changes cursor visibility only. Missing evidence immediately cancels all actions. */
    private fun trackVisibleFingertip(): FingertipPatchTracker.Point? {
        if (AirRuntime.pointerAnchor != PointerAnchor.INDEX_FINGERTIP) return null
        val pixels = currentPixels ?: return null
        if (patchEpoch != AirRuntime.actionEpoch) return null
        return fingertipPatch.track(pixels.width, pixels.height) { x, y -> luminance(pixels, x, y) }
    }

    private fun handlePointerGap(now: Long, pointerActive: Boolean, coastAllowed: Boolean,
        reason: String, feedback: PointerFeedback, palmFallback: Point3D? = null,
        trackedFingertip: FingertipPatchTracker.Point? = null, sampledAtMs: Long? = null, sampleAgeMs: Long = 0L) {
        supplementalGestures.reset()
        supplementalAnchor = null
        AirRuntime.setCalibrationGesture(null)
        AirAccessibilityService.instance?.revokeScanHand()
        val pixels = currentPixels
        val fallback = if (AirRuntime.pointerAnchor == PointerAnchor.INDEX_FINGERTIP && reason in IMAGE_TRACKING_GAPS && pointerActive && coastAllowed &&
            pixels != null && patchEpoch == AirRuntime.actionEpoch)
            trackedFingertip ?: trackVisibleFingertip() else null
        if (fallback == null) fingertipPatch.reset()
        val palmMotion = palmFallback.takeIf { fallback == null && pointerActive && coastAllowed }
        resetPointerTouch()
        AirRuntime.invalidatePendingActions(clearSelection = false, invalidateFrames = false)
        patchEpoch = AirRuntime.actionEpoch
        interpreter.resetActions()
        gestureTransaction.reset()
            directMotion.reset()
            staticConfirmation.reset()
        if (fallback != null && pixels != null) {
            val upright = CameraCoordinateTransform.toUpright(fallback.x, fallback.y, 0f, pixels.rotationDegrees)
            val profile = pointerMapper.snapshot()
            val mappedTip = pointerMapper.map(upright.x, upright.y, profile)
            val sampleTime = sampledAtMs ?: lastSubmittedTimestampMs
            // Image matches already locate the measured tip. Preserve CURRENT's
            // direct image response; filtering before mapping would stick at clipped
            // screen edges. Screen-space candidates retain their normal filtering.
            val comparison = lineageComparison.update(mappedTip, mappedTip, sampleTime, resultAgeMs = sampleAgeMs)
            val mapped = gazeAimAssist.update(comparison.selected(TestingTools.state.value.filterMode),
                sampleTime, gaze = null, display = gazeDisplay)
            AirRuntime.setRawPointerState(upright.x, upright.y, false)
            reacquireFrom = mapped
            pointerVisibility.record(mapped, now)
            publishCoordinate(mapped.x, mapped.y, false)
            AirRuntime.pointerFeedback = PointerFeedback.COASTING
            AirAccessibilityService.instance?.updatePointer(mapped.x, mapped.y, true, false)
            PipelineMetrics.shared.recordCursorUpdate(SystemClock.uptimeMillis())
            diagnosticTrace?.put("pointerRejection", "PATCH_MOTION_ONLY")?.put("cursorVisible", true)
                ?.put("fingertipSource", "IMAGE")?.put("coasting", false)
            AirRuntime.clearPoseEvidence()
            return
        }
        if (palmMotion != null) {
            // Action authority has already been revoked; this position is visual only.
            val mapped = gazeAimAssist.update(pointerMapper.map(palmMotion.x, palmMotion.y, pointerMapper.snapshot()),
                sampledAtMs ?: lastSubmittedTimestampMs, gaze = null, display = gazeDisplay)
            AirRuntime.setRawPointerState(palmMotion.x, palmMotion.y, false)
            reacquireFrom = mapped
            publishCoordinate(mapped.x, mapped.y, false)
            AirRuntime.pointerFeedback = PointerFeedback.COASTING
            pointerVisibility.record(mapped, now)
            AirAccessibilityService.instance?.updatePointer(mapped.x, mapped.y, true, false)
            diagnosticTrace?.put("pointerRejection", "PALM_GEOMETRY_MOTION_ONLY")
                ?.put("cursorVisible", true)?.put("coasting", true)
            AirRuntime.clearPoseEvidence()
            return
        }
        val held = if (pointerActive && coastAllowed) pointerVisibility.heldAt(now) else null
        AirRuntime.setRawPointerState(AirRuntime.rawPointerSnapshot().x, AirRuntime.rawPointerSnapshot().y, false)
        if (held != null) {
            reacquireFrom = held // Motion catches up in bounded steps; touch history was revoked above.
            AirRuntime.setPointerState(held.x, held.y, false)
            AirRuntime.pointerFeedback = if (feedback == PointerFeedback.VISION_REJECTED) feedback else PointerFeedback.COASTING
            AirAccessibilityService.instance?.updatePointer(held.x, held.y, true, false)
        } else {
            // Visibility grace follows cadence; keep same-owner filter history for 500 ms.
            // Identity, calibration, filter and safety changes explicitly clear history.
            if (!pointerActive || !coastAllowed || lastPointerAt == 0L || now - lastPointerObservedAt > 500L) {
                resetTrackingState(preserveSelection = true, preserveOwnership =
                    AirRuntime.controlMode == ControlMode.ARMED && AirRuntime.state.value.foregroundContext.safety == ForegroundSafety.SAFE)
            }
            AirRuntime.setPointerState(AirRuntime.pointerX, AirRuntime.pointerY, false)
            AirRuntime.pointerFeedback = feedback
            AirAccessibilityService.instance?.updatePointer(0f, 0f, false)
        }
        diagnosticTrace?.put("pointerRejection", reason)?.put("cursorVisible", held != null)
            ?.put("coasting", held != null)
        AirRuntime.clearPoseEvidence()
    }

    private fun luminance(frame: RgbaFrameData, x: Int, y: Int): Float {
        val i = y * frame.rowStride + x * frame.pixelStride
        return ((frame.buffer.get(i).toInt() and 255) * .299f +
            (frame.buffer.get(i + 1).toInt() and 255) * .587f +
            (frame.buffer.get(i + 2).toInt() and 255) * .114f)
    }

    private fun resetTrackingState(preserveSelection: Boolean = false, preserveOwnership: Boolean = false) {
        supplementalGestures.reset()
        supplementalAnchor = null
        gazeAimAssist.reset()
        AirRuntime.setCalibrationGesture(null)
        fingertipPatch.reset()
        palmTipFallback.reset()
        reacquireFrom = null
        resetPointerTouch()
        AirRuntime.invalidatePendingActions(clearSelection = !preserveSelection, invalidateFrames = false)
        pointerVisibility.reset()
        AirRuntime.pointerFeedback = PointerFeedback.NO_HAND
        AirRuntime.setRawPointerState(AirRuntime.rawPointerSnapshot().x, AirRuntime.rawPointerSnapshot().y, false)
        lastPointerAt = 0L
        lastPointerObservedAt = 0L
        if (!preserveOwnership) {
            handOwnership.reset()
            lastPointerOwnerId = null
            lastPointerHandedness = null
        }
        lineageComparison.reset()
        interpreter.reset()
        gestureTransaction.reset()
            directMotion.reset()
            staticConfirmation.reset()
        AirRuntime.clearPoseEvidence()
        AirRuntime.setPointerState(AirRuntime.pointerX, AirRuntime.pointerY, false)
        AirAccessibilityService.instance?.updatePointer(0f, 0f, false)
    }

    private fun clearPendingTapContact() {
        if (pendingTapContact != null) AergisDevLoop.recordPendingPointerTap(null)
        pendingTapContact = null
    }

    private fun resetPointerTouch(cancelPlatformInput: Boolean = true) {
        pinchDragRequested = false
        pendingTapTarget = null
        clearPendingTapContact()
        pinchPointer.reset()
        selectionPinch.reset()
        AirRuntime.pointerInteraction = PointerInteractionPhase.IDLE
        if (cancelPlatformInput) AirAccessibilityService.instance?.cancelPointerTouch()
    }

    /** Invalidate publication immediately; never dispose a native recognizer from this thread. */
    @Synchronized
    fun stop() {
        if (closed.compareAndSet(false, true)) {
            practiceVision = null
            AirAccessibilityService.instance?.setScanExposureClock(false)
            freshnessPolicy.reset()
            resetTrackingState()
            AirRuntime.visionReady = false
        }
    }

    /** Call on the analyzer executor, after any synchronous inference has finished. */
    override fun close() {
        stop()
        try { recognizer?.close() } finally {
            recognizer = null
            try { handLandmarker?.close() } finally { handLandmarker = null; handModelBuffer = null }
        }
        nextRecognizerRetryAt = 0L
    }

    companion object {
        private const val TAG = "GestureRecognitionEngine"
        private const val MODEL_ASSET = "gesture_recognizer.task"
        private const val MIN_GESTURE_SCORE = 0.65f
        private const val MAX_HANDS = 2
        private const val MAX_RETRY_FAILURES = 8
        private const val SELECTION_OPEN_DISTANCE = 0.32f
        private val SCAN_CONFIRMATION_ACTIONS = setOf(AirAction.SELECT_ITEM, AirAction.ADJUST_SELECTED_UP, AirAction.ADJUST_SELECTED_DOWN)
        /** Real camera-frame age / spacing beyond which a result is too old to move the cursor. */
        private const val POINTER_MAX_AGE_MS = FrameAdmissionPolicy.POINTER_MAX_AGE_MS
        private const val POINTER_MAX_GAP_MS = 500L
        private val IMAGE_TRACKING_GAPS = setOf("RAW_LANDMARK_DROPOUT", "MISSING_TIP",
            "NON_FINITE_OR_MISSING_TIP", "INVALID_TIP", "HAND_SELECTION_REJECTED", "PARTIAL_HAND")
        private const val INDEX_MCP = KinematicValidator.INDEX_MCP
        private const val INDEX_TIP = KinematicValidator.INDEX_TIP
        private const val PINKY_MCP = KinematicValidator.PINKY_MCP
    }
}
