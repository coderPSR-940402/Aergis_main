package com.airgesture.control

import android.Manifest
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.hardware.display.DisplayManager
import androidx.camera.core.ImageAnalysis
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GestureCaptureLifecycleTest {
    @Test fun stoppingCaptureClearsThePreviousSessionError() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        val controller = Robolectric.buildService(GestureCaptureService::class.java).create()
        AirRuntime.visionError = "Camera bind failed"
        controller.destroy()
        assertFalse(AirRuntime.running)
        assertNull(AirRuntime.visionError)
    }

    @Test fun foregroundPromotionDenialStopsCleanlyAndClearsOnRetry() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        val controller = Robolectric.buildService(GestureCaptureService::class.java)
        val service = controller.get()
        val start = shadowOf(service)
        start.setThrowInStartForeground(SecurityException("Camera promotion denied"))

        controller.create()
        try {
            assertTrue(start.isStoppedBySelf)
            assertFalse(AirRuntime.running)
            assertFalse(AirRuntime.cameraReady)
            assertNull(field("executor").get(service))
            assertEquals(service.getString(R.string.camera_start_rejected), AirRuntime.visionError)
        } finally {
            controller.destroy()
        }
        assertEquals(service.getString(R.string.camera_start_rejected), AirRuntime.visionError)

        val retry = Robolectric.buildService(GestureCaptureService::class.java).create()
        try {
            assertTrue(AirRuntime.running)
            assertNull(AirRuntime.visionError)
        } finally {
            retry.destroy()
        }
    }

    @Test fun stopQueuesNativeDisposalAfterInferenceWithoutInterruptingIt() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        val controller = Robolectric.buildService(GestureCaptureService::class.java).create()
        val service = controller.get()
        val captureExecutor = field("captureExecutor").get(service) as java.util.concurrent.ExecutorService
        val executorField = field("executor")
        (executorField.get(service) as java.util.concurrent.ExecutorService).shutdown()
        val executor = QueuedExecutor()
        executorField.set(service, executor)
        val engine = field("visionEngine").get(service) as GestureRecognitionEngine
        var inferenceCompleted = false
        executor.execute { inferenceCompleted = true }
        controller.destroy()
        assertTrue("Capture worker must stop accepting camera callbacks", captureExecutor.isShutdown)
        assertTrue(executor.isShutdown)
        assertFalse("Do not interrupt native inference", executor.interrupted)
        assertEquals("Disposal must follow the pending inference", 2, executor.tasks.size)
        assertFalse(AirRuntime.running)
        assertFalse(AirRuntime.visionReady)
        // Simulate a new session starting before the old executor finishes draining.
        AirRuntime.visionReady = true
        AirRuntime.setPointerState(.25f, .75f, true)
        executor.tasks.removeFirst().run()
        assertTrue(inferenceCompleted)
        executor.tasks.removeFirst().run()
        assertTrue("Old disposal must not reset the new session", AirRuntime.visionReady)
        assertEquals(.25f, AirRuntime.pointerX, 0f)
        assertTrue(AirRuntime.pointerTracking)
        engine.close() // Idempotent native cleanup must also preserve the new session.
        assertTrue(AirRuntime.pointerTracking)
        AirRuntime.visionReady = false
        AirRuntime.setPointerState(.5f, .5f, false)
    }

    @Test fun stopDiscardsPendingCameraPixelsBeforeNativeDisposal() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        val controller = Robolectric.buildService(GestureCaptureService::class.java).create()
        val service = controller.get()
        val executorField = field("executor")
        (executorField.get(service) as java.util.concurrent.ExecutorService).shutdown()
        val executor = QueuedExecutor()
        executorField.set(service, executor)
        val pool = FrameBufferPool()
        val lease = pool.acquire(4)!!
        val frame = CapturedCameraFrame(
            RgbaFrameData(lease.buffer, 1, 1, 4, 4, 0, 1_000_000L, "[0,0][1,1]"),
            1L, 1L, lease
        )
        var consumed = false
        val processor = LatestFrameProcessor<CapturedCameraFrame>(executor, { consumed = true }, { throw it })
        field("frameProcessor").set(service, processor)
        processor.offer(frame)
        controller.destroy()
        val recycled = pool.acquire(4)!!
        assertSame("Pending pixels must be recycled on stop", lease.buffer, recycled.buffer)
        while (executor.tasks.isNotEmpty()) executor.tasks.removeFirst().run()
        assertFalse("A stopped session must not consume pending camera data", consumed)
        recycled.close()
    }

    @Test fun displayRotationUpdatesTheAnalysisUseCaseAndInvalidatesPendingActions() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        val controller = Robolectric.buildService(GestureCaptureService::class.java).create()
        val service = controller.get()
        val useCase = ImageAnalysis.Builder().setTargetRotation(Surface.ROTATION_0).build()
        field("analysis").set(service, useCase)
        try {
            val display = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            shadowOf(display).setRotation(Surface.ROTATION_90)
            val epoch = AirRuntime.actionEpoch
            val listener = field("displayListener").get(service) as DisplayManager.DisplayListener
            listener.onDisplayChanged(Display.DEFAULT_DISPLAY)
            assertEquals(Surface.ROTATION_90, useCase.targetRotation)
            assertTrue(AirRuntime.actionEpoch > epoch)
            shadowOf(display).setRotation(Surface.ROTATION_180)
            listener.onDisplayChanged(Display.DEFAULT_DISPLAY)
            assertEquals("180-degree changes also need camera rotation", Surface.ROTATION_180, useCase.targetRotation)
        } finally {
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }


    @Test fun rejectedNativeDisposalStillCompletesServiceTeardown() {
        verifyFailedWorkerTeardown(QueuedExecutor(rejectSubmission = true))
    }

    @Test fun failedWorkerShutdownStillClearsRuntimeAuthority() {
        verifyFailedWorkerTeardown(QueuedExecutor(failShutdown = true))
    }

    private fun verifyFailedWorkerTeardown(executor: QueuedExecutor) {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        val controller = Robolectric.buildService(GestureCaptureService::class.java).create()
        val service = controller.get()
        val capture = field("captureExecutor").get(service) as java.util.concurrent.ExecutorService
        (field("executor").get(service) as java.util.concurrent.ExecutorService).shutdown()
        field("executor").set(service, executor)
        AirRuntime.controlMode = ControlMode.ARMED
        controller.destroy()
        assertFalse(AirRuntime.running)
        assertFalse(AirRuntime.cameraReady)
        assertFalse(AirRuntime.visionReady)
        assertEquals(ControlMode.OFF, AirRuntime.controlMode)
        assertTrue(capture.isShutdown)
        assertTrue(executor.isShutdown)
        assertFalse("Native inference must never be interrupted", executor.interrupted)
        assertNull(field("executor").get(service))
        assertNull(field("captureExecutor").get(service))
        assertNull(field("visionEngine").get(service))
        while (executor.tasks.isNotEmpty()) executor.tasks.removeFirst().run()
    }

    private fun field(name: String) = GestureCaptureService::class.java.getDeclaredField(name).apply { isAccessible = true }

    private class QueuedExecutor(private val rejectSubmission: Boolean = false, private val failShutdown: Boolean = false) : AbstractExecutorService() {
        val tasks = ArrayDeque<Runnable>()
        var interrupted = false
        private var stopped = false
        override fun execute(command: Runnable) { if (rejectSubmission) throw java.util.concurrent.RejectedExecutionException("worker unavailable"); check(!stopped); tasks.addLast(command) }
        override fun shutdown() { stopped = true; if (failShutdown) error("shutdown unavailable") }
        override fun shutdownNow(): MutableList<Runnable> { interrupted = true; stopped = true; return tasks.toMutableList() }
        override fun isShutdown() = stopped
        override fun isTerminated() = stopped && tasks.isEmpty()
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = isTerminated
    }
}
