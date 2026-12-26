package com.airgesture.control

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import androidx.camera.camera2.interop.Camera2CameraInfo
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.SessionConfig
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.airgesture.control.gaze.GazeDisplay
import com.airgesture.control.gaze.GazeLab
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class GestureCaptureService : Service(), LifecycleOwner {
    private var executor: ExecutorService? = null
    private var captureExecutor: ExecutorService? = null
    private var frameProcessor: LatestFrameProcessor<CapturedCameraFrame>? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisCameraInfo: CameraInfo? = null
    private var visionEngine: GestureRecognitionEngine? = null
    private var analysis: ImageAnalysis? = null
    private var stopping = false
    private var foregroundStarted = false
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (!stopping && displayId == Display.DEFAULT_DISPLAY) updateCameraRotation()
        }
    }
    private val lifecycleRegistry = LifecycleRegistry(this)

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    @ExperimentalGetImage
    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        createChannel()
        val promotionFailure = try {
            startForeground(NOTIFICATION_ID, notification())
            null
        } catch (failure: SecurityException) {
            failure
        } catch (failure: IllegalStateException) {
            failure
        }
        if (promotionFailure != null) {
            Log.w("GestureCaptureService", "Android denied camera foreground promotion", promotionFailure)
            AirRuntime.visionError = getString(R.string.camera_start_rejected)
            stopSelf()
            return
        }
        foregroundStarted = true
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        executor = trackingExecutor("aergis-inference")
        captureExecutor = trackingExecutor("aergis-capture")
        AirRuntime.visionError = null
        AirRuntime.running = true
        AirRuntime.controlMode = ControlMode.READY
        val mappings = ActionMappingStore(this)
        AirRuntime.pointerEnabled = mappings.pointerEnabled()
        AirRuntime.pointerAnchor = mappings.pointerAnchor()
        AirRuntime.gesturesEnabled = mappings.gesturesEnabled()
        AirRuntime.pointerClickingEnabled = mappings.pointerClickingEnabled()
        AergisDevLoop.start(this)
        runCatching {
            visionEngine = GestureRecognitionEngine(this).apply {
                gazeDisplay = GazeDisplay.current(this@GestureCaptureService)
                gazeCaptureId = GazeLab.startCapture()
            }
        }
            .onFailure {
                AirRuntime.visionReady = false
                AirRuntime.visionError = it.message ?: it.javaClass.simpleName
            }
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        setupCamera()
    }

    // Capture must be explicitly started again after Android kills this process.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    private fun trackingExecutor(name: String): ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread({
            // Camera delivery and native work are interactive input, even while the
            // foreground app is busy. Set priority on the worker itself, including
            // any replacement thread created by the executor.
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
                .onFailure { Log.w("GestureCaptureService", "Interactive worker priority unavailable", it) }
            task.run()
        }, name)
    }

    @ExperimentalGetImage
    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun setupCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            AirRuntime.cameraReady = false
            return
        }
        val exec = executor ?: return
        val captureExec = captureExecutor ?: return
        val engine = visionEngine ?: return
        val input = CameraFrameInput()
        val processor = LatestFrameProcessor<CapturedCameraFrame>(exec, engine::analyze) {
            Log.e("GestureCaptureService", "Frame processing failed", it)
        }
        frameProcessor = processor
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (stopping) return@addListener
            runCatching {
                val provider = future.get()
                cameraProvider = provider
                val selector = CameraSelector.DEFAULT_FRONT_CAMERA
                val cameraInfo = selector.filter(provider.availableCameraInfos).first()
                analysisCameraInfo = cameraInfo
                val info = runCatching { Camera2CameraInfo.from(cameraInfo) }.getOrNull()
                // The legacy 960x540 target negotiated 1088x1088 on the A54.
                // Prefer a small 4:3 stream before spending work on RGBA conversion,
                // inference and diagnostic image copies. Keep device-compatible fallbacks.
                val resolutionSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(
                        Size(640, 480),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    ))
                    .build()
                val initialRotation = displayRotation()
                engine.expectedCameraRotationDegrees = cameraInfo.getSensorRotationDegrees(initialRotation)
                val useCase = CameraLatencyPolicy.builder(
                    runCatching { info?.getCameraCharacteristic(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) }.getOrNull(),
                    runCatching { info?.getCameraCharacteristic(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) }.getOrNull())
                    .setResolutionSelector(resolutionSelector)
                    .setTargetRotation(initialRotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis = useCase
                val order = ExposureOrder()
                var resolutionReported = false
                val analyzer = CameraAnalyzerExecutor(captureExec, android.os.SystemClock::uptimeMillis)
                var lastArrival: Long? = null
                var copyFailures = 0L
                useCase.setAnalyzer(analyzer) { image ->
                    val receivedUptime = android.os.SystemClock.uptimeMillis()
                    val receivedElapsed = android.os.SystemClock.elapsedRealtime()
                    val arrivalGap = lastArrival?.let { receivedUptime - it }
                    lastArrival = receivedUptime
                    val frame = try {
                        PipelineMetrics.shared.recordAnalyzerFrame(receivedUptime)
                        // Protect the newest pending frame before an older callback can replace it.
                        // UNKNOWN clocks retain the engine's session-specific uptime fallback.
                        if (order.shouldSkip(image.imageInfo.timestamp, engine.cameraTimestampsRealtime)) {
                            PipelineMetrics.shared.recordOutOfOrderSkip()
                            return@setAnalyzer
                        }
                        if (!resolutionReported) {
                            Log.i("GestureCaptureService", "Analysis frame: ${image.width}x${image.height}, rotation=${image.imageInfo.rotationDegrees}")
                            resolutionReported = true
                        }
                        input.capture(image, receivedUptime, receivedElapsed)
                    } catch (failure: Exception) {
                        Log.w("GestureCaptureService", "Camera frame copy failed", failure)
                        null
                    } finally {
                        image.close()
                    }
                    // Release CameraX before scheduling native work. New arrivals replace the
                    // waiting snapshot while the GPU/diagnostics worker finishes its active one.
                    if (frame == null) {
                        copyFailures++
                    } else {
                        order.copied(frame.timestampNs, receivedElapsed)
                        frame.analyzerQueueMs = analyzer.delayMs
                        frame.analyzerGapMs = arrivalGap
                        frame.copyFailures = copyFailures
                        frame.replacementsBeforeOffer = processor.replacements
                        frame.handoffUptimeMs = android.os.SystemClock.uptimeMillis()
                        processor.offer(frame)
                    }
                }
                val defaultSession = SessionConfig.Builder(useCase).build()
                engine.cameraTimestampsRealtime = runCatching {
                    Camera2CameraInfo.from(cameraInfo).getCameraCharacteristic(
                        CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE
                    ) == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
                }.getOrDefault(false)
                // Query this stream combination, not the sensor's unrestricted FPS list.
                // 60 FPS capture is a target; inference throughput is measured separately.
                val frameRate = runCatching {
                    TrackingFrameRate.select(cameraInfo.getSupportedFrameRateRanges(defaultSession))
                }.onFailure {
                    Log.w("GestureCaptureService", "Frame-rate query failed; using compatible camera defaults", it)
                }.getOrNull()
                if (frameRate == null) {
                    provider.bindToLifecycle(this, selector, useCase)
                } else {
                    val session = SessionConfig.Builder(useCase).setFrameRateRange(frameRate).build()
                    try {
                        provider.bindToLifecycle(this, selector, session)
                        Log.i("GestureCaptureService", "Requested analysis FPS: $frameRate")
                    } catch (unsupported: IllegalArgumentException) {
                        // Preserve capture on devices whose advertised combination cannot bind.
                        provider.unbind(useCase)
                        Log.w("GestureCaptureService", "Requested FPS could not bind; using camera defaults", unsupported)
                        provider.bindToLifecycle(this, selector, useCase)
                    }
                }
                AirRuntime.cameraReady = true
            }.onFailure {
                AirRuntime.cameraReady = false
                AirRuntime.visionError = it.message ?: it.javaClass.simpleName
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun displayRotation(): Int = getSystemService(DisplayManager::class.java)
        .getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

    private fun updateCameraRotation() {
        visionEngine?.gazeDisplay = GazeDisplay.current(this)
        val useCase = analysis ?: return
        val rotation = displayRotation()
        if (useCase.targetRotation != rotation) {
            visionEngine?.expectedCameraRotationDegrees = analysisCameraInfo?.getSensorRotationDegrees(rotation)
            AirRuntime.invalidatePendingActions()
            AirAccessibilityService.instance?.cancelPointerTouch()
            useCase.targetRotation = rotation
        }
    }

    override fun onDestroy() {
        stopping = true
        try {
            if (!foregroundStarted) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
                return
            }
            // Revoke output before any platform/native cleanup can fail or block.
            AirRuntime.controlMode = ControlMode.OFF
            AirRuntime.running = false
            AirRuntime.cameraReady = false
            AirRuntime.visionReady = false
            AirRuntime.handsDetected = 0
            AirRuntime.lastGesture = "None"
            AirRuntime.setPointerState(AirRuntime.pointerX, AirRuntime.pointerY, tracking = false)
            AirRuntime.gesturesEnabled = false

            val engine = visionEngine
            visionEngine = null
            cleanupCapture("stop recognition") { engine?.stop() }
            cleanupCapture("stop gaze") { engine?.gazeCaptureId?.let(GazeLab::stopCapture) }
            AirRuntime.visionError = null
            val processor = frameProcessor
            frameProcessor = null
            cleanupCapture("release pending frames") { processor?.close() }
            cleanupCapture("display listener") {
                getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
            }
            cleanupCapture("recording") { TestingTools.stop("Camera session stopped") }
            cleanupCapture("tracking mirror") { TestingTools.setMirror(false) }
            cleanupCapture("pause lifecycle") { lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
            cleanupCapture("stop lifecycle") { lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
            cleanupCapture("destroy lifecycle") { lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY) }

            val useCase = analysis
            val provider = cameraProvider
            analysis = null
            cameraProvider = null
            analysisCameraInfo = null
            cleanupCapture("clear analyzer") { useCase?.clearAnalyzer() }
            cleanupCapture("unbind camera") { useCase?.let { provider?.unbind(it) } }

            // A capture already copying can finish; the closed processor releases its late frame.
            val captureExec = captureExecutor
            captureExecutor = null
            cleanupCapture("capture worker shutdown") { captureExec?.shutdown() }

            // Native creation, inference and disposal remain on the original worker.
            // Never fall back to disposing a GPU model on the service/main thread.
            val exec = executor
            executor = null
            if (exec != null) {
                cleanupCapture("schedule native disposal") {
                    exec.execute { cleanupCapture("native disposal") { engine?.close() } }
                }
                // A rejected disposal task must not skip shutdown or the remaining cleanup.
                cleanupCapture("inference worker shutdown") { exec.shutdown() }
            }
            cleanupCapture("pointer overlay") { AirAccessibilityService.instance?.updatePointer(0f, 0f, false) }
            cleanupCapture("diagnostics") { AergisDevLoop.stop() }
        } finally {
            super.onDestroy()
        }
    }

    private fun cleanupCapture(step: String, cleanup: () -> Unit) {
        try { cleanup() }
        catch (failure: Exception) {
            Log.w("GestureCaptureService", "Capture cleanup failed: $step", failure)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        AergisDevLoop.checkpoint()
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Aergis", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notification(): Notification = Notification.Builder(this, CHANNEL_ID)
        .setContentTitle("Aergis active")
        .setContentText("Gesture capture and recognition are running")
        .setSmallIcon(android.R.drawable.ic_menu_view)
        .setOngoing(true)
        .addAction(notificationAction(ACTION_PAUSE, R.string.capture_notification_pause))
        .addAction(Notification.Action.Builder(null, getText(R.string.capture_notification_resume),
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_CONTROL)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE)).build())
        .addAction(notificationAction(ACTION_STOP, R.string.capture_notification_stop))
        .build()

    private fun notificationAction(action: String, label: Int): Notification.Action =
        Notification.Action.Builder(null, getText(label), PendingIntent.getBroadcast(this, 0,
            Intent(this, GestureCaptureNotificationReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE)).build()

    companion object {
        const val ACTION_START = "com.airgesture.control.START"
        const val ACTION_STOP = "com.airgesture.control.STOP"
        internal const val ACTION_PAUSE = "com.airgesture.control.PAUSE"
        private const val CHANNEL_ID = "aergis_capture"
        private const val NOTIFICATION_ID = 1001

        internal fun pauseControl(): Boolean {
            if (!AirRuntime.pauseArmedControl()) return false
            AirAccessibilityService.instance?.let { service ->
                service.cancelPointerTouch()
                service.updatePointer(0f, 0f, false)
            }
            return true
        }

        internal fun stopCapture(context: Context) {
            AirRuntime.controlMode = ControlMode.OFF
            AirAccessibilityService.instance?.updatePointer(0f, 0f, false)
            context.stopService(Intent(context, GestureCaptureService::class.java))
        }
    }
}

/** System notification actions can revoke authority without opening the app or starting capture. */
class GestureCaptureNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!AirRuntime.running) return
        when (intent.action) {
            GestureCaptureService.ACTION_PAUSE -> GestureCaptureService.pauseControl()
            GestureCaptureService.ACTION_STOP -> GestureCaptureService.stopCapture(context)
        }
    }
}
