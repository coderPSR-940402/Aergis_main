package com.airgesture.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.media.AudioManager
import android.view.KeyEvent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collect
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class AirAccessibilityService : AccessibilityService() {
    private val feedbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var feedbackOverlay: ActionFeedbackOverlay? = null
    private var currentFeedbackId = 0L // Main-thread synchronous dispatch context only.
    private var dragFeedbackId = 0L
    private fun recordOutcome(outcome: ActionDispatchOutcome) = AirRuntime.recordActionFeedback(outcome, currentFeedbackId)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val boundedInput = BoundedGestureDispatcher(mainHandler,
        dispatch = { gesture, callback -> dispatchGesture(gesture, callback, mainHandler) },
        permitted = { epoch -> (!coordinateInput || AirRuntime.pointerEnabled) && isActionAllowed(AirAction.TAP, epoch, nativeOrigin) },
        record = AirRuntime::recordActionDispatchOutcome)
    @Volatile var precisionDragActive = false
        private set
    @Volatile var pinchDragActive = false
        private set
    @Volatile private var pinchDragReleaseRequested = false
    private var dragOrigin = ActionOrigin.GESTURE
    private var pinchDragEpoch = -1L
    private val precisionDrag = PrecisionDragController(mainHandler,
        dispatch = { gesture, callback -> dispatchGesture(gesture, callback, mainHandler) },
        permitted = { epoch -> AirRuntime.pointerEnabled && isActionAllowed(AirAction.POINTER_DRAG, epoch, dragOrigin) },
        record = { outcome ->
            if (outcome != ActionDispatchOutcome.SUBMITTED) {
                precisionDragActive = false
                pinchDragActive = false
            }
            AirRuntime.recordActionFeedback(outcome, dragFeedbackId)
        }, recordCancellationRejection = AirRuntime::recordActionDispatchOutcome)
    val nativeTouchInFlight: Boolean get() = boundedInput.isBusy || precisionDrag.isBusy
    private val updateScheduled = AtomicBoolean(false)
    private val pendingVersion = AtomicLong(0L)
    private val pointerCommandGeneration = AtomicLong(0L)
    private data class PointerUpdate(val x: Float, val y: Float, val visible: Boolean,
        val clicking: Boolean, val epoch: Long, val frameId: Long? = null, val submittedAt: Long = 0L,
        val captureElapsedNs: Long? = null)
    @Volatile private var pendingPointer = PointerUpdate(0f, 0f, false, false, 0L)
    internal data class VisibleHotspot(val point: PointerCoordinateMapper.Point, val epoch: Long, val generation: Long)
    @Volatile private var visibleHotspot: VisibleHotspot? = null
    private var pointerOverlay: PointerOverlay? = null
    private var trackingMirror: TrackingMirrorOverlay? = null
    private val screenNavigator by lazy { ScreenTargetNavigator(TargetHighlightOverlay(this)) { event ->
        TestingTools.event("selection_changed", org.json.JSONObject().put("kind", event.kind)
            .put("selectionId", event.selectionId ?: org.json.JSONObject.NULL)
            .put("requestId", event.requestId ?: org.json.JSONObject.NULL).put("reason", event.reason)
            .put("selectionEpoch", AirRuntime.state.value.selectionEpoch)
            .put("bounds", event.bounds?.let { org.json.JSONObject().put("left", it.left).put("top", it.top)
                .put("right", it.right).put("bottom", it.bottom) } ?: org.json.JSONObject.NULL))
        if (event.kind == "activation_unconfirmed" && event.requestId != null)
            AergisDevLoop.recordSelectionUnconfirmed(event.requestId, event.reason)
        if (event.kind == "activation_confirmed" && event.requestId != null)
            AirRuntime.recordActionFeedback(ActionDispatchOutcome.COMPLETED, event.requestId)
    } }
    private val selectionActivationGuard = object : Runnable {
        override fun run() { screenNavigator.expireActivation(AirRuntime.state.value.selectionEpoch) }
    }
    private val scanSettings by lazy { SemanticScanStore(this) }
    @Volatile private var scanConfig = SemanticScanConfig()
    @Volatile private var scanExposureClockAvailable = false
    @Volatile private var physicalTouchInFlight = false
    private val scanEvidence = ScanConfirmationTracker()
    private var scanDeadlineNs = 0L
    private var drawDeadlineNs = 0L
    private var scanRefreshPending = false
    internal val scanConfirmationActive: Boolean get() =
        scanExposureClockAvailable && scanConfig.enabled && !AirRuntime.pointerEnabled

    private val scanSettingsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val previous = scanConfig
        scanConfig = scanSettings.read()
        if (previous != scanConfig) clearScreenSelection("scan_settings_changed")
    }
    private var selectionEpoch = -1L
    private val selectionGuard = object : Runnable {
        override fun run() {
            if (selectionEpoch != AirRuntime.state.value.selectionEpoch || !selectionAllowed()) {
                clearScreenSelection("selection_authority_changed")
            } else if (!screenNavigator.isScanning) {
                mainHandler.postDelayed(this, 100L)
            } else {
                val nowNs = SystemClock.elapsedRealtimeNanos()
                if (!scanNavigationAllowed() || nowNs >= scanDeadlineNs) {
                    clearScreenSelection("scan_authority_or_time_limit")
                    return
                }
                if (scanRefreshPending) {
                    scanRefreshPending = false
                    val previous = screenNavigator.drawnSelection()
                    if (!screenNavigator.refresh(scanRoot(), selectionEpoch)) {
                        clearScreenSelection("scan_window_changed")
                        return
                    }
                    if (previous != screenNavigator.drawnSelection()) drawDeadlineNs = nowNs + DRAW_TIMEOUT_NS
                }
                val drawn = screenNavigator.drawnSelection()
                if (drawn == null && nowNs >= drawDeadlineNs) {
                    clearScreenSelection("scan_highlight_not_drawn")
                    return
                }
                if (drawn != null && nowNs - drawn.drawnAtNs >= scanConfig.pace.intervalMs * NS_PER_MS &&
                    !scanEvidence.freezes(drawn, nowNs)) {
                    scanEvidence.revoke()
                    if (!screenNavigator.advanceScan(scanRoot(), selectionEpoch)) return
                    drawDeadlineNs = nowNs + DRAW_TIMEOUT_NS
                }
                mainHandler.postDelayed(this, 50L)
            }
        }
    }

    private fun clearScreenSelection(reason: String) {
        scanEvidence.revoke()
        selectionEpoch = -1L
        scanRefreshPending = false
        screenNavigator.clear(reason)
        mainHandler.removeCallbacks(selectionGuard)
    }

    private fun scanNavigationAllowed(): Boolean = scanConfirmationActive && !physicalTouchInFlight &&
        !nativeTouchInFlight && AppSearchActivity.active.get() == null

    /** The overlay lives on the default display and covers application windows only. */
    private fun scanRoot(): android.view.accessibility.AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val context = AirRuntime.state.value.foregroundContext
        val window = if (Build.VERSION.SDK_INT >= 30) runCatching { root.window }.getOrNull() else null
        val onDefaultAppWindow = if (Build.VERSION.SDK_INT >= 30) window?.let {
            it.displayId == android.view.Display.DEFAULT_DISPLAY &&
                it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
        } == true else true
        if (Build.VERSION.SDK_INT < 33) {
            @Suppress("DEPRECATION")
            window?.recycle()
        }
        if (context.safety == ForegroundSafety.SAFE && root.packageName?.toString() == context.packageName && onDefaultAppWindow)
            return root
        recycleRoot(root)
        return null
    }

    private fun recycleRoot(root: android.view.accessibility.AccessibilityNodeInfo?) {
        if (Build.VERSION.SDK_INT < 33) {
            @Suppress("DEPRECATION")
            root?.recycle()
        }
    }

    private fun rangeAdjustmentConfigured(): Boolean {
        val mappings = ActionMappingStore(this)
        return RegisteredGesture.entries.any {
            val action = mappings.mapping(it)
            action == AirAction.ADJUST_SELECTED_UP || action == AirAction.ADJUST_SELECTED_DOWN
        }
    }
    private val windowManager: WindowManager by lazy {
        getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Create the highlight on main before camera dispatch can read its draw receipt.
        screenNavigator.clear()
        scanConfig = scanSettings.read()
        scanSettings.register(scanSettingsListener)
        instance = this
        pointerOverlay = PointerOverlay(this)
        trackingMirror = TrackingMirrorOverlay(this)
        feedbackOverlay = ActionFeedbackOverlay(this)
        feedbackScope.launch {
            AirRuntime.state.map { Triple(it.actionFeedback, it.running, it.foregroundContext.safety) }
                .distinctUntilChanged().collect { (feedback, running, safety) ->
                    feedbackOverlay?.show(if (running && safety == ForegroundSafety.SAFE) feedback else null)
                }
        }
        AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(null, null))
    }

    @Synchronized
    fun updatePointer(normalizedX: Float, normalizedY: Float, visible: Boolean, isClicking: Boolean = false,
        frameId: Long? = null, captureElapsedNs: Long? = null) {
        val epoch = AirRuntime.actionEpoch
        val previous = pendingPointer
        // Pointer-off camera frames keep requesting the same hide. Preserve visibility
        // and authority changes without queueing an overlay task for every hidden frame.
        if (!visible && !previous.visible && previous.epoch == epoch) return
        pendingPointer = PointerUpdate(normalizedX.coerceIn(0f, 1f), normalizedY.coerceIn(0f, 1f),
            visible, isClicking, epoch, frameId, SystemClock.uptimeMillis(), captureElapsedNs)
        pendingVersion.incrementAndGet()
        schedulePointerUpdate()
    }

    private var coordinateInput = false
    private var nativeOrigin = ActionOrigin.GESTURE
    fun cancelPointerTouch() {
        pointerCommandGeneration.incrementAndGet()
        mainHandler.post {
            if (coordinateInput) boundedInput.cancel()
            precisionDragActive = false
            pinchDragActive = false
            precisionDrag.cancel()
        }
    }

    private fun schedulePointerUpdate() {
        if (!updateScheduled.compareAndSet(false, true)) return
        mainHandler.post {
            val appliedVersion = pendingVersion.get()
            try {
                applyLatestPointer()
            } finally {
                updateScheduled.set(false)
                if (pendingVersion.get() != appliedVersion) {
                    schedulePointerUpdate()
                }
            }
        }
    }

    private fun applyLatestPointer() {
        val overlay = pointerOverlay ?: return
        val pending = pendingPointer
        if (!pending.visible || pending.epoch != AirRuntime.actionEpoch ||
            !AirRuntime.pointerEnabled || AirRuntime.controlMode != ControlMode.ARMED) {
            visibleHotspot = null
            precisionDragActive = false
            pinchDragActive = false
            precisionDrag.cancel()
            overlay.hide()
            if (TestingTools.state.value.status == RecordingStatus.RECORDING) {
                TestingTools.event("overlay_applied", org.json.JSONObject().put("visible", false))
            }
            return
        }
        if (!overlay.isVisible) overlay.show()
        val display = screenSize()
        val position = display.map(pending.x, pending.y)
        overlay.updatePosition(
            position.x,
            position.y,
            pending.clicking
        ) { applied ->
            val appliedAt = SystemClock.uptimeMillis()
            val appliedElapsedNs = pending.captureElapsedNs?.let { SystemClock.elapsedRealtimeNanos() }
            if (applied == null) {
                // Clipping/detachment invalidates queued and ongoing coordinate input.
                pointerCommandGeneration.incrementAndGet()
                boundedInput.cancel()
                precisionDragActive = false
                pinchDragActive = false
                precisionDrag.cancel()
            }
            // Attachment can finish after the first update. Publish only once the
            // overlay actually applies the position, including that delayed layout.
            visibleHotspot = applied?.takeIf { pending.epoch == AirRuntime.actionEpoch }
                ?.let { VisibleHotspot(it, pending.epoch, pointerCommandGeneration.get()) }
            if (precisionDragActive && !pinchDragReleaseRequested && applied != null && pending.epoch == AirRuntime.actionEpoch)
                precisionDrag.update(applied, true, pending.epoch, SystemClock.uptimeMillis())
            if (TestingTools.state.value.status == RecordingStatus.RECORDING) {
                TestingTools.event("overlay_applied", org.json.JSONObject().put("visible", overlay.isHotspotVisible)
                    .put("frameId", pending.frameId)
                    .put("queueToAppliedMs", appliedAt - pending.submittedAt)
                    .put("exposureToOverlayMs", if (applied != null && pending.epoch == AirRuntime.actionEpoch)
                        CameraClock.exposureAgeMs(pending.captureElapsedNs, appliedElapsedNs) else null)
                    .put("appliedPixelX", applied?.x).put("appliedPixelY", applied?.y)
                    .put("windowAttached", overlay.isVisible)
                    .put("x", pending.x).put("y", pending.y).put("pixelX", position.x).put("pixelY", position.y)
                    .put("viewport", overlay.diagnosticBounds()).put("clicking", pending.clicking))
            }
        }
    }

    internal fun setScanExposureClock(realtime: Boolean) {
        if (scanExposureClockAvailable == realtime) return
        scanExposureClockAvailable = realtime
        if (!realtime) {
            scanEvidence.revoke()
            if (scanConfig.enabled) AirRuntime.invalidatePendingActions(invalidateFrames = false)
        }
    }

    internal fun revokeScanHand() = scanEvidence.revoke()

    internal fun observeScanHand(exposedAtNs: Long?, epoch: Long, ownerId: String?, signal: ScanHandSignal): ScanConfirmation? {
        if (!scanNavigationAllowed()) {
            scanEvidence.revoke()
            return null
        }
        return scanEvidence.observe(screenNavigator.drawnSelection(), exposedAtNs, SystemClock.elapsedRealtimeNanos(),
            epoch, ownerId, signal, scanConfig.pace.intervalMs)
    }

    internal fun dispatchSelectionPinch(expectedEpoch: Long = AirRuntime.actionEpoch, sourceDeadlineMs: Long? = null,
        scanConfirmation: ScanConfirmation? = null) =
        dispatch(AirAction.SELECT_ITEM, origin = ActionOrigin.POINTER, expectedEpoch = expectedEpoch,
            sourceDeadlineMs = sourceDeadlineMs, scanConfirmation = scanConfirmation)

    private fun selectionAllowed(): Boolean = isActionAllowed(AirAction.NEXT_ITEM) ||
        (!AirRuntime.pointerEnabled && isActionAllowed(AirAction.SELECT_ITEM, origin = ActionOrigin.POINTER))

    internal fun dispatchPointerTap(expectedEpoch: Long = AirRuntime.actionEpoch, sourceDeadlineMs: Long? = null,
        contactEvidence: PointerTapContactEvidence? = null, target: VisibleHotspot? = null) =
        dispatch(AirAction.TAP, origin = ActionOrigin.POINTER, expectedEpoch = expectedEpoch,
            sourceDeadlineMs = sourceDeadlineMs, pointerTapContact = contactEvidence, checkedTarget = target)

    internal fun dispatchPointerDrag(expectedEpoch: Long = AirRuntime.actionEpoch, sourceDeadlineMs: Long? = null,
        contactEvidence: PointerTapContactEvidence? = null, target: VisibleHotspot? = null) =
        dispatch(AirAction.POINTER_DRAG, origin = ActionOrigin.POINTER, expectedEpoch = expectedEpoch,
            sourceDeadlineMs = sourceDeadlineMs, pointerTapContact = contactEvidence, checkedTarget = target)

    internal fun releasePointerDrag(expectedEpoch: Long = AirRuntime.actionEpoch) {
        if (expectedEpoch != AirRuntime.actionEpoch) return
        // Contact edges cannot be coalesced with pointer travel. Revoke a queued
        // pickup immediately and freeze the last applied held target before new aim.
        pointerCommandGeneration.incrementAndGet()
        pinchDragReleaseRequested = true
        mainHandler.post {
            if (!pinchDragActive || pinchDragEpoch != expectedEpoch) return@post
            precisionDragActive = false
            if (!isActionAllowed(AirAction.POINTER_DRAG, expectedEpoch, ActionOrigin.POINTER)) {
                pinchDragActive = false
                precisionDrag.cancel()
            } else {
                precisionDrag.update(visibleHotspot?.point ?: PointerCoordinateMapper.Point(0f, 0f),
                    false, expectedEpoch, SystemClock.uptimeMillis())
            }
        }
    }

    /** Check the applied, epoch-matching hotspot rather than an asynchronously queued position. */
    internal fun isVisibleTapTargetReady(expectedEpoch: Long, normalizedX: Float, normalizedY: Float): Boolean {
        val point = PointerCoordinateMapper.Point(normalizedX, normalizedY)
        return checkedPointerTarget(expectedEpoch, point, point) != null
    }

    // Compare both positions to one applied pixel target. The overlay can move
    // concurrently between recognition, feedback publication and dispatch.
    internal fun checkedPointerTarget(expectedEpoch: Long, anchor: PointerCoordinateMapper.Point,
        current: PointerCoordinateMapper.Point): VisibleHotspot? {
        val applied = visibleHotspot ?: return null
        val pending = pendingPointer
        if (applied.epoch != expectedEpoch || pending.epoch != expectedEpoch || !pending.visible ||
            AirRuntime.actionEpoch != expectedEpoch || !AirRuntime.pointerEnabled ||
            AirRuntime.controlMode != ControlMode.ARMED) return null
        val screen = screenSize()
        val maxDistancePx = 8f * resources.displayMetrics.density
        fun matches(point: PointerCoordinateMapper.Point): Boolean {
            if (!point.x.isFinite() || !point.y.isFinite()) return false
            val intended = screen.map(point.x, point.y)
            return kotlin.math.hypot(applied.point.x - intended.x, applied.point.y - intended.y) <= maxDistancePx
        }
        return applied.takeIf { matches(anchor) && matches(current) }
    }

    fun dispatch(action: AirAction, tuning: GestureTuning = GestureTuning(),
        expectedEpoch: Long = AirRuntime.actionEpoch, sourceDeadlineMs: Long? = null) =
        dispatch(action, tuning, ActionOrigin.GESTURE, expectedEpoch, sourceDeadlineMs)

    internal fun dispatch(action: AirAction, tuning: GestureTuning = GestureTuning(),
        expectedEpoch: Long = AirRuntime.actionEpoch, sourceDeadlineMs: Long? = null, scanConfirmation: ScanConfirmation?) =
        dispatch(action, tuning, ActionOrigin.GESTURE, expectedEpoch, sourceDeadlineMs, scanConfirmation = scanConfirmation)

    internal fun dispatchArmedMotion(action: AirAction, expectedEpoch: Long, sourceDeadlineMs: Long) {
        if (action !in ActionMappingStore.motionActions) return
        dispatch(action, origin = ActionOrigin.GESTURE, expectedEpoch = expectedEpoch,
            sourceDeadlineMs = sourceDeadlineMs, protectTouchOwnership = true)
    }

    internal fun dispatchSupplementalGesture(action: AirAction, tuning: GestureTuning, expectedEpoch: Long,
        sourceDeadlineMs: Long, scanConfirmation: ScanConfirmation?) =
        dispatch(action, tuning, ActionOrigin.GESTURE, expectedEpoch, sourceDeadlineMs,
            protectTouchOwnership = true, scanConfirmation = scanConfirmation)

    private fun dispatch(action: AirAction, tuning: GestureTuning = GestureTuning(), origin: ActionOrigin,
        expectedEpoch: Long, sourceDeadlineMs: Long?, pointerTapContact: PointerTapContactEvidence? = null,
        protectTouchOwnership: Boolean = false, scanConfirmation: ScanConfirmation? = null,
        checkedTarget: VisibleHotspot? = null) {
        val settings = tuning.bounded()
        if (action == AirAction.NONE) return
        val feedbackId = AirRuntime.beginActionFeedback(action)
        fun recordOutcome(outcome: ActionDispatchOutcome) = AirRuntime.recordActionFeedback(outcome, feedbackId)
        val requestedHotspot = checkedTarget ?: visibleHotspot
        val launchesSelectedApp = action == AirAction.SELECT_ITEM || action == AirAction.SWIPE_RIGHT
        val requestedSearch = if (launchesSelectedApp) AppSearchActivity.active.get() else null
        val requestedSearchSelection = requestedSearch?.selectionRevision
        val requestedSelection = if (action.confirmsScreenTarget && requestedSearch == null)
            screenNavigator.drawnSelection() else null
        val diagnosticTarget = requestedHotspot?.takeIf { action.usesPointerTouch && it.epoch == expectedEpoch }?.point
        AergisDevLoop.openAction(feedbackId, SystemClock.uptimeMillis(), action.name,
            diagnosticTarget?.x ?: Float.NaN, diagnosticTarget?.y ?: Float.NaN,
            expectedEpoch, AirRuntime.state.value.inputEpoch, pointerTapContact)
        if (TestingTools.state.value.status == RecordingStatus.RECORDING) {
            TestingTools.event("action_requested", org.json.JSONObject().put("action", action.name)
                .put("target", DiagnosticFrameData.pointer(AirRuntime.pointerSnapshot())).put("epoch", expectedEpoch)
                .put("requestId", feedbackId).put("origin", origin.name)
                .put("contactFrameId", pointerTapContact?.frameId).put("owner", pointerTapContact?.owner)
                .put("visiblePixelX", requestedHotspot?.point?.x).put("visiblePixelY", requestedHotspot?.point?.y))
        }
        if (Build.VERSION.SDK_INT < action.minimumSdk) {
            recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
            return
        }
        fun sourceIsFresh() = sourceDeadlineMs == null || SystemClock.elapsedRealtime() <= sourceDeadlineMs
        fun selectionEvidenceValid(): Boolean {
            if (!scanConfirmationActive && requestedSelection?.timed != true && scanConfirmation == null) return true
            if (!scanNavigationAllowed()) return false
            return scanEvidence.accepts(scanConfirmation, requestedSelection, action, origin, expectedEpoch,
                SystemClock.elapsedRealtimeNanos())
        }
        fun denyDispatch(stage: String, reason: String) {
            recordOutcome(ActionDispatchOutcome.POLICY_DENIED)
            if (TestingTools.state.value.status == RecordingStatus.RECORDING) {
                TestingTools.event("dispatch_denial", org.json.JSONObject()
                    .put("requestId", feedbackId).put("action", action.name)
                    .put("stage", stage).put("reason", reason)
                    .put("expectedEpoch", expectedEpoch).put("observedEpoch", AirRuntime.actionEpoch)
                    .put("contactFrameId", pointerTapContact?.frameId)
                    .put("owner", pointerTapContact?.owner))
            }
        }
        if (!sourceIsFresh()) return denyDispatch("REQUEST", "SOURCE_EXPIRED")
        if (!isActionAllowed(action, expectedEpoch, origin)) return denyDispatch("REQUEST", "ACTION_GATE")
        if (protectTouchOwnership && nativeTouchInFlight) {
            recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
            return
        }
        val dispatchEpoch = expectedEpoch
        val pointerGeneration = checkedTarget?.generation ?: pointerCommandGeneration.get()
        // Gesture recognition runs off the main thread. Snapshot the target now;
        // otherwise a queued click can land wherever the cursor moved later.
        val display = screenSize()
        val target = if (action.usesPointerTouch) {
            requestedHotspot?.takeIf { it.epoch == dispatchEpoch }?.point ?: run {
                return denyDispatch("REQUEST", "HOTSPOT_MISSING_OR_WRONG_EPOCH")
            }
        } else display.map(.5f, .5f)
        val targetX = target.x
        val targetY = target.y
        mainHandler.post {
            currentFeedbackId = feedbackId
            // Safety state can change while this action waits for the main thread
            // (for example, after a disarm or protected-screen event). Check
            // again immediately before injecting instead of trusting the frame-time
            // decision above.
            if (!sourceIsFresh()) return@post denyDispatch("MAIN", "SOURCE_EXPIRED")
            if (!isActionAllowed(action, dispatchEpoch, origin)) return@post denyDispatch("MAIN", "ACTION_GATE")
            if (action.usesPointerTouch && pointerGeneration != pointerCommandGeneration.get()) {
                return@post denyDispatch("MAIN", "POINTER_GENERATION_CHANGED")
            }
            if (protectTouchOwnership && nativeTouchInFlight) {
                recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
                return@post
            }
            // A mapped drag toggle may only end its own mapped drag. A pinch
            // owns the stroke through the terminal callback, including pending UP.
            if (action == AirAction.POINTER_DRAG && precisionDrag.isBusy &&
                (origin == ActionOrigin.POINTER || dragOrigin != origin || !precisionDragActive)) {
                recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
                return@post
            }
            when (DragActionArbitration.decide(precisionDrag.isBusy, action)) {
                DragActionArbitration.Decision.ALLOW -> Unit
                DragActionArbitration.Decision.CANCEL_THEN_ALLOW -> {
                    // Global navigation is the escape route from an active native drag.
                    // Cancel the held stroke before requesting Back/Home/Recents/panels;
                    // do not let ordinary taps or scrolls compete with the drag.
                    // Keep the UI's native-drag state until Android acknowledges
                    // cancellation. If cancellation is rejected, ownership stays
                    // fail-closed rather than authorizing another injected touch.
                    precisionDrag.cancel()
                }
                DragActionArbitration.Decision.REJECT -> {
                    recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
                    return@post
                }
            }
            if (action.confirmsScreenTarget && boundedInput.isBusy) {
                recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
                return@post
            }
            val appSearch = AppSearchActivity.active.get()
            if (launchesSelectedApp &&
                (appSearch !== requestedSearch || appSearch?.selectionRevision != requestedSearchSelection)) {
                recordOutcome(ActionDispatchOutcome.POLICY_DENIED)
                return@post
            }
            if (appSearch?.control(action, ::recordOutcome) == true) return@post
            val nativeTouch = action.usesPointerTouch || action in setOf(AirAction.SCROLL_UP, AirAction.SCROLL_DOWN, AirAction.SWIPE_LEFT, AirAction.SWIPE_RIGHT)
            if (nativeTouch && boundedInput.isBusy) {
                recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
                return@post
            }
            if (action != AirAction.NEXT_ITEM && action != AirAction.PREVIOUS_ITEM && !action.confirmsScreenTarget) {
                clearScreenSelection("other_action")
            }
            if (nativeTouch) { coordinateInput = action.usesPointerTouch; nativeOrigin = origin }
            when (action) {
                AirAction.NONE, AirAction.ARM_MOTION -> Unit
                AirAction.PAUSE_CONTROL -> recordOutcome(if (GestureCaptureService.pauseControl())
                    ActionDispatchOutcome.COMPLETED else ActionDispatchOutcome.PLATFORM_UNAVAILABLE)
                AirAction.CALIBRATE_POINTER -> {
                    cancelPointerTouch()
                    PlatformActions(this, ::recordOutcome).execute(action)
                }
                AirAction.TOGGLE_POINTER -> {
                    val enabled = !AirRuntime.pointerEnabled
                    ActionMappingStore(this).setPointerEnabled(enabled)
                    AirRuntime.pointerEnabled = enabled // Revokes queued actions through the epoch.
                    cancelPointerTouch()
                    updatePointer(AirRuntime.pointerX, AirRuntime.pointerY, false)
                    recordOutcome(ActionDispatchOutcome.COMPLETED)
                }
                AirAction.NEXT_ITEM, AirAction.PREVIOUS_ITEM, AirAction.SELECT_ITEM,
                AirAction.ADJUST_SELECTED_UP, AirAction.ADJUST_SELECTED_DOWN -> {
                    val navigationEpoch = AirRuntime.state.value.selectionEpoch
                    if (action.confirmsScreenTarget && (requestedSelection?.epoch != navigationEpoch ||
                            screenNavigator.drawnSelection() != requestedSelection || !selectionEvidenceValid())) {
                        recordOutcome(if (requestedSelection == null) ActionDispatchOutcome.PLATFORM_UNAVAILABLE
                            else ActionDispatchOutcome.POLICY_DENIED)
                        return@post
                    }
                    val startScan = action == AirAction.NEXT_ITEM && scanConfirmationActive
                    if (startScan && !scanNavigationAllowed()) {
                        clearScreenSelection("scan_blocked_by_touch")
                        recordOutcome(ActionDispatchOutcome.PLATFORM_REJECTED)
                        return@post
                    }
                    val accepted = if (startScan) {
                        scanEvidence.revoke()
                        scanRefreshPending = false
                        val nowNs = SystemClock.elapsedRealtimeNanos()
                        scanDeadlineNs = nowNs + MAX_SCAN_NS
                        drawDeadlineNs = nowNs + DRAW_TIMEOUT_NS
                        screenNavigator.startScan(scanRoot(), navigationEpoch, feedbackId)
                    } else {
                        if (!action.confirmsScreenTarget) {
                            scanEvidence.revoke()
                            scanRefreshPending = false
                        }
                        val root = if (requestedSelection?.timed == true) scanRoot() else rootInActiveWindow
                        screenNavigator.perform(root, action, navigationEpoch, feedbackId,
                            includeAdjustables = !action.confirmsScreenTarget && rangeAdjustmentConfigured()) {
                            sourceIsFresh() && isActionAllowed(action, dispatchEpoch, origin) &&
                                AirRuntime.state.value.selectionEpoch == navigationEpoch &&
                                screenNavigator.drawnSelection() == requestedSelection && selectionEvidenceValid()
                        }
                    }
                    mainHandler.removeCallbacks(selectionGuard)
                    selectionEpoch = navigationEpoch
                    if (!screenNavigator.hasSelection) scanEvidence.revoke()
                    else mainHandler.postDelayed(selectionGuard, 50L)
                    if (accepted && action == AirAction.SELECT_ITEM) {
                        mainHandler.removeCallbacks(selectionActivationGuard)
                        mainHandler.postDelayed(selectionActivationGuard, 1001L)
                    }
                    recordOutcome(if (!accepted) ActionDispatchOutcome.PLATFORM_UNAVAILABLE
                        else if (action.confirmsScreenTarget) ActionDispatchOutcome.SUBMITTED else ActionDispatchOutcome.COMPLETED)
                }
                AirAction.FOCUS_NEXT, AirAction.FOCUS_PREVIOUS, AirAction.ACTIVATE_FOCUSED -> {
                    val accepted = runCatching { AccessibleNavigation.perform(rootInActiveWindow, action) }.getOrDefault(false)
                    recordOutcome(if (accepted) ActionDispatchOutcome.SUBMITTED else ActionDispatchOutcome.PLATFORM_REJECTED)
                }
                AirAction.POINTER_DRAG -> {
                    dragFeedbackId = feedbackId
                    if (!precisionDrag.isBusy) {
                        dragOrigin = origin
                        pinchDragActive = origin == ActionOrigin.POINTER
                        pinchDragEpoch = dispatchEpoch
                        pinchDragReleaseRequested = false
                        precisionDrag.update(target, false, dispatchEpoch, SystemClock.uptimeMillis())
                    }
                    precisionDragActive = !precisionDragActive
                    precisionDrag.update(target, precisionDragActive, dispatchEpoch, SystemClock.uptimeMillis())
                }
                AirAction.APP_SEARCH, AirAction.WEB_SEARCH, AirAction.WIFI_CONTROLS,
                AirAction.BLUETOOTH_SETTINGS, AirAction.ROTATION_TOGGLE -> PlatformActions(this, ::recordOutcome).execute(action)
                AirAction.SWIPE_LEFT -> performHorizontalSwipe(true, dispatchEpoch)
                AirAction.SWIPE_RIGHT -> performHorizontalSwipe(false, dispatchEpoch)
                AirAction.TAP -> performClickAt(targetX, targetY, dispatchEpoch)
                AirAction.DOUBLE_TAP -> performDoubleTapAt(targetX, targetY, dispatchEpoch)
                AirAction.BACK -> recordGlobalAction(GLOBAL_ACTION_BACK)
                AirAction.HOME -> recordGlobalAction(GLOBAL_ACTION_HOME)
                AirAction.RECENTS -> recordGlobalAction(GLOBAL_ACTION_RECENTS)
                AirAction.LONG_PRESS -> performLongPressAt(targetX, targetY, settings.longPressMs, dispatchEpoch)
                AirAction.SCROLL_UP -> performScroll(up = true, anchorX = targetX, anchorY = targetY, percent = settings.scrollPercent, epoch = dispatchEpoch)
                AirAction.SCROLL_DOWN -> performScroll(up = false, anchorX = targetX, anchorY = targetY, percent = settings.scrollPercent, epoch = dispatchEpoch)
                AirAction.NOTIFICATIONS -> recordGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                AirAction.QUICK_SETTINGS -> recordGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                AirAction.DISMISS_SHADE -> if (Build.VERSION.SDK_INT >= 31) recordGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                AirAction.SCREENSHOT -> if (Build.VERSION.SDK_INT >= 28) recordGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                AirAction.LOCK_SCREEN -> if (Build.VERSION.SDK_INT >= 28) recordGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                AirAction.VOLUME_UP -> adjustMediaVolume(AudioManager.ADJUST_RAISE, settings.volumeSteps)
                AirAction.VOLUME_DOWN -> adjustMediaVolume(AudioManager.ADJUST_LOWER, settings.volumeSteps)
                AirAction.MEDIA_PLAY_PAUSE -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                AirAction.MEDIA_NEXT -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                AirAction.MEDIA_PREVIOUS -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
        }
    }

    private fun isActionAllowed(action: AirAction, expectedEpoch: Long? = null, origin: ActionOrigin = ActionOrigin.GESTURE): Boolean {
        if (origin == ActionOrigin.POINTER && action == AirAction.POINTER_DRAG &&
            !ActionMappingStore(this).pointerDraggingEnabled()) return false
        return ActionDispatchGate.evaluate(
            action = action,
            expectedEpoch = expectedEpoch,
            currentEpoch = AirRuntime.actionEpoch,
            gesturesEnabled = AirRuntime.gesturesEnabled,
            controlMode = AirRuntime.controlMode,
            foregroundSafety = AirRuntime.state.value.foregroundContext.safety,
            origin = origin, pointerEnabled = AirRuntime.pointerEnabled,
            pointerClickingEnabled = AirRuntime.pointerClickingEnabled
        ).allowed
    }

    private fun performClickAt(x: Float, y: Float, epoch: Long) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0L,
                    ViewConfiguration.getTapTimeout().toLong().coerceAtLeast(40L)
                )
            )
            .build()
        dispatchGestureWithOutcome(gesture, epoch)
    }

    private fun performLongPressAt(x: Float, y: Float, durationMs: Long, epoch: Long) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        dispatchGestureWithOutcome(gesture, epoch)
    }

    private fun performDoubleTapAt(x: Float, y: Float, epoch: Long) {
        val path = Path().apply { moveTo(x, y) }
        val duration = ViewConfiguration.getTapTimeout().toLong().coerceAtLeast(40L)
        dispatchGestureWithOutcome(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .addStroke(GestureDescription.StrokeDescription(path, duration + DOUBLE_TAP_GAP_MS, duration))
            .build(), epoch)
    }

    private fun performScroll(up: Boolean, anchorX: Float, anchorY: Float, percent: Int, epoch: Long) {
        // Preserve existing swipe direction: an upward stroke advances content.
        // Semantic scrolling works on lists away from screen centre and avoids a
        // synthetic touch. Unsupported or ambiguous windows retain the bounded swipe.
        if (AccessibleScroll.perform(rootInActiveWindow, up)) {
            recordOutcome(ActionDispatchOutcome.SUBMITTED)
            return
        }
        val display = screenSize()
        val x = anchorX.coerceIn(0f, display.maxX)
        val centerY = anchorY.coerceIn(0f, display.maxY)
        val distance = (display.height * percent / 200f).coerceAtLeast(1f)
        val startY = if (up) centerY + distance else centerY - distance
        val endY = if (up) centerY - distance else centerY + distance
        val path = Path().apply {
            moveTo(x, startY.coerceIn(0f, display.maxY))
            lineTo(x, endY.coerceIn(0f, display.maxY))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, SCROLL_DURATION_MS))
            .build()
        dispatchGestureWithOutcome(gesture, epoch)
    }

    private fun performHorizontalSwipe(left: Boolean, epoch: Long) {
        val display = screenSize()
        val path = Path().apply {
            moveTo(display.maxX * if (left) .8f else .2f, display.maxY * .5f)
            lineTo(display.maxX * if (left) .2f else .8f, display.maxY * .5f)
        }
        dispatchGestureWithOutcome(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, SCROLL_DURATION_MS)).build(), epoch)
    }

    private fun adjustMediaVolume(direction: Int, steps: Int) {
        val result = runCatching {
            val audio = getSystemService(AUDIO_SERVICE) as AudioManager
            check(!audio.isVolumeFixed)
            repeat(steps) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI) }
        }
        recordOutcome(if (result.isSuccess) ActionDispatchOutcome.SUBMITTED
            else ActionDispatchOutcome.PLATFORM_REJECTED)
    }

    private fun sendMediaKey(keyCode: Int) {
        val result = runCatching {
            val audio = getSystemService(AUDIO_SERVICE) as AudioManager
            val now = SystemClock.uptimeMillis()
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
        // AudioManager acknowledges submission, not whether a player handled the key.
        recordOutcome(if (result.isSuccess) ActionDispatchOutcome.SUBMITTED
            else ActionDispatchOutcome.PLATFORM_REJECTED)
    }

    private fun recordGlobalAction(action: Int) {
        val accepted = performGlobalAction(action)
        recordOutcome(
            if (accepted) ActionDispatchOutcome.COMPLETED
            else ActionDispatchOutcome.PLATFORM_REJECTED
        )
    }

    private fun dispatchGestureWithOutcome(gesture: GestureDescription, epoch: Long) {
        val id = currentFeedbackId
        boundedInput.submit(gesture, epoch) { AirRuntime.recordActionFeedback(it, id) }
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): ScreenSize {
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return ScreenSize(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
    }

    private data class ScreenSize(val width: Float, val height: Float) {
        val maxX = (width - 1f).coerceAtLeast(0f)
        val maxY = (height - 1f).coerceAtLeast(0f)

        /** Display dimensions are exclusive; the cursor and injection share the last pixel. */
        fun map(x: Float, y: Float) = PointerCoordinateMapper.Point(
            x.coerceIn(0f, 1f) * maxX, y.coerceIn(0f, 1f) * maxY
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                physicalTouchInFlight = true
                if (scanConfirmationActive || screenNavigator.isScanning) clearScreenSelection("touch_interaction_started")
                return
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> {
                physicalTouchInFlight = false
                return
            }
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (screenNavigator.isScanning) {
                    val root = scanRoot()
                    val matches = screenNavigator.matchesScanWindow(root, AirRuntime.state.value.selectionEpoch)
                    recycleRoot(root)
                    if (!scanNavigationAllowed() || !matches) clearScreenSelection("scan_window_changed")
                }
                return
            }
        }
        screenNavigator.observe(event, AirRuntime.state.value.selectionEpoch)
        if (event.packageName?.toString() == packageName) {
            // Output-only feedback/highlight windows are not foreground app changes.
            // In particular, showing command feedback must not erase the chosen target.
            val active = rootInActiveWindow
            if (active == null) {
                // A package name on an event is not proof that our window is active.
                // During a window transition Android can temporarily return no root;
                // keep the foreground authority unknown rather than fail open as SAFE.
                clearScreenSelection("own_window_root_unavailable")
                AirRuntime.setForegroundContext(ForegroundContextState())
                return
            }
            val ownOverlayOverAnotherApp = active?.packageName?.toString()?.let { it != packageName } == true
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                active?.recycle()
            }
            if (ownOverlayOverAnotherApp) return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            clearScreenSelection("window_changed")
            AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(event.packageName, event.className))
        } else if ((scanConfirmationActive || screenNavigator.isScanning) &&
            (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED || event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)) {
            clearScreenSelection("other_interaction")
        } else if (screenNavigator.isScanning) {
            scanRefreshPending = true
        } else if (screenNavigator.hasSelection &&
            (selectionEpoch != AirRuntime.state.value.selectionEpoch || !selectionAllowed() ||
                !screenNavigator.refresh(rootInActiveWindow, AirRuntime.state.value.selectionEpoch))) {
            clearScreenSelection("selection_authority_changed")
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        clearScreenSelection("display_configuration_changed")
        screenNavigator.close()
        mainHandler.removeCallbacks(selectionActivationGuard)
        boundedInput.cancel()
        precisionDragActive = false
        pinchDragActive = false
        precisionDrag.cancel()
        visibleHotspot = null
        AirRuntime.invalidatePendingActions()
        AirRuntime.pointerInteraction = PointerInteractionPhase.IDLE
        trackingMirror?.reposition()
    }

    override fun onInterrupt() {
        feedbackOverlay?.close()
        mainHandler.removeCallbacksAndMessages(null)
        clearScreenSelection("accessibility_interrupted")
        physicalTouchInFlight = false
        screenNavigator.close()
        boundedInput.cancel()
        precisionDragActive = false
        pinchDragActive = false
        precisionDrag.cancel()
        visibleHotspot = null
        AirRuntime.pointerInteraction = PointerInteractionPhase.IDLE
        TestingTools.setMirror(false)
        updateScheduled.set(false)
        AirRuntime.controlMode = ControlMode.READY
        AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(null, null))
        mainHandler.post { pointerOverlay?.hide() }
    }

    override fun onDestroy() {
        scanSettings.unregister(scanSettingsListener)
        feedbackScope.cancel()
        feedbackOverlay?.close()
        feedbackOverlay = null
        mainHandler.removeCallbacksAndMessages(null)
        clearScreenSelection("accessibility_destroyed")
        physicalTouchInFlight = false
        screenNavigator.close()
        boundedInput.cancel()
        precisionDragActive = false
        pinchDragActive = false
        precisionDrag.cancel()
        visibleHotspot = null
        AirRuntime.pointerInteraction = PointerInteractionPhase.IDLE
        trackingMirror?.close()
        trackingMirror = null
        if (instance === this) instance = null
        updateScheduled.set(false)
        AirRuntime.controlMode = ControlMode.READY
        AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(null, null))
        pointerOverlay?.hide()
        pointerOverlay = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: AirAccessibilityService? = null
            private set

        fun enabled(): Boolean = instance != null

        private const val DOUBLE_TAP_GAP_MS = 120L
        private const val SCROLL_DURATION_MS = 280L
        private const val NS_PER_MS = 1_000_000L
        private const val DRAW_TIMEOUT_NS = 1_000L * NS_PER_MS
        private const val MAX_SCAN_NS = 60_000L * NS_PER_MS
    }
}
