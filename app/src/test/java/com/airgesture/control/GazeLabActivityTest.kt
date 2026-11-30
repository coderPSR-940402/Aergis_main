package com.airgesture.control
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.runtime.State
import com.airgesture.control.gaze.GazeCalibration
import com.airgesture.control.gaze.GazeDisplay
import com.airgesture.control.gaze.GazeLab
import com.airgesture.control.gaze.GazeLabActivity
import java.nio.ByteBuffer
import org.robolectric.Shadows.shadowOf
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class GazeLabActivityTest {
    @Test fun labDisarmsActionsAndLeavingCannotRearmOrAlterHandCalibration() {
        AirRuntime.controlMode=ControlMode.ARMED
        AirRuntime.setPointerState(.25f,.75f,true)
        val controller=Robolectric.buildActivity(GazeLabActivity::class.java).create().start().resume()
        assertEquals(ControlMode.READY,AirRuntime.controlMode)
        assertEquals(.25f,AirRuntime.pointerX,0f)
        assertEquals(.75f,AirRuntime.pointerY,0f)
        controller.pause().stop().destroy()
        assertEquals(ControlMode.READY,AirRuntime.controlMode)
        AirRuntime.controlMode=ControlMode.OFF
    }
    @Test fun permissionDenialLeavesCameraStoppedAndStatusVisible() {
        val controller = Robolectric.buildActivity(GazeLabActivity::class.java).create().start().resume()
        val activity = controller.get()
        try {
            AirRuntime.running = false
            shadowOf(activity.application).denyPermissions(Manifest.permission.CAMERA)
            GazeLabActivity::class.java.getDeclaredMethod("startCamera")
                .apply { isAccessible = true }.invoke(activity)
            val request = shadowOf(activity).lastRequestedPermission
            assertArrayEquals(arrayOf(Manifest.permission.CAMERA), request.requestedPermissions)
            activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
                intArrayOf(PackageManager.PERMISSION_DENIED))
            val status = GazeLabActivity::class.java.getDeclaredField("statusText\$delegate")
                .apply { isAccessible = true }.get(activity) as State<*>
            assertTrue(status.value.toString().contains("permission denied"))
            assertFalse(AirRuntime.running)
            assertNull(shadowOf(activity).nextStartedService)
            assertEquals(ControlMode.READY, AirRuntime.controlMode)
        } finally {
            controller.pause().stop().destroy()
            AirRuntime.controlMode = ControlMode.OFF
        }
    }

    @Test fun anOldCameraOfferCannotRestartGazeAfterCaptureStops() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val first = GazeLab.startCapture()
        GazeLab.stopCapture(first)
        val second = GazeLab.startCapture()
        GazeLab.startLab { error("Retired camera must not publish") }
        try {
            val frame = RgbaFrameData(ByteBuffer.allocate(16), 2, 2, 8, 4, 0, 0L, "[0,0][2,2]")
            // An invalid age deliberately avoids invoking the native model in this host test.
            GazeLab.offer(first, context, frame, 1000L, -1L, null, handTracking = false)
            val worker = GazeLab::class.java.getDeclaredField("worker").apply { isAccessible = true }
            assertNull(worker.get(GazeLab))
        } finally {
            GazeLab.stopLab()
            GazeLab.stopCapture(second)
        }
    }

    @Test fun briefHandLossClearsGazeAndKeepsItsIdleWorkerUntilDisarm() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val capture = GazeLab.startCapture()
        val display = GazeDisplay(1000, 1600, 0)
        val model = GazeCalibration.Model(
            arrayOf(doubleArrayOf(.5, 0.0, 0.0, 0.0, 0.0), doubleArrayOf(.5, 0.0, 0.0, 0.0, 0.0)),
            List(4) { 0.0 to 1.0 })
        val ofWorker = GazeLab::class.java.getDeclaredField("worker").apply { isAccessible = true }
        val frame = RgbaFrameData(ByteBuffer.allocate(16), 2, 2, 8, 4, 0, 0L, "[0,0][2,2]")
        // An out-of-order timestamp leaves the worker initialized without invoking JNI.
        fun offer(liveContext: GazeLab.LiveContext?, handTracking: Boolean) =
            GazeLab.offer(capture, context, frame, -1L, 0L, liveContext, handTracking)
        val originalMode = AirRuntime.controlMode
        val originalCameraReady = AirRuntime.cameraReady
        try {
            AirRuntime.controlMode = ControlMode.ARMED
            AirRuntime.cameraReady = true
            val runtime = AirRuntime.state.value
            val live = GazeLab.LiveContext(display, runtime.inputEpoch, runtime.actionEpoch)
            GazeLab.saveCalibration(display, GazeLab.QualifiedCalibration(model, .04f))
            GazeLab.setEnabled(true)
            offer(live, false)
            assertNull(ofWorker.get(GazeLab))
            offer(live, true)
            val worker = requireNotNull(ofWorker.get(GazeLab))
            val generationField = GazeLab::class.java.getDeclaredField("generation").apply { isAccessible = true }
            val oldGeneration = generationField.getLong(GazeLab)
            val mayStart = GazeLab::class.java.getDeclaredMethod("mayStartWork", java.lang.Long.TYPE)
                .apply { isAccessible = true }
            assertEquals(true, mayStart.invoke(GazeLab, oldGeneration))
            val receive = GazeLab::class.java.getDeclaredMethod("receive",
                java.lang.Long.TYPE, GazeLab.Observation::class.java).apply { isAccessible = true }
            for (time in listOf(100L, 250L)) {
                receive.invoke(GazeLab, oldGeneration, GazeLab.Observation(DoubleArray(4), time, "Replay"))
            }
            assertNotNull(GazeLab.estimate(live, 251L))
            offer(live, false)
            assertSame(worker, ofWorker.get(GazeLab))
            assertNull(GazeLab.estimate(live, 252L))
            assertEquals(false, mayStart.invoke(GazeLab, oldGeneration))
            offer(live, true)
            assertSame(worker, ofWorker.get(GazeLab))
            for (time in listOf(300L, 450L)) {
                receive.invoke(GazeLab, oldGeneration, GazeLab.Observation(DoubleArray(4), time, "Late"))
            }
            assertNull(GazeLab.estimate(live, 451L))
            GazeLab.offer(capture, context, frame, 1_100L, 0L, live, handTracking = false)
            assertNull(ofWorker.get(GazeLab))
            offer(live, true)
            assertNotNull(ofWorker.get(GazeLab))
            val queuedGeneration = generationField.getLong(GazeLab)
            AirRuntime.controlMode = ControlMode.READY
            assertEquals(false, mayStart.invoke(GazeLab, queuedGeneration))
            offer(null, false)
            assertNull(ofWorker.get(GazeLab))
        } finally {
            GazeLab.clearCalibration()
            GazeLab.stopCapture(capture)
            AirRuntime.cameraReady = originalCameraReady
            AirRuntime.controlMode = originalMode
        }
    }

}
