package com.airgesture.control

import android.Manifest
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraStartRecoveryTest {
    @Test fun rejectedForegroundStartShowsAnErrorAndAllowsRetry() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
        val service = Robolectric.buildService(AirAccessibilityService::class.java).create()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val base = activity.baseContext
        val accessibility = AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
        accessibility.isAccessible = true
        accessibility.invoke(service.get())
        val startSession = MainActivity::class.java.getDeclaredMethod("startSession").apply { isAccessible = true }
        val error = MainActivity::class.java.getDeclaredField("sessionStartError\$delegate").apply { isAccessible = true }
        var rejection: RuntimeException? = null
        val cameraService = ComponentName(activity, GestureCaptureService::class.java)
        val controlledContext = object : ContextWrapper(base) {
            override fun startForegroundService(service: Intent): ComponentName {
                assertEquals(cameraService, service.component)
                rejection?.let { throw it }
                return cameraService
            }
        }
        ReflectionHelpers.setField(ContextWrapper::class.java, activity, "mBase", controlledContext)
        try {
            for (failure in listOf(
                IllegalStateException("Foreground start denied"),
                SecurityException("Camera grant changed")
            )) {
                rejection = failure
                startSession.invoke(activity)
                assertEquals(activity.getString(R.string.camera_start_rejected),
                    (error.get(activity) as androidx.compose.runtime.State<*>).value)
                assertFalse(AirRuntime.running)
                assertNotEquals(ControlMode.ARMED, AirRuntime.controlMode)

                rejection = null
                startSession.invoke(activity)
                assertNull((error.get(activity) as androidx.compose.runtime.State<*>).value)
            }
        } finally {
            ReflectionHelpers.setField(ContextWrapper::class.java, activity, "mBase", base)
            controller.pause().stop().destroy()
            service.destroy()
        }
    }
}
