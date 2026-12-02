package com.airgesture.control.gaze

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.Uri
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.airgesture.control.AirRuntime
import com.airgesture.control.BuildConfig
import com.airgesture.control.R
import com.airgesture.control.CalibrationGestureFrame
import com.airgesture.control.ControlMode
import com.airgesture.control.ForegroundSafety
import com.airgesture.control.GestureCaptureService
import com.airgesture.control.LivePointerMapper
import com.airgesture.control.PointerCalibrationStore
import com.airgesture.control.PointerCoordinateMapper.Point
import com.airgesture.control.PrecisionPointerFilter
import com.airgesture.control.VisionResultFreshnessPolicy
import com.airgesture.control.ui.*
import java.util.Locale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Optional, on-device gaze calibration and held-out validation.
 * Does not submit input, touch, selection, or AccessibilityService actions.
 */
class GazeLabActivity : ComponentActivity() {
    private companion object {
        const val TRIAL_TARGET_MS = 4_500L
    }

    private val fit = GazeCalibration()
    private val samples = ArrayList<GazeCalibration.Sample>()
    private val recent = ArrayList<GazeLab.Observation>()
    private val errors = ArrayList<GazeValidation.Error?>()
    private val exposureErrors = ArrayList<List<GazeValidation.Error>?>()
    private val unavailableReasons = ArrayList<String?>()
    private val targets = listOf(.15f, .5f, .85f).flatMap { y ->
        listOf(.15f, .5f, .85f).map { x -> x to y }
    }
    private val validationTargets = GazeValidation.targets + GazeValidation.confirmationTargets
    private val trialTargets = GazeValidation.confirmationTargets.take(5)
    private var calibrationCount by mutableIntStateOf(0)
    private var validationIndex by mutableIntStateOf(0)
    private var calibrated by mutableStateOf(false)
    private var complete by mutableStateOf(false)
    private var calibrationFailed by mutableStateOf(false)
    private var automatic by mutableStateOf(true)
    private var pace by mutableStateOf(GazeCapturePolicy.Pace.STANDARD)
    private var calibrationTargetTimedOut by mutableStateOf(false)
    private var comparison by mutableStateOf<ComparisonSession?>(null)
    private var comparisonIndex by mutableIntStateOf(0)
    private var comparisonResult by mutableStateOf<String?>(null)
    private var estimate by mutableStateOf<Pair<Float, Float>?>(null)
    private var statusText by mutableStateOf("")
    private var observedCount by mutableIntStateOf(0)
    private var resultText by mutableStateOf<String?>(null)
    private var cameraStarted by mutableStateOf(false)
    private var cameraRequestedAt by mutableStateOf<Long?>(null)
    private var permissionDenied by mutableStateOf(false)
    private var showExisting by mutableStateOf(false)
    private var restartAfterPause = false
    private var calibrationDisplay: GazeDisplay? = null
    private var targetShownAt: Long? = null
    private var targetGeometry: CanvasGeometry? = null
    private var empiricalRadius: Float? = null
    private var lastQualityMessage: String? = null
    private var lastSample = 0L
    private var active = false
    private var generation = 0L
    private var observing = false
    private lateinit var canvasView: View
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class ComparisonSession(val display: GazeDisplay, val model: GazeCalibration.Model,
        val radius: Float?, val actionEpoch: Long, val inputEpoch: Long, val mapper: LivePointerMapper,
        val filter: PrecisionPointerFilter = PrecisionPointerFilter(),
        val measure: GazeAimComparison = GazeAimComparison(display, radius),
        var handOwner: String? = null)

    private data class CanvasGeometry(val display: GazeDisplay, val left: Int, val top: Int,
        val width: Int, val height: Int) {
        fun fullPoint(target: Pair<Float, Float>) =
            (left + target.first * width) / display.width to (top + target.second * height) / display.height

        fun canvasPoint(full: Pair<Float, Float>) =
            (full.first * display.width - left) / width to (full.second * display.height - top) / height
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) startCamera()
        else statusText = getString(R.string.gaze_camera_permission_denied)
    }

    private val staleGuard = object : Runnable {
        override fun run() {
            if (!active) return
            val now = SystemClock.uptimeMillis()
            val ready = AirRuntime.running && AirRuntime.cameraReady
            if (cameraStarted && !ready) {
                cameraStarted = false
                if (comparison != null) endComparison("Camera interrupted. Restart the comparison when ready.")
                clearRecent()
                if (!complete && !showExisting && !calibrationFailed) {
                    if (samples.isNotEmpty()) resetLab(clearSaved = false)
                    statusText = getString(R.string.gaze_camera_interrupted)
                }
            }
            if (ready && !cameraStarted) {
                cameraStarted = true
                beginTarget()
            }
            if (ready) {
                cameraRequestedAt = null
            } else if (cameraRequestedAt?.let { now - it > 5_000L } == true) {
                cameraRequestedAt = null
                statusText = getString(R.string.gaze_camera_unavailable)
            }
            if (ready && now - lastSample > 350L) {
                estimate = null
                observedCount = 0
                canvasView.invalidate()
            }
            if (ready) expireTarget(now)
            comparison?.let { session ->
                if (!canCompare(session)) endComparison("Comparison interrupted. Start a new comparison when ready.")
                else if (ready && targetShownAt?.let { now - it >= TRIAL_TARGET_MS } == true) advanceComparison()
            }
            mainHandler.postDelayed(this, 150L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The lab never inherits permission to issue a gesture or click.
        AirRuntime.controlMode = ControlMode.READY
        cameraStarted = AirRuntime.running && AirRuntime.cameraReady
        showExisting = GazeLab.settings.value.display?.let { it == GazeDisplay.current(this) } == true
        statusText = if (showExisting) getString(R.string.gaze_existing_calibration)
            else getString(R.string.gaze_start_guidance)
        canvasView = object : View(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                canvas.drawColor(Color.rgb(7, 21, 34))
                val cx = width / 2f
                val cy = height / 2f
                paint.color = Color.rgb(43, 63, 86)
                paint.strokeWidth = 1.2f * resources.displayMetrics.density
                canvas.drawLine(cx, 0f, cx, height.toFloat(), paint)
                canvas.drawLine(0f, cy, width.toFloat(), cy, paint)
                val trial = comparison
                val target = if (trial != null) trialTargets[comparisonIndex].let { it.x to it.y }
                    else if (showExisting || calibrationFailed) null else if (calibrated) validationTargets.getOrNull(validationIndex)?.let { it.x to it.y }
                    else targets.getOrNull(calibrationCount)
                target?.let {
                    if (cameraStarted && !calibrationTargetTimedOut) {
                        val geometry = currentGeometry()
                        if (geometry != null && geometry != targetGeometry) {
                            if (trial != null && targetGeometry != null) {
                                post { endComparison("Canvas moved. Start a new comparison.") }
                                return
                            }
                            targetGeometry = geometry
                            targetShownAt = SystemClock.uptimeMillis()
                            recent.clear()
                            lastQualityMessage = null
                            if (trial != null && geometry.display == trial.display) {
                                val (x, y) = geometry.fullPoint(it)
                                trial.filter.reset()
                                trial.handOwner = null
                                trial.measure.startTarget(Point(x, y), targetShownAt!!)
                            }
                        }
                    }
                    paint.color = Color.rgb(246, 223, 112)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 3f * resources.displayMetrics.density
                    val x = it.first * width
                    val y = it.second * height
                    canvas.drawCircle(x, y, 15f * resources.displayMetrics.density, paint)
                    canvas.drawCircle(x, y, 5f * resources.displayMetrics.density, paint)
                    paint.style = Paint.Style.FILL
                }
                estimate?.let {
                    paint.color = Color.rgb(156, 206, 255)
                    canvas.drawCircle(it.first * width, it.second * height,
                        8f * resources.displayMetrics.density, paint)
                }
            }
        }
        setContent { AergisTheme { LabScreen() } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                AirRuntime.state.map { it.calibrationGesture }.distinctUntilChanged().collect(::observeComparisonHand)
            }
        }
    }

    @Composable
    private fun LabScreen() {
        val settings by GazeLab.settings.collectAsStateWithLifecycle()
        val canEnable = settings.display != null && settings.display == GazeDisplay.current(this)
        BoxWithConstraints(Modifier.fillMaxSize().background(AergisColors.Background).safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp)) {
            val areaHeight = maxHeight
            val showCanvas = comparison != null || (!complete && !showExisting && !calibrationFailed)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.gaze_lab_title), color = AergisColors.Text,
                            style = MaterialTheme.typography.headlineMedium)
                        Text(stringResource(R.string.gaze_lab_subtitle), color = AergisColors.Muted,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = ::finish, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.gaze_back))
                    }
                }
                AergisStatusChip(when {
                    comparison != null -> "Comparison ${comparisonIndex + 1}/${trialTargets.size}"
                    showExisting -> stringResource(R.string.gaze_status_calibrated)
                    calibrationFailed -> stringResource(R.string.gaze_status_restart)
                    complete -> stringResource(R.string.gaze_status_validation_complete)
                    calibrated -> if (validationIndex < GazeValidation.targets.size)
                        "Validation ${validationIndex + 1}/${GazeValidation.targets.size}"
                    else "Confirmation ${validationIndex - GazeValidation.targets.size + 1}/${GazeValidation.confirmationTargets.size}"
                    else -> "Calibration " + (calibrationCount + 1) + "/9"
                }, if (complete) AergisColors.Success else AergisColors.Purple)
                if (!cameraStarted && !calibrationFailed &&
                    (comparison != null || !complete && !showExisting || canEnable || fit.model != null)) {
                    AergisButton(::startCamera, Modifier.fillMaxWidth(),
                        enabled = cameraRequestedAt == null, primary = true) {
                        Text(stringResource(if (cameraRequestedAt == null) R.string.gaze_start_camera else R.string.gaze_starting_camera))
                    }
                    if (permissionDenied) TextButton(onClick = ::openCameraSettings) { Text(stringResource(R.string.gaze_open_app_settings)) }
                }
                if (showCanvas) Surface(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = AergisShapes.Card, color = AergisColors.Deep,
                    border = BorderStroke(1.dp, AergisColors.Outline)
                ) {
                    val description = stringResource(R.string.gaze_canvas_description)
                    val targetLabel = when {
                        comparison != null -> stringResource(R.string.gaze_target_number, comparisonIndex + 1, trialTargets.size)
                        calibrated -> validationTargets.getOrNull(validationIndex)?.label.orEmpty()
                        else -> stringResource(R.string.gaze_target_number, calibrationCount + 1, targets.size)
                    }
                    val canvasState = stringResource(R.string.gaze_canvas_state, statusText, targetLabel, observedCount,
                        stringResource(if (estimate == null) R.string.gaze_estimate_unavailable else R.string.gaze_estimate_available))
                    AndroidView(factory = { canvasView }, modifier = Modifier.fillMaxSize().semantics {
                        contentDescription = description
                        stateDescription = canvasState
                    })
                }
                val controlsHeight = if (showCanvas) Modifier.height(areaHeight * .42f)
                    else Modifier.heightIn(max = areaHeight * .75f)
                Column(Modifier.fillMaxWidth().then(controlsHeight)
                    .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AergisPanel {
                        Text(statusText, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium, color = AergisColors.Text)
                    }
                    if (comparison != null) {
                        Text("Cyan is hand-only aim. Look and point at each yellow target, then hold steady.",
                            color = AergisColors.Muted, style = MaterialTheme.typography.bodySmall)
                        AergisButton({ endComparison("Comparison stopped.") }, Modifier.fillMaxWidth()) {
                            Text("Stop comparison")
                        }
                    } else if (comparisonResult != null) {
                        Text(comparisonResult!!, color = AergisColors.Cyan, style = MaterialTheme.typography.bodySmall)
                        AergisButton(::copyComparison, Modifier.fillMaxWidth(), primary = true) { Text("Copy comparison report") }
                        TextButton(onClick = { comparisonResult = null }) { Text("Back to calibration summary") }
                    } else if (complete) {
                        Text(resultText ?: "Validation completed", color = AergisColors.Cyan,
                            style = MaterialTheme.typography.bodyMedium)
                        AergisButton(::copyResults, Modifier.fillMaxWidth(), primary = true) {
                            Text(stringResource(R.string.gaze_copy_report))
                        }
                    } else if (!showExisting && !calibrationFailed) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AergisButton({
                                if (calibrationTargetTimedOut) beginTarget() else capture(manual = true)
                            }, Modifier.weight(1f), enabled = cameraStarted) {
                                Text(when {
                                    calibrationTargetTimedOut -> "Retry target"
                                    calibrated -> "Validate point"
                                    else -> "Capture target"
                                })
                            }
                            AergisButton({ automatic = !automatic }, Modifier.weight(1f)) {
                                Text(stringResource(if (automatic) R.string.gaze_auto_on else R.string.gaze_auto_off))
                            }
                        }
                        AergisSettingRow("Extra time", "Allows a longer fixation window and slower eye samples.",
                            pace == GazeCapturePolicy.Pace.EXTRA_TIME) { slow ->
                            pace = if (slow) GazeCapturePolicy.Pace.EXTRA_TIME else GazeCapturePolicy.Pace.STANDARD
                            if (calibrationTargetTimedOut) beginTarget()
                        }
                        Text("Recent eye frames: $observedCount/${GazeCapturePolicy.MIN_SAMPLES}. " +
                            "Look at the yellow target. Cyan shows the estimate.",
                            color = AergisColors.Muted, style = MaterialTheme.typography.bodySmall, minLines = 2)
                    }
                    if (comparison == null && comparisonResult == null &&
                        (canEnable && showExisting || complete && fit.model != null)) {
                        AergisButton(::startComparison, Modifier.fillMaxWidth(), enabled = cameraStarted) {
                            Text("Compare hand and gaze")
                        }
                    }
                    if (canEnable && comparison == null && comparisonResult == null) {
                        AergisSettingRow(stringResource(R.string.gaze_assist), stringResource(R.string.gaze_assist_description),
                            settings.enabled, GazeLab::setEnabled)
                    }
                    if (comparison == null && comparisonResult == null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AergisButton({ resetLab() }, Modifier.weight(1f)) { Text(stringResource(R.string.gaze_restart)) }
                        AergisButton(::finish, Modifier.weight(1f)) { Text(stringResource(R.string.gaze_leave)) }
                    }
                    Text("Your hand controls movement and gestures. Calibration lasts for this session. " +
                        "Active diagnostics recordings can save camera samples.",
                        color = AergisColors.Muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    private fun copyResults() {
        if (!complete || errors.size != validationTargets.size) return
        val details = errors.mapIndexed { index, error ->
            val label = validationTargets[index].label
            val detail = if (error == null) "unavailable"
                else String.format(Locale.US, "%.1f%% (dx=%+.0fpx, dy=%+.0fpx)",
                    error.diagonalPercent, error.horizontalPx, error.verticalPx)
            val exposure = exposureErrors[index]
            val evidence = if (exposure == null) unavailableReasons[index] ?: "no usable fixation"
                else String.format(Locale.US, "worst exposure %.0fpx", exposure.maxOf { it.distancePx })
            val outside = index >= GazeValidation.targets.size && empiricalRadius != null &&
                calibrationDisplay?.let { GazeValidation.isCovered(it, empiricalRadius!!, exposure) } != true
            "$label: $detail ($evidence)" + if (outside) " outside envelope or unavailable" else ""
        }.joinToString("; ")
        val report = "Aergis Gaze Lab | build " + BuildConfig.VERSION_CODE +
            " | source " + BuildConfig.SOURCE_COMMIT +
            " | metric v3: pixel-weighted full-screen diagonal and short-edge envelope | " + (resultText ?: "") +
            " | held-out " + details + " | positive dx=right, positive dy=down"
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Aergis gaze validation", report))
        statusText = getString(R.string.gaze_report_copied)
    }

    private fun startComparison() {
        val display = GazeDisplay.current(this) ?: return
        val live = GazeLab.calibrationFor(display)
        val model = live?.model ?: fit.model?.takeIf { calibrationDisplay == display } ?: return
        val runtime = AirRuntime.state.value
        if (!cameraStarted || !runtime.cameraReady) {
            statusText = "Start the camera to begin the comparison."
            return
        }
        if (runtime.controlMode != ControlMode.READY || runtime.foregroundContext.safety != ForegroundSafety.SAFE) {
            statusText = "Enable Aergis accessibility in Control, then return to Gaze Lab."
            return
        }
        val store = PointerCalibrationStore(this)
        val profile = store.activeProfile(runtime.handPreference,
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE, runtime.pointerAnchor)
        comparison = ComparisonSession(display, model, live?.radius ?: empiricalRadius,
            runtime.actionEpoch, runtime.inputEpoch, LivePointerMapper { profile })
        comparisonResult = null
        comparisonIndex = 0
        clearRecent()
        statusText = "Point and look at each yellow target. The lab advances every few seconds."
        observeLab()
    }

    private fun canCompare(session: ComparisonSession): Boolean {
        val runtime = AirRuntime.state.value
        return active && runtime.cameraReady && runtime.controlMode == ControlMode.READY &&
            runtime.actionEpoch == session.actionEpoch && runtime.inputEpoch == session.inputEpoch &&
            runtime.foregroundContext.safety == ForegroundSafety.SAFE && GazeDisplay.current(this) == session.display
    }

    private fun observeComparisonHand(frame: CalibrationGestureFrame?) {
        val session = comparison ?: return
        val shownAt = targetShownAt ?: return
        val now = SystemClock.uptimeMillis()
        if (!canCompare(session) || frame == null || frame.epoch != session.actionEpoch ||
            frame.observedAtMs - shownAt !in VisionResultFreshnessPolicy.DEFAULT_MAX_AGE_MS until TRIAL_TARGET_MS ||
            now - frame.observedAtMs !in 0L..120L || frame.observedAtMs <= lastSample ||
            frame.owner.isBlank() || session.handOwner?.let { it != frame.owner } == true) return
        session.handOwner = frame.owner
        val point = session.mapper.map(frame.x, frame.y)
        val filtered = session.filter.update(point.x, point.y, frame.timestampMs)
        if (!session.filter.measurementTrusted) return
        lastSample = frame.observedAtMs
        session.measure.observeHand(filtered, frame.timestampMs, frame.observedAtMs, frame.owner)
        estimate = targetGeometry?.canvasPoint(filtered.x to filtered.y)
        canvasView.invalidate()
    }

    private fun advanceComparison() {
        val session = comparison ?: return
        session.measure.finishTarget()
        if (comparisonIndex + 1 < trialTargets.size) {
            comparisonIndex++
            clearRecent()
            return
        }
        val scores = session.measure.result()
        val means = if (scores.samples == 0) "No steady owned hand samples."
        else GazeAimComparison.Policy.entries.joinToString("\n") { policy ->
            val error = scores.meanErrorPx[policy]
            val usable = scores.usableSamples[policy] ?: 0
            if (error == null) "${policy.label}  Unavailable (n=$usable)"
            else String.format(Locale.getDefault(), "%s  %.1f px (n=%d)", policy.label, error, usable)
        }
        val coverage = if (session.radius == null) "Radius unavailable."
        else "${scores.outsideRadius} gaze estimates outside the radius."
        val health = GazeLab.pipelineHealthSnapshot()
        val pipeline = "Pipeline: ${health.admitted}/${health.offered} admitted, " +
            "${health.cadenceDropped} cadence-dropped, ${health.busyDropped} busy-dropped, " +
            "${health.lateResults} late, ${health.modelFailures} model failures, " +
            "${health.unusableResults} unusable, ${health.published} published."
        comparisonResult = "Mean target error\n$means\n\n${scores.samples} steady hand samples from " +
            "${scores.targets - scores.unavailableHandTargets}/${scores.targets} targets. " +
            "${scores.unavailableGaze} samples without fresh, stable gaze. " +
            "${scores.modeledEyeFrames}/${scores.eyeFrames} eye frames produced a model estimate. Gaze direction toward ${scores.toward}, " +
            "away ${scores.away}, neutral ${scores.neutral}. $coverage\n$pipeline"
        endComparison("Comparison complete. Each policy used the same hand path and gaze samples.")
    }

    private fun endComparison(status: String) {
        comparison = null
        clearRecent()
        stopObserving()
        statusText = status
    }

    private fun copyComparison() {
        val result = comparisonResult ?: return
        val report = "Aergis Gaze Lab comparison | build ${BuildConfig.VERSION_CODE} | source ${BuildConfig.SOURCE_COMMIT}" +
            "\nShared Precision hand filter and gaze fit. Lower hand gain scales displacement around each target's starting point." +
            "\n$result"
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Aergis gaze comparison", report))
        statusText = "Comparison report copied. No face images or landmarks included."
    }

    private fun openCameraSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun startCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        permissionDenied = false
        AirRuntime.controlMode = ControlMode.READY
        runCatching {
            // If the service exists but CameraX binding failed, restart that same session.
            if (AirRuntime.running && !AirRuntime.cameraReady) {
                stopService(Intent(this, GestureCaptureService::class.java))
            }
            ContextCompat.startForegroundService(
                this, Intent(this, GestureCaptureService::class.java))
        }.onSuccess {
            cameraRequestedAt = SystemClock.uptimeMillis()
            statusText = getString(R.string.gaze_camera_starting)
        }.onFailure {
            statusText = getString(R.string.gaze_camera_start_failed,
                it.message ?: getString(R.string.gaze_camera_start_failed_help))
        }
    }

    private fun currentGeometry(): CanvasGeometry? {
        if (canvasView.width <= 0 || canvasView.height <= 0) return null
        val display = GazeDisplay.current(this) ?: return null
        val location = IntArray(2)
        canvasView.getLocationOnScreen(location)
        return CanvasGeometry(display, location[0], location[1], canvasView.width, canvasView.height)
    }

    private fun clearRecent() {
        recent.clear()
        estimate = null
        observedCount = 0
        lastSample = 0L
        lastQualityMessage = null
        targetShownAt = null
        targetGeometry = null
        canvasView.invalidate()
    }

    private fun beginTarget() {
        calibrationTargetTimedOut = false
        clearRecent()
        if (!complete && cameraStarted) statusText = when {
            showExisting -> "Camera ready. Start a hand and gaze comparison."
            calibrated -> "Look steadily at ${validationTargets[validationIndex].label.lowercase(Locale.getDefault())}."
            else -> "Look steadily at target ${calibrationCount + 1} of ${targets.size}."
        }
    }

    private fun resetLab(clearSaved: Boolean = true) {
        if (clearSaved) GazeLab.clearCalibration()
        comparisonResult = null
        showExisting = false
        calibrationDisplay = null
        fit.fit(emptyList())
        samples.clear()
        errors.clear()
        exposureErrors.clear()
        unavailableReasons.clear()
        empiricalRadius = null
        calibrationCount = 0
        validationIndex = 0
        calibrated = false
        complete = false
        calibrationFailed = false
        resultText = null
        beginTarget()
        if (!cameraStarted) statusText = "Start camera capture and look at the yellow target."
        observeLab()
    }

    private fun expireTarget(now: Long): Boolean {
        val shownAt = targetShownAt ?: return false
        if (complete || showExisting || calibrationFailed || calibrationTargetTimedOut ||
            now - shownAt < pace.timeoutMs) return false
        val detail = lastQualityMessage ?: "No steady, fresh fixation."
        if (calibrated) recordValidation(null, null, detail)
        else {
            calibrationTargetTimedOut = true
            statusText = "Target timed out. $detail Use Retry target or Extra time."
        }
        return true
    }

    private fun capture(manual: Boolean) {
        if (showExisting || complete || calibrationFailed || calibrationTargetTimedOut || !active || !AirRuntime.cameraReady)
            return
        val shownAt = targetShownAt ?: return
        val geometry = targetGeometry ?: return
        val now = SystemClock.uptimeMillis()
        if (expireTarget(now)) return
        if (geometry != currentGeometry()) {
            canvasView.invalidate()
            return
        }
        val display = geometry.display
        if (calibrationDisplay != null && calibrationDisplay != display) {
            resetLab(clearSaved = false)
            statusText = getString(R.string.gaze_display_changed)
            return
        }
        val fixation = GazeCapturePolicy.fixation(recent, now, shownAt, pace, automatic = !manual)
        val posture = fixation?.posture
        if (fixation == null || posture == null) {
            if (manual) statusText = lastQualityMessage ?: "Hold your gaze on the target until five fresh eye frames arrive."
            return
        }
        calibrationDisplay = display
        val target = if (calibrated) validationTargets[validationIndex].let { it.x to it.y }
            else targets[calibrationCount]
        val (x, y) = geometry.fullPoint(target)
        if (calibrated) {
            fun measure(predicted: Pair<Float, Float>?): GazeValidation.Error? = predicted?.let {
                GazeValidation.measure(it.first, it.second, x, y, display.width.toFloat(), display.height.toFloat())
            }
            val error = measure(fit.estimate(fixation.features, posture))
            val exposure = fixation.exposures.map { measure(fit.estimate(it.features!!, it.posture)) }
            val usable = exposure.filterNotNull().takeIf { it.size == exposure.size && error != null }
            val reason = if (usable != null) null else if (fit.model?.acceptsPosture(posture) != true)
                "Head position outside calibration. Return to the distance and angle you used to calibrate."
            else "One or more estimates fell outside the calibrated range."
            recordValidation(error, usable, reason)
        } else {
            samples.add(GazeCalibration.Sample(fixation.features, x.toDouble(), y.toDouble(), posture))
            calibrationCount = samples.size
            if (samples.size == targets.size) {
                calibrated = fit.fit(samples)
                if (!calibrated) {
                    calibrationFailed = true
                    statusText = "Fit was unreliable. Restart with steady eyes and even lighting."
                    stopObserving()
                    return
                }
            }
            beginTarget()
        }
    }

    private fun recordValidation(error: GazeValidation.Error?, exposure: List<GazeValidation.Error>?, reason: String?) {
        val label = validationTargets[validationIndex].label
        errors.add(error)
        exposureErrors.add(exposure)
        unavailableReasons.add(reason)
        validationIndex++
        val firstSweepSize = GazeValidation.targets.size
        val display = calibrationDisplay ?: return
        if (validationIndex == firstSweepSize) empiricalRadius = GazeValidation.empiricalRadius(display, exposureErrors)
        if (validationIndex < validationTargets.size) {
            beginTarget()
            if (reason != null) statusText = "$label recorded with missing evidence. Look at ${validationTargets[validationIndex].label}."
            return
        }

        complete = true
        clearRecent()
        stopObserving()
        val summary = GazeValidation.summarizeAvailable(errors)
        val radius = empiricalRadius
        val confirmation = exposureErrors.drop(firstSweepSize)
        val covered = if (radius != null) confirmation.count { GazeValidation.isCovered(display, radius, it) } else null
        val envelope = if (covered == null) "No usable uncertainty radius."
        else String.format(Locale.getDefault(), "Radius %.0f px. Confirmation %d/%d covered.",
            radius!! * minOf(display.width, display.height), covered, confirmation.size)
        val accuracy = if (summary.measurableCount == 0) "No held-out estimate."
        else String.format(Locale.getDefault(), "Median %.1f%% of display diagonal; worst %.1f%% at %s.",
            summary.medianPercent!!, summary.worstPercent!!, validationTargets[summary.worstIndex!!].label)
        resultText = "%d/%d held-out estimates. %s %s".format(summary.measurableCount, errors.size, accuracy, envelope)
        val model = fit.model
        val qualified = model != null && radius != null && covered == confirmation.size &&
            GazeValidation.passesAssistCheck(errors.take(firstSweepSize)) &&
            GazeValidation.passesAssistCheck(errors.drop(firstSweepSize))
        if (qualified) {
            GazeLab.saveCalibration(display, GazeLab.QualifiedCalibration(model, radius))
            statusText = "Gaze assist is available for this posture and display. Turn it on before arming control."
        } else statusText = "Gaze assist is unavailable. Try again at a steady distance with even lighting."
    }

    override fun onResume() {
        super.onResume()
        AirRuntime.controlMode = ControlMode.READY
        active = true
        cameraStarted = AirRuntime.running && AirRuntime.cameraReady
        if (restartAfterPause) {
            resetLab(clearSaved = false)
            statusText = getString(R.string.gaze_calibration_interrupted)
            restartAfterPause = false
        }
        clearRecent()
        observeLab()
        mainHandler.post(staleGuard)
    }

    private fun observeLab() {
        if (!active || ((complete || calibrationFailed || showExisting) && comparison == null) || observing) return
        observing = true
        val token = ++generation
        GazeLab.startLab { observation -> runOnUiThread {
            if (!active || token != generation || !AirRuntime.cameraReady || calibrationTargetTimedOut)
                return@runOnUiThread
            val shownAt = targetShownAt ?: return@runOnUiThread
            val now = SystemClock.uptimeMillis()
            val trial = comparison
            if (trial != null) {
                if (!canCompare(trial) || observation.uptimeMs - shownAt !in 0L until TRIAL_TARGET_MS ||
                    now - observation.uptimeMs !in 0L..350L) return@runOnUiThread
                val point = observation.features?.let { trial.model.estimate(it, observation.posture) }
                trial.measure.observeGaze(point?.let { Point(it.first, it.second) }, observation.uptimeMs)
                return@runOnUiThread
            }
            if (observation.uptimeMs < shownAt || observation.uptimeMs <= lastSample || observation.uptimeMs > now)
                return@runOnUiThread
            lastSample = observation.uptimeMs
            recent.add(observation)
            while (recent.size > 18) recent.removeAt(0)
            if (observation.features == null) {
                observedCount = 0
                estimate = null
                lastQualityMessage = observation.message
                statusText = observation.message
            } else {
                observedCount = recent.takeLastWhile { it.features != null && now - it.uptimeMs <= pace.windowMs }
                    .size.coerceAtMost(GazeCapturePolicy.MIN_SAMPLES)
                val model = fit.model
                val full = model?.estimate(observation.features, observation.posture)
                estimate = full?.let { targetGeometry?.canvasPoint(it) }
                val rejection = when {
                    model?.acceptsPosture(observation.posture) == false -> "Return to your calibration distance and head angle."
                    model != null && full == null -> "Look at the target and keep both eyes clearly visible."
                    else -> null
                }
                lastQualityMessage = rejection
                statusText = rejection ?: if (calibrated)
                    "Look steadily at ${validationTargets[validationIndex].label.lowercase(Locale.getDefault())}."
                else "Look steadily at target ${calibrationCount + 1} of ${targets.size}."
                if (automatic) capture(manual = false)
            }
            canvasView.invalidate()
        } }
    }

    private fun stopObserving() {
        if (!observing) return
        observing = false
        generation++
        GazeLab.stopLab()
    }

    override fun onPause() {
        active = false
        if (comparison != null) endComparison("Comparison paused. Start a new comparison when ready.")
        stopObserving()
        mainHandler.removeCallbacks(staleGuard)
        restartAfterPause = !complete && !calibrationFailed && samples.isNotEmpty()
        clearRecent()
        super.onPause()
    }
}
