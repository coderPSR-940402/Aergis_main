package com.airgesture.control.gaze

import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.airgesture.control.AirRuntime
import com.airgesture.control.CameraCoordinateTransform
import com.airgesture.control.PointerCoordinateMapper.Point
import com.airgesture.control.R
import com.airgesture.control.RgbaFrameData
import com.google.mediapipe.framework.image.ByteBufferImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Opt-in consumers of copied frames from the app's one hand-camera session. */
internal object GazeLab {
    data class Observation(val features: DoubleArray?, val uptimeMs: Long, val message: String,
        val posture: GazeCalibration.Posture? = null)
    data class Settings(val display: GazeDisplay? = null, val enabled: Boolean = false)
    data class LiveContext(val display: GazeDisplay, val inputEpoch: Long, val actionEpoch: Long)
    data class QualifiedCalibration(val model: GazeCalibration.Model, val radius: Float)
    data class AssistEstimate(val point: Point, val radius: Float)

    private val mutableSettings = MutableStateFlow(Settings())
    val settings = mutableSettings.asStateFlow()
    private var calibration: QualifiedCalibration? = null
    @Volatile private var listener: ((Observation) -> Unit)? = null
    private var worker: Worker? = null
    private var liveContext: LiveContext? = null
    private var generation = 0L
    private var lastCaptureId = 0L
    private var captureId: Long? = null
    private var lastTrackedAt: Long? = null
    private val signal = LiveGazeSignal()
    private val pipelineHealth = GazePipelineHealth()

    // Retired models close in order on the same thread, including rapid lab/live transitions.
    private val executor = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            task.run()
        }, "AergisGaze")
    }.apply { allowCoreThreadTimeOut(true) }

    @Synchronized fun saveCalibration(display: GazeDisplay, candidate: QualifiedCalibration) {
        if (!candidate.radius.isFinite() || candidate.radius <= 0f || candidate.radius >= GazeAimAssist.NEARBY_RADIUS) return
        calibration = candidate
        mutableSettings.value = Settings(display)
        clearLive()
    }

    @Synchronized fun clearCalibration() {
        calibration = null
        mutableSettings.value = Settings()
        clearLive()
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        val previous = mutableSettings.value
        if (previous.display == null || previous.enabled == enabled) return
        mutableSettings.value = previous.copy(enabled = enabled)
        clearLive()
    }

    @Synchronized fun startLab(onObservation: (Observation) -> Unit) {
        listener = onObservation
        pipelineHealth.reset()
        clearLive()
    }

    @Synchronized fun stopLab() {
        listener = null
        clearLive()
    }

    @Synchronized fun startCapture(): Long {
        stopCapture(captureId)
        return (++lastCaptureId).also { captureId = it }
    }

    @Synchronized fun stopCapture(id: Long?) {
        if (captureId == null || captureId != id) return
        captureId = null
        setLiveContext(null)
        generation++
        retireWorker()
    }

    @Synchronized fun estimate(context: LiveContext, now: Long): AssistEstimate? {
        if (context != liveContext) return null
        val active = calibration ?: return null
        return signal.estimate(now)?.let { AssistEstimate(it, active.radius) }
    }

    @Synchronized fun calibrationFor(display: GazeDisplay): QualifiedCalibration? =
        calibration.takeIf { settings.value.display == display }

    @Synchronized fun signalSnapshot(context: LiveContext, now: Long): LiveGazeSignal.Snapshot? {
        if (context != liveContext) return null
        return signal.snapshot(now)
    }

    fun pipelineHealthSnapshot(): GazePipelineHealth.Snapshot = pipelineHealth.snapshot()

    fun offer(id: Long, context: Context, frame: RgbaFrameData, timestamp: Long, ageMs: Long,
        live: LiveContext?, handTracking: Boolean) {
        if (listener == null && !settings.value.enabled) return
        val session = synchronized(this) {
            if (captureId != id) return
            val settings = mutableSettings.value
            val activeLive = live?.takeIf { listener == null && settings.enabled && settings.display == it.display }
            setLiveContext(activeLive.takeIf { handTracking })
            val lab = listener != null
            if (!lab && activeLive == null) {
                retireWorker()
                return
            }
            // Keep an armed worker warm through brief hand dropout. Clearing its
            // context rejects in-flight results and stops copies until recovery.
            if (!lab && !handTracking) {
                if (lastTrackedAt?.let { timestamp - it >= 1_000L } == true) retireWorker()
                return
            }
            if (!lab) {
                lastTrackedAt = timestamp
                if (ageMs !in 0L..120L) {
                    pipelineHealth.invalidAge()
                    return
                }
            }
            val activeWorker = worker ?: Worker(context.applicationContext).also { worker = it }
            val token = generation
            Triple(activeWorker, token, if (lab) 140L else 150L)
        }
        session.first.offer(frame, timestamp, ageMs, session.second, session.third)
    }

    @Synchronized private fun mayStartWork(token: Long): Boolean {
        if (token != generation) return false
        val active = liveContext ?: return listener != null
        val runtime = AirRuntime.state.value
        return runtime.cameraReady && runtime.inputEpoch == active.inputEpoch &&
            runtime.actionEpoch == active.actionEpoch
    }

    private fun receive(token: Long, observation: Observation) {
        val callback = synchronized(this) {
            if (token != generation) return
            pipelineHealth.result(observation)
            val active = liveContext
            if (active != null) {
                val point = observation.features?.let { calibration?.model?.estimate(it, observation.posture) }
                    ?.let { Point(it.first, it.second) }
                signal.accept(point, observation.uptimeMs, active.display)
            }
            listener
        }
        callback?.invoke(observation)
    }

    private fun clearLive() {
        setLiveContext(null)
        generation++
        if (listener == null) retireWorker()
    }

    private fun setLiveContext(context: LiveContext?) {
        if (context == liveContext) return
        liveContext = context
        signal.clear()
        generation++
    }

    private fun retireWorker() {
        lastTrackedAt = null
        val previous = worker
        worker = null
        previous?.close()
    }

    private class Worker(val context: Context) {
        private val busy = AtomicBoolean(false)
        @Volatile private var closed = false
        @Volatile private var retryAt = 0L
        private var lastOffered = -1L
        private var copyBuffer: ByteBuffer? = null
        private var model: FaceLandmarker? = null

        fun offer(frame: RgbaFrameData, timestamp: Long, frameAgeMs: Long, token: Long, cadenceMs: Long) {
            val now = SystemClock.uptimeMillis()
            val capturedAt = GazeSampleClock.capturedAt(now, frameAgeMs) ?: run {
                GazeLab.pipelineHealth.invalidAge()
                return
            }
            GazeLab.pipelineHealth.offered()
            if (closed || now < retryAt || timestamp <= lastOffered) return
            if (lastOffered >= 0 && timestamp - lastOffered < cadenceMs) {
                GazeLab.pipelineHealth.cadenceDropped()
                return
            }
            if (!busy.compareAndSet(false, true)) {
                GazeLab.pipelineHealth.busyDropped()
                return
            }
            GazeLab.pipelineHealth.admitted()
            lastOffered = timestamp
            // Reuse one owned copy. It cannot be written while native inference holds it.
            val longest = maxOf(frame.width, frame.height, 256)
            val width = (frame.width * 256 / longest).coerceAtLeast(1)
            val height = (frame.height * 256 / longest).coerceAtLeast(1)
            val rotation = frame.rotationDegrees
            val size = width * height * 4
            val copy = copyBuffer?.takeIf { it.capacity() == size }
                ?: ByteBuffer.allocateDirect(size).also { copyBuffer = it }
            try {
                copy.clear()
                copy.order(frame.buffer.order())
                for (y in 0 until height) {
                    val row = (y * frame.height / height) * frame.rowStride
                    for (x in 0 until width) {
                        val source = row + (x * frame.width / width) * frame.pixelStride
                        copy.putInt(frame.buffer.getInt(source))
                    }
                }
                copy.rewind()
            } catch (_: RuntimeException) {
                busy.set(false)
                return
            }
            executor.execute {
                try {
                    if (closed || !mayStartWork(token)) return@execute
                    val task = model ?: FaceLandmarker.createFromOptions(context,
                        FaceLandmarker.FaceLandmarkerOptions.builder()
                            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                            .setRunningMode(RunningMode.VIDEO).setNumFaces(1)
                            .setMinFaceDetectionConfidence(.65f).setMinFacePresenceConfidence(.65f)
                            .setMinTrackingConfidence(.65f).build()).also { model = it }
                    val image = ByteBufferImageBuilder(copy, width, height, MPImage.IMAGE_FORMAT_RGBA).build()
                    val result = try { task.detectForVideo(image, ImageProcessingOptions.builder()
                        .setRotationDegrees(rotation).build(), timestamp) } finally { image.close() }
                    val faces = result.faceLandmarks()
                    val points = faces.singleOrNull()?.map {
                        CameraCoordinateTransform.toUpright(it.x(), it.y(), it.z(), rotation)
                    }
                    if (!closed) {
                        val observation = if (SystemClock.uptimeMillis() - capturedAt <= 350L) {
                            val aspect = CameraCoordinateTransform.uprightAspectRatio(width, height, rotation)
                            GazeFaceGeometry.observe(points, aspect, capturedAt)
                        } else Observation(null, capturedAt, "Eye sample arrived late. Try Extra time.")
                        receive(token, observation)
                    }
                } catch (failure: Throwable) {
                    if (failure !is RuntimeException && failure !is LinkageError) throw failure
                    retryAt = SystemClock.uptimeMillis() + 2000L
                    if (!closed) receive(token, Observation(null, capturedAt,
                        context.getString(R.string.gaze_model_unavailable)))
                } finally {
                    busy.set(false)
                }
            }
        }

        fun close() {
            closed = true
            executor.execute {
                runCatching { model?.close() }
                model = null
            }
        }
    }
}
