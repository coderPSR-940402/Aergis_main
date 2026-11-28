package com.airgesture.control
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.runtime.State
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
            GazeLab.offer(first, context, frame, 1000L, -1L, null)
            val worker = GazeLab::class.java.getDeclaredField("worker").apply { isAccessible = true }
            assertNull(worker.get(GazeLab))
        } finally {
            GazeLab.stopLab()
            GazeLab.stopCapture(second)
        }
    }

}
