package com.airgesture.control

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContinuousDiagnosticsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val recorder = ContinuousDiagnostics
    private val pool = FrameBufferPool()

    private fun await(condition: () -> Boolean) {
        repeat(1000) {
            if (condition()) return
            Thread.sleep(10)
        }
        fail(recorder.message)
    }

    private fun start() {
        AirRuntime.cameraReady = true
        TestingTools.setMirror(true)
        recorder.foreground = true
        recorder.start(context)
        await { recorder.ready }
    }

    // Two bright opposing fingertip silhouettes close, touch, then separate.
    private fun frame(gap: Int, rotation: Int = 0): CapturedCameraFrame {
        val lease = pool.acquire(160 * 120 * 4)!!
        val pixels = lease.buffer
        for (y in 0 until 120) for (x in 0 until 160) {
            val dx = (gap - kotlin.math.abs(x - 80)).coerceAtLeast(0)
            val dy = y - 60
            pixels.putInt(if (dx * dx + dy * dy < 12 * 12) -1 else 255)
        }
        pixels.flip()
        val ms = SystemClock.elapsedRealtime()
        return CapturedCameraFrame(RgbaFrameData(pixels, 160, 120, 640, 4, rotation, ms * 1000000, ""),
            SystemClock.uptimeMillis(), ms, lease)
    }

    @Test fun fastPinchSurvivesEmptyPrimaryResultsAndSkippedFrameInActualZip() {
        val factory = GestureRecognizerResult::class.java.getDeclaredMethod(
            "create", List::class.java, List::class.java, List::class.java, List::class.java, java.lang.Long.TYPE
        ).apply { isAccessible = true }
        val gaps = listOf(42, 28, 15, 10, 10, 18, 28, 42, 45)
        val mode = AirRuntime.controlMode
        start()
        try {
            gaps.forEachIndexed { i, gap ->
                SystemClock.sleep(if (i == 7) 132 else 33)
                frame(gap).use { frame ->
                    recorder.capture(frame, true)
                    if (i != 6) {
                        recorder.begin(frame)
                        val empty = emptyList<Any>()
                        val result = recorder.infer {
                            factory.invoke(null, empty, empty, empty, empty, frame.timestampNs / 1000000) as GestureRecognizerResult
                        }
                        TestingTools.onFrame(context, frame.data, result, frame.receivedUptimeMs, 0, JSONObject(), null)
                        recorder.end()
                    }
                }
                Thread.sleep(33)
            }
        } finally {
            recorder.stop("user")
            await { !recorder.busy }
            TestingTools.setMirror(false)
        }
        assertEquals(mode, AirRuntime.controlMode)
        val zip = File(recorder.saved!!, "bundle.zip")
        val output = File("build/reports/testing-tools/continuous.zip")
        output.parentFile.mkdirs()
        zip.copyTo(output, overwrite = true)
        ZipFile(zip).use { z ->
            fun bytes(name: String) = z.getInputStream(z.getEntry(name)).use { it.readBytes() }
            val movie = bytes("camera.mkv")
            val manifest = JSONObject(String(bytes("manifest.json")))
            assertEquals(manifest.toString(), 1, manifest.getInt("gaps"))
            val rows = String(bytes("timeline.jsonl")).lines().filter(String::isNotBlank).map(::JSONObject)
            val video = rows.filter { it.getString("kind") == "video" }
            assertEquals(gaps.size, video.size)
            assertTrue(rows.none { it.getString("kind") == "action_requested" })
            video.forEachIndexed { i, row ->
                assertEquals(33 * (i + 1) + if (i >= 7) 99 else 0, row.getInt("ms"))
                val offset = row.getInt("offset")
                val bmp = BitmapFactory.decodeByteArray(movie, offset, row.getInt("size"))
                assertEquals(gaps[i] < 12, Color.red(bmp.getPixel(79, 60)) > 128)
                val trace = rows.filter { it.optString("frameId") == row.getString("frameId") }
                val decision = trace.singleOrNull { it.getString("kind") == "decision" }
                if (i == 6) assertNull(decision) else {
                    assertEquals(0, decision!!.getJSONArray("hands").length())
                    assertEquals(0, trace.single { it.getString("kind") == "inference_end" }.getInt("handsDetected"))
                }
            }
        }
    }

    @Test fun unavailableCameraRotationAndInterruptedExport() {
        TestingTools.setMirror(true)
        AirRuntime.cameraReady = false
        recorder.foreground = true
        recorder.start(context)
        assertFalse(recorder.active)
        start()
        frame(30).use { recorder.capture(it, true) }
        frame(10, 90).use { recorder.capture(it, true) }
        await { !recorder.busy }
        val dir = recorder.saved!!
        assertTrue(File(dir, "manifest.json").readText().contains("rotation"))
        val zip = File(dir, "bundle.zip")
        assertTrue(zip.renameTo(File(dir, "bundle.tmp")))
        recorder.recover(context)
        await { zip.exists() }
        ZipFile(zip).use { assertNotNull(it.getEntry("camera.mkv")) }
        assertTrue(File(dir, "manifest.json").readText().contains("interrupted"))
        TestingTools.setMirror(false)
    }

    @Test fun storageAndDurationReserveSpaceForFinalization() {
        val mib = 1024L * 1024
        assertEquals("low storage", recorder.limitReason(128 * mib, 160 * mib, 100))
        assertEquals("time limit", recorder.limitReason(1, 200 * mib, 600000))
        assertEquals("size limit", recorder.limitReason(256 * mib, 500 * mib, 500))
        assertNull(recorder.limitReason(5 * mib, 200 * mib, 100))
    }

    @Test fun congestedWriterNeverBlocksCaptureAndReportsMissingFrames() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        start()
        try {
            recorder.decision {
                entered.countDown()
                resume.await(5, java.util.concurrent.TimeUnit.SECONDS)
                JSONObject().put("hands", org.json.JSONArray())
            }
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            repeat(8) {
                SystemClock.sleep(33)
                frame(30).use { recorder.capture(it, false) }
            }
            assertTrue(recorder.message.contains("overflow"))
        } finally {
            resume.countDown()
            TestingTools.setMirror(false)
            await { !recorder.busy }
        }
        val summary = JSONObject(File(recorder.saved!!, "manifest.json").readText())
        assertEquals(5, summary.getInt("drops"))
        assertEquals(3, summary.getInt("frames"))
        assertEquals(8, summary.getInt("arrivalOnlyFrames"))
        assertTrue(summary.getBoolean("partial"))
        assertEquals("mirror closed", summary.getString("reason"))
    }

    @Test fun backgroundAndLockFinalizeOnceAndPreserveOlderEvidence() {
        start()
        frame(30).use { recorder.capture(it, true) }
        recorder.stop("background")
        recorder.stop("user")
        await { !recorder.busy }
        val original = recorder.saved!!
        assertTrue(File(original, "manifest.json").readText().contains("background"))
        start()
        frame(10).use { recorder.capture(it, true) }
        val lock = context.getSystemService(android.app.KeyguardManager::class.java)
        org.robolectric.Shadows.shadowOf(lock).setKeyguardLocked(true)
        SystemClock.sleep(300)
        await { !recorder.busy }
        assertTrue(File(recorder.saved!!, "manifest.json").readText().contains("screen locked"))
        assertNotEquals(original, recorder.saved)
        assertTrue(File(original, "bundle.zip").exists())
        TestingTools.setMirror(false)
    }

    @Test fun recordingLeavesTapHoldLossAndCancellationPoliciesIntact() {
        start()
        try {
            frame(20).use { recorder.capture(it, true) }
            PinchTapDeliveryTest().apply {
                cadenceSweepSeparatesQuickReleaseFromContinuedContact()
                refitOrGapCannotProveSustainedContact()
                invalidGeometryInvalidTimestampAndMissingTipDropPending()
            }
            PrecisionDragControllerTest().acknowledgedCancellationIsIdempotent()
            assertTrue(recorder.active)
        } finally {
            TestingTools.setMirror(false)
            await { !recorder.busy }
        }
    }
}
