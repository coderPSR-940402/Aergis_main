package com.airgesture.control

import android.os.Looper
import com.airgesture.control.practice.PracticeRuntime
import com.airgesture.control.practice.PracticeTrial
import com.google.mediapipe.formats.proto.ClassificationProto
import com.google.mediapipe.formats.proto.LandmarkProto
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PracticeEngineIntegrationTest {
    @Test fun ownedPracticeContactReachesUiWhilePlatformInputStaysDisarmed() {
        val context = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.running = true
        AirRuntime.cameraReady = true
        AirRuntime.controlMode = ControlMode.READY
        AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(context.packageName, "MainActivity"))
        val engine = GestureRecognitionEngine(context)
        try {
            val previousEpoch = AirRuntime.state.value.inputEpoch
            PracticeRuntime.start(PracticeTrial.THUMB_INDEX, context.packageName)
            assertNull(PracticeRuntime.captureTarget(previousEpoch))
            val practiceEpoch = AirRuntime.state.value.inputEpoch
            assertNotNull(PracticeRuntime.captureTarget(practiceEpoch))
            publish(engine, 1000, .60f, practiceEpoch)
            publish(engine, 1080, .52f, practiceEpoch)
            publish(engine, 1200, .52f, practiceEpoch)
            publish(engine, 1300, .60f, practiceEpoch)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, PracticeRuntime.state.value?.attempts)
            assertEquals(ControlMode.READY, AirRuntime.controlMode)
            assertFalse(AirRuntime.pointerTracking)
            val shadow = Shadows.shadowOf(service)
            assertTrue(shadow.gesturesDispatched.isEmpty())
            assertTrue(shadow.globalActionsPerformed.isEmpty())

            AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate("other.app", "OtherActivity"))
            assertNull(PracticeRuntime.captureTarget(AirRuntime.state.value.inputEpoch))
            assertNull(PracticeRuntime.state.value)
            AirRuntime.setForegroundContext(ForegroundContextPolicy.evaluate(context.packageName, "MainActivity"))
            assertNull(PracticeRuntime.captureTarget(AirRuntime.state.value.inputEpoch))
        } finally {
            PracticeRuntime.stop()
            engine.close()
            controller.destroy()
            AirRuntime.running = false
            AirRuntime.cameraReady = false
            AirRuntime.controlMode = ControlMode.OFF
            AirRuntime.setForegroundContext(ForegroundContextState())
        }
    }

    private fun publish(engine: GestureRecognitionEngine, timestamp: Long, index: Float, epoch: Long) {
        val landmarks = List(21) { i ->
            val (x, y) = when (i) {
                0 -> .5f to .68f
                4 -> .5f to .42f
                5 -> .42f to .48f
                8 -> index to .42f
                9 -> .5f to .48f
                12 -> .7f to .42f
                17 -> .58f to .48f
                else -> .5f to .5f
            }
            LandmarkProto.NormalizedLandmark.newBuilder().setX(x).setY(y).setZ(0f).build()
        }
        val hand = LandmarkProto.NormalizedLandmarkList.newBuilder().addAllLandmark(landmarks).build()
        val handedness = ClassificationProto.ClassificationList.newBuilder().addClassification(
            ClassificationProto.Classification.newBuilder().setScore(1f).setLabel("Left").build()
        ).build()
        val factory = GestureRecognizerResult::class.java.getDeclaredMethod("create", List::class.java,
            List::class.java, List::class.java, List::class.java, java.lang.Long.TYPE).apply { isAccessible = true }
        val result = factory.invoke(null, listOf(hand), emptyList<Any>(), listOf(handedness),
            emptyList<Any>(), timestamp) as GestureRecognizerResult
        GestureRecognitionEngine::class.java.getDeclaredMethod("publishWithAge", GestureRecognizerResult::class.java,
            java.lang.Long.TYPE, java.lang.Long.TYPE, java.lang.Integer.TYPE, java.lang.Long.TYPE,
            java.lang.Long.TYPE).apply { isAccessible = true }.invoke(engine, result, timestamp, timestamp, 0, 0L, epoch)
    }
}
