package com.airgesture.control

import android.content.Context
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35])
class GuidedCalibrationFlowTest {
    @Test fun gestureIntentStartsGuidedCaptureWithoutStartingCameraAndIsConsumedOnce() {
        val context = RuntimeEnvironment.getApplication() as Context
        val request = android.content.Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CALIBRATION)
        val controller = Robolectric.buildActivity(MainActivity::class.java, request).setup()
        try {
            val activity = controller.get()
            assertEquals(PointerCalibrationSession.State.COLLECTING, session(activity).state())
            assertEquals(ControlMode.READY, AirRuntime.controlMode)
            assertEquals(android.content.Intent.ACTION_MAIN, activity.intent.action)
            assertNull(org.robolectric.Shadows.shadowOf(activity).nextStartedService)
            AirRuntime.setRawPointerState(.2f, .2f, true)
            invoke(activity, "captureCalibrationSample")
            // Re-delivery of the consumed intent must not reset an in-progress draft.
            controller.newIntent(activity.intent)
            assertEquals(1, session(activity).sampleCount())
            controller.newIntent(android.content.Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CALIBRATION))
            assertEquals(0, session(activity).sampleCount())
            assertEquals(PointerCalibrationSession.State.COLLECTING, session(activity).state())
            assertFalse(PointerCalibrationStore(activity).enabled(anchor = PointerAnchor.PALM_CENTER))
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun recreationDoesNotReplayCalibrationOrOverwriteTheSavedProfile() {
        val context = RuntimeEnvironment.getApplication() as Context
        val original = PointerCalibrationProfile.COMFORTABLE_REACH
        PointerCalibrationStore(context).save(original, anchor = PointerAnchor.PALM_CENTER)
        val request = android.content.Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CALIBRATION)
        val controller = Robolectric.buildActivity(MainActivity::class.java, request).setup()
        try {
            controller.recreate()
            assertEquals(android.content.Intent.ACTION_MAIN, controller.get().intent.action)
            assertEquals(PointerCalibrationSession.State.IDLE, session(controller.get()).state())
            assertEquals(original, PointerCalibrationStore(context).profile(anchor = PointerAnchor.PALM_CENTER))
            assertNotEquals(ControlMode.ARMED, AirRuntime.controlMode)
        } finally { controller.pause().stop().destroy() }
    }

    @Before fun setup() {
        val context = RuntimeEnvironment.getApplication() as Context
        context.getSharedPreferences("aergis_calibration", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE).edit().clear().commit()
        AirRuntime.controlMode = ControlMode.READY
        AirRuntime.setRawPointerState(.5f, .5f, false)
    }

    @After fun cleanup() {
        AirRuntime.controlMode = ControlMode.OFF
        AirRuntime.setRawPointerState(.5f, .5f, false)
    }

    @Test fun startingCalibrationDisarmsActions() = withActivity { activity ->
        AirRuntime.controlMode = ControlMode.ARMED
        val epoch = AirRuntime.actionEpoch
        invoke(activity, "startCalibration")
        assertEquals(ControlMode.READY, AirRuntime.controlMode)
        assertTrue(AirRuntime.actionEpoch > epoch)
        assertEquals(PointerCalibrationSession.State.COLLECTING, session(activity).state())
    }

    @Test fun cancellingClearsDraftAndPreservesSavedProfile() = withActivity { activity ->
        val store = PointerCalibrationStore(activity)
        val original = PointerCalibrationProfile.COMFORTABLE_REACH
        assertTrue(store.save(original, anchor = PointerAnchor.PALM_CENTER))
        invoke(activity, "startCalibration")
        AirRuntime.setRawPointerState(.2f, .2f, true)
        invoke(activity, "captureCalibrationSample")
        assertEquals(1, session(activity).sampleCount())
        invoke(activity, "cancelCalibration")
        assertEquals(PointerCalibrationSession.State.IDLE, session(activity).state())
        assertEquals(0, session(activity).sampleCount())
        assertEquals(original, store.profile(anchor = PointerAnchor.PALM_CENTER))
        assertTrue(store.enabled(anchor = PointerAnchor.PALM_CENTER))
        assertNotEquals(ControlMode.ARMED, AirRuntime.controlMode)
    }

    @Test fun savingValidCornersClosesDraftWithoutRearming() = withActivity { activity ->
        invoke(activity, "startCalibration")
        for ((x, y) in listOf(.2f to .2f, .8f to .2f, .8f to .8f, .2f to .8f)) {
            AirRuntime.setRawPointerState(x, y, true)
            invoke(activity, "captureCalibrationSample")
        }
        invoke(activity, "completeCalibration")
        val store = PointerCalibrationStore(activity)
        assertTrue(store.enabled(anchor = PointerAnchor.PALM_CENTER))
        assertEquals(.2f, store.profile(anchor = PointerAnchor.PALM_CENTER).left, .0001f)
        assertEquals(.8f, store.profile(anchor = PointerAnchor.PALM_CENTER).bottom, .0001f)
        assertEquals(PointerCalibrationSession.State.IDLE, session(activity).state())
        assertNotEquals(ControlMode.ARMED, AirRuntime.controlMode)
    }

    @Test fun lostTrackingDoesNotAdvanceTheGuidedStep() = withActivity { activity ->
        invoke(activity, "startCalibration")
        invoke(activity, "captureCalibrationSample")
        assertEquals(0, session(activity).sampleCount())
        assertEquals(PointerCalibrationSession.State.COLLECTING, session(activity).state())
        assertFalse(PointerCalibrationStore(activity).enabled(anchor = PointerAnchor.PALM_CENTER))
    }

    @Test fun stalledCameraPointCannotAdvanceManualCalibration() = withActivity { activity ->
        invoke(activity, "startCalibration")
        AirRuntime.setRawPointerState(.2f, .2f, true)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(601))
        invoke(activity, "captureCalibrationSample")
        assertEquals(0, session(activity).sampleCount())
        AirRuntime.setRawPointerState(.3f, .3f, true)
        invoke(activity, "captureCalibrationSample")
        assertEquals(1, session(activity).sampleCount())
    }

    @Test fun changingHandClearsThePreviouslyTrackedManualSample() = withActivity { activity ->
        invoke(activity, "startCalibration")
        AirRuntime.setRawPointerState(.2f, .2f, true)
        val oldEpoch = AirRuntime.state.value.inputEpoch
        AirRuntime.handPreference = ControlHandPreference.LEFT
        try {
            invoke(activity, "captureCalibrationSample")
            assertEquals(0, session(activity).sampleCount())

            // A frame already on the worker must not restore the revoked sample.
            AirRuntime.setRawPointerState(.2f, .2f, true, oldEpoch,
                android.os.SystemClock.elapsedRealtime() + 600)
            invoke(activity, "captureCalibrationSample")
            assertEquals(0, session(activity).sampleCount())

            AirRuntime.setRawPointerState(.3f, .3f, true)
            invoke(activity, "captureCalibrationSample")
            assertEquals(1, session(activity).sampleCount())
        } finally {
            AirRuntime.handPreference = ControlHandPreference.EITHER
        }
    }

    @Test fun ownedFreshGesturesCaptureAndSaveOnlyAfterExplicitPalmConfirmation() = withActivity { activity ->
        AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(activity.packageName, MainActivity::class.java.name))
        invoke(activity, "startCalibration")
        val method = MainActivity::class.java.getDeclaredMethod("processCalibrationGesture", CalibrationGestureFrame::class.java).apply { isAccessible = true }
        // Camera REALTIME samples may be hours ahead of uptime after deep sleep.
        var time = android.os.SystemClock.uptimeMillis() + 3_600_000L
        fun frame(x: Float, y: Float, distance: Float = .7f, pose: String = "None") {
            time += 100
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100))
            method.invoke(activity, CalibrationGestureFrame(time, AirRuntime.actionEpoch, "Left:1", x, y, distance, 0f, pose,
                observedAtMs = android.os.SystemClock.uptimeMillis()))
        }
        for ((x,y) in listOf(.8f to .2f,.2f to .2f,.2f to .8f,.8f to .8f)) {
            repeat(5) { frame(x,y) }; frame(x,y,.1f)
        }
        assertEquals(4,session(activity).sampleCount())
        assertFalse(PointerCalibrationStore(activity).enabled(anchor = PointerAnchor.PALM_CENTER))
        repeat(11) { frame(.5f,.5f,pose="Open_Palm") }
        assertTrue(PointerCalibrationStore(activity).enabled(anchor = PointerAnchor.PALM_CENTER))
        assertEquals(PointerCalibrationSession.State.IDLE,session(activity).state())
        assertEquals(ControlMode.READY,AirRuntime.controlMode)
    }

    @Test fun cancellationUsesObservationUptimeAndRejectsExpiredOrFutureDelivery() = withActivity { activity ->
        AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(activity.packageName, MainActivity::class.java.name))
        val method = MainActivity::class.java.getDeclaredMethod("processCalibrationGesture", CalibrationGestureFrame::class.java).apply { isAccessible = true }
        for ((age, expected) in listOf(
            0L to PointerCalibrationSession.State.IDLE,
            351L to PointerCalibrationSession.State.COLLECTING,
            -1L to PointerCalibrationSession.State.COLLECTING
        )) {
            invoke(activity, "startCalibration")
            repeat(14) {
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100))
                val now = android.os.SystemClock.uptimeMillis()
                method.invoke(activity, CalibrationGestureFrame(now + 3_600_000L, AirRuntime.actionEpoch,
                    "Left:1", .5f, .5f, .7f, 0f, "Closed_Fist", observedAtMs = now - age))
            }
            assertEquals("Cancellation with observation age $age", expected, session(activity).state())
            assertFalse(PointerCalibrationStore(activity).enabled(anchor = PointerAnchor.PALM_CENTER))
        }
    }

    @Test fun wrongEpochAndStaleCalibrationGesturesCannotAdvance() = withActivity { activity ->
        invoke(activity,"startCalibration")
        val method = MainActivity::class.java.getDeclaredMethod("processCalibrationGesture", CalibrationGestureFrame::class.java).apply { isAccessible = true }
        val now = android.os.SystemClock.uptimeMillis()
        repeat(8) { method.invoke(activity, CalibrationGestureFrame(now,AirRuntime.actionEpoch-1,"Left:1",.8f,.2f,.1f,0f,"Open_Palm")) }
        assertEquals(0,session(activity).sampleCount())
        assertFalse(PointerCalibrationStore(activity).enabled(anchor = PointerAnchor.PALM_CENTER))
    }

    private fun invoke(activity: MainActivity, method: String) {
        MainActivity::class.java.getDeclaredMethod(method).apply { isAccessible = true }.invoke(activity)
    }

    private fun session(activity: MainActivity) = MainActivity::class.java
        .getDeclaredField("calibrationSession").apply { isAccessible = true }
        .get(activity) as PointerCalibrationSession

    private fun withActivity(block: (MainActivity) -> Unit) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try { block(controller.get()) } finally { controller.pause().stop().destroy() }
    }
}
