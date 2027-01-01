package com.airgesture.control

import android.content.Context
import com.google.mediapipe.formats.proto.ClassificationProto
import com.google.mediapipe.formats.proto.LandmarkProto
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CalibrationEngineIntegrationTest {
    private lateinit var engine: GestureRecognitionEngine
    private lateinit var store: PointerCalibrationStore

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        context.getSharedPreferences("aergis_calibration", Context.MODE_PRIVATE).edit().clear().commit()
        store = PointerCalibrationStore(context)
        TestingTools.setFilterMode(PointerFilterMode.CURRENT)
        AirRuntime.pointerEnabled = true
        AirRuntime.pointerAnchor = PointerAnchor.INDEX_FINGERTIP
        AirRuntime.pointerClickingEnabled = true
        AirRuntime.gesturesEnabled = false
        AirRuntime.handPreference = ControlHandPreference.EITHER
        AirRuntime.controlMode = ControlMode.ARMED
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        engine = GestureRecognitionEngine(context)
    }

    @Test fun inferenceOptionsReuseStopsAtRotationBoundary() {
        val method = GestureRecognitionEngine::class.java.getDeclaredMethod(
            "optionsForRotation", Int::class.javaPrimitiveType).apply { isAccessible = true }
        val portrait = method.invoke(engine, 90)
        assertSame(portrait, method.invoke(engine, 90))
        val landscape = method.invoke(engine, 0)
        assertNotSame(portrait, landscape)
        assertSame(landscape, method.invoke(engine, 0))
    }

    @After
    fun tearDown() {
        engine.close()
        TestingTools.setFilterMode(PointerFilterMode.CURRENT)
        AirRuntime.controlMode = ControlMode.OFF
        AirRuntime.pointerEnabled = true
        AirRuntime.pointerAnchor = PointerAnchor.INDEX_FINGERTIP
        AirRuntime.pointerClickingEnabled = true
        AirRuntime.gesturesEnabled = true
        AirRuntime.setForegroundContext(ForegroundContextState())
    }

    @Test
    fun actualEngineUpdatesCalibrationAndDisableWhileRunning() {
        publish(hand(), 1000L)
        assertTrue(AirRuntime.pointerY < 0.8f)
        store.save(PointerCalibrationProfile(top = 0.15f, bottom = 0.65f))
        publish(hand(), 1033L)
        assertEquals(1f, AirRuntime.pointerY, 0.0001f)
        store.setEnabled(false)
        publish(hand(), 1066L)
        assertTrue(AirRuntime.pointerY < 0.8f)
        assertTrue(AirRuntime.pointerTracking)
    }

    @Test fun palmModeIgnoresIndexMotionAndUsesIndependentReachCalibration() {
        val selected = ActionMappingStore(RuntimeEnvironment.getApplication())
        assertEquals(PointerAnchor.PALM_CENTER, selected.pointerAnchor())
        try {
            selected.setPointerAnchor(PointerAnchor.PALM)
            assertEquals(PointerAnchor.PALM, ActionMappingStore(RuntimeEnvironment.getApplication()).pointerAnchor())
            val stationary = hand().toMutableList().apply {
                this[9] = NormalizedLandmark.create(.52f, .46f, 0f)
            }
            repeat(4) { publish(stationary, 1000L + it * 100L) }
            val first = AirRuntime.pointerSnapshot()
            assertTrue(first.tracking)
            assertEquals(.46f, AirRuntime.rawPointerSnapshot().y, .0001f)
            val curled = stationary.toMutableList().apply { this[8] = NormalizedLandmark.create(.44f, .58f, 0f) }
            repeat(4) { publish(curled, 1400L + it * 100L) }
            assertEquals(first, AirRuntime.pointerSnapshot())
            val translated = curled.map { NormalizedLandmark.create(it.x() + .04f, it.y(), it.z()) }
            repeat(4) { publish(translated, 1800L + it * 100L) }
            assertTrue(AirRuntime.pointerX < first.x - .01f)

            val calibrated = PointerCalibrationProfile(top = .10f, bottom = .45f)
            RuntimeEnvironment.getApplication()
                .getSharedPreferences("aergis_calibration", Context.MODE_PRIVATE).edit()
                .putString("pointer_profile_palm_either_portrait", PointerCalibrationProfileCodec.encode(calibrated))
                .putBoolean("pointer_profile_palm_either_portrait_enabled", true)
                .commit()
            assertNull(store.activeProfile(ControlHandPreference.EITHER, false, PointerAnchor.PALM))
            assertTrue(store.save(calibrated, anchor = PointerAnchor.PALM))
            assertFalse(store.hasValidProfile())
            assertEquals(calibrated, store.profile(anchor = PointerAnchor.PALM))
            AirRuntime.controlMode = ControlMode.READY
            publish(stationary, 2200L)
            assertEquals(.46f, requireNotNull(AirRuntime.state.value.calibrationGesture).y, .0001f)
            val oldEpoch = AirRuntime.actionEpoch
            selected.setPointerAnchor(PointerAnchor.INDEX_FINGERTIP)
            assertTrue(AirRuntime.actionEpoch > oldEpoch)
            assertNull(AirRuntime.state.value.calibrationGesture)
            publish(stationary, 2300L)
            assertEquals(.65f, requireNotNull(AirRuntime.state.value.calibrationGesture).y, .0001f)
        } finally {
            selected.setPointerAnchor(PointerAnchor.INDEX_FINGERTIP)
        }
    }

    @Test fun centerTracksWristAndKnucklesIndependentlyOfFingertips() {
        AirRuntime.pointerAnchor = PointerAnchor.PALM_CENTER
        val sample = hand().toMutableList().apply {
            this[0] = NormalizedLandmark.create(.52f, .80f, 0f)
            this[9] = NormalizedLandmark.create(.48f, .42f, 0f)
            this[13] = NormalizedLandmark.create(.56f, .46f, 0f)
        }
        repeat(4) { publish(sample, 1000L + it * 100L) }
        assertEquals(.515f, AirRuntime.rawPointerSnapshot().x, .0001f)
        assertEquals(.635f, AirRuntime.rawPointerSnapshot().y, .0001f)
        sample[8] = sample[12]
        publish(sample, 1400L)
        assertEquals(.635f, AirRuntime.rawPointerSnapshot().y, .0001f)
        val profile = PointerCalibrationProfile(top = .10f, bottom = .45f)
        assertTrue(store.save(profile, anchor = PointerAnchor.PALM))
        assertNull(store.activeProfile(ControlHandPreference.EITHER, false, PointerAnchor.PALM_CENTER))
    }

    @Test fun centerClicksOnlyOnIndexMiddleClosureAndRearmsAfterOpening() {
        withMappedBackService { shadow ->
            AirRuntime.pointerAnchor = PointerAnchor.PALM_CENTER
            AirRuntime.gesturesEnabled = false
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            var time = 1000L
            fun frames(points: List<NormalizedLandmark>, count: Int = 4) {
                repeat(count) {
                    publish(points, time)
                    time += 100L
                    looper.idle()
                }
            }
            val open = hand().toMutableList().apply { this[8] = NormalizedLandmark.create(.42f, .65f, 0f) }
            val near = open.toMutableList().apply { this[8] = NormalizedLandmark.create(.51f, .65f, 0f) }
            frames(near)
            frames(open)
            val target = AirRuntime.pointerSnapshot()
            frames(open.toMutableList().apply { this[4] = this[12] })
            frames(near.toMutableList().apply { this[8] = NormalizedLandmark.create(.55f, .65f, -.12f) })
            assertTrue(shadow.gesturesDispatched.isEmpty())
            frames(open)
            frames(near, 6)
            val tap = shadow.gesturesDispatched.single()
            assertFalse(tap.description().getStroke(0).willContinue())
            assertEquals(target.x, AirRuntime.pointerX, .0001f)
            assertEquals(target.y, AirRuntime.pointerY, .0001f)
            tap.callback()!!.onCompleted(tap.description())
            frames(near)
            assertEquals(1, shadow.gesturesDispatched.size)
            frames(open)
            frames(near)
            assertEquals(2, shadow.gesturesDispatched.size)
        }
    }

    @Test fun centerCanPickUpMoveAndReleaseWithIndexAndMiddle() {
        AirRuntime.pointerAnchor = PointerAnchor.PALM_CENTER
        assertHeldPinchPicksUpMovesAndDropsWithoutExtraTap()
    }

    @Test fun palmModeCanDragWithTheExistingThumbMiddlePinch() {
        AirRuntime.pointerAnchor = PointerAnchor.PALM
        assertHeldPinchPicksUpMovesAndDropsWithoutExtraTap()
    }

    @Test fun palmModeKeepsMappedContactWhenAnUnrelatedKnuckleLeavesFrame() {
        AirRuntime.pointerAnchor = PointerAnchor.PALM
        withMappedBackService { shadow ->
            val mappings = ActionMappingStore(RuntimeEnvironment.getApplication())
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand().toMutableList().apply {
                this[12] = NormalizedLandmark.create(.64f, .65f, 0f)
            }
            val clipped = open.toMutableList().apply {
                this[13] = NormalizedLandmark.create(.55f, -.05f, 0f)
            }
            val closed = clipped.toMutableList().apply {
                this[4] = NormalizedLandmark.create(.51f, .65f, 0f)
            }
            try {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.HOME)
                repeat(4) { publish(open, 1000L + it * 70L); looper.idle() }
                repeat(4) { publish(closed, 1280L + it * 70L); looper.idle() }
                assertTrue(shadow.globalActionsPerformed.isEmpty())
                repeat(4) { publish(clipped, 1560L + it * 70L); looper.idle() }
                assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME),
                    shadow.globalActionsPerformed)
                assertTrue(AirRuntime.pointerTracking)
                assertTrue(shadow.gesturesDispatched.isEmpty())
            } finally {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.NONE)
            }
        }
    }

    @Test fun palmModeDoesNotFollowVisibleFingertipOrClickWhenLandmark9IsLost() {
        AirRuntime.pointerAnchor = PointerAnchor.PALM
        withMappedBackService { shadow ->
            AirRuntime.gesturesEnabled = false
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand()
            repeat(4) { publishTipImage(open, 1000L + it * 33L, 0); looper.idle() }
            val acquired = AirRuntime.pointerSnapshot()
            assertTrue(acquired.tracking)
            val epoch = AirRuntime.actionEpoch

            val partialPinch = open.toMutableList().apply {
                this[9] = NormalizedLandmark.create(.5f, 1.1f, 0f)
                this[4] = NormalizedLandmark.create(.56f, .65f, 0f)
                this[8] = NormalizedLandmark.create(.6f, .65f, 0f)
            }
            publishTipImage(partialPinch, 1132L, 12)
            looper.idle()
            assertEquals(PointerFeedback.COASTING, AirRuntime.pointerFeedback)
            assertFalse(AirRuntime.pointerTracking)
            assertEquals(acquired.x, AirRuntime.pointerX, 0f)
            assertEquals(acquired.y, AirRuntime.pointerY, 0f)
            assertTrue(AirRuntime.actionEpoch > epoch)

            val recovered = open.map { NormalizedLandmark.create(it.x() + .12f, it.y(), it.z()) }
            publishTipImage(recovered, 1165L, 14)
            looper.idle()
            assertTrue(AirRuntime.pointerTracking)
            assertTrue(acquired.x - AirRuntime.pointerX in .001f.. .0401f)
            assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
            assertTrue(shadow.gesturesDispatched.isEmpty())
            assertTrue(shadow.globalActionsPerformed.isEmpty())
        }
    }

    @Test fun actualArmedMotionDispatchesOneConfiguredAction() = assertConfiguredRightMotion(pointerEnabled = true)

    @Test fun actualArmedMotionDispatchesOneConfiguredActionWithPointerOff() =
        assertConfiguredRightMotion(pointerEnabled = false)

    @Test fun alternateContactRemainsUnassignedUntilMappedAndDispatchesOnceOnRelease() {
        withMappedBackService { shadow ->
            val context = RuntimeEnvironment.getApplication()
            val mappings = ActionMappingStore(context)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            AirRuntime.pointerEnabled = false
            val open = hand().toMutableList().apply { this[12] = NormalizedLandmark.create(.64f, .65f, 0f) }
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.51f, .65f, 0f) }
            fun perform(start: Long) {
                repeat(4) { publish(open, start + it * 70L); looper.idle() }
                repeat(4) { publish(closed, start + 280L + it * 70L); looper.idle() }
                assertTrue(shadow.globalActionsPerformed.isEmpty())
                repeat(4) { publish(open, start + 560L + it * 70L); looper.idle() }
            }
            perform(1000L)
            assertTrue(shadow.globalActionsPerformed.isEmpty())
            try {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.HOME)
                perform(1900L)
                assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME),
                    shadow.globalActionsPerformed)
                assertTrue(shadow.gesturesDispatched.isEmpty())
            } finally {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.NONE)
            }
        }
    }

    @Test fun alternateCoordinateContactKeepsTheDisplayedTargetUntilRelease() {
        withMappedBackService { shadow ->
            val context = RuntimeEnvironment.getApplication()
            val mappings = ActionMappingStore(context)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand().toMutableList().apply { this[12] = NormalizedLandmark.create(.65f, .65f, 0f) }
            val closed = open.toMutableList().apply {
                this[4] = NormalizedLandmark.create(.545f, .65f, 0f)
                this[8] = NormalizedLandmark.create(.54f, .65f, 0f)
            }
            try {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.TAP)
                repeat(5) { publish(open, 1000L + it * 70L); looper.idle() }
                val before = AirRuntime.pointerSnapshot()
                repeat(4) {
                    publish(closed, 1350L + it * 70L); looper.idle()
                    assertEquals(before.x, AirRuntime.pointerX, .001f)
                }
                assertTrue(shadow.gesturesDispatched.isEmpty())
                publish(open, 1630L); looper.idle()
                assertEquals(1, shadow.gesturesDispatched.size)
            } finally {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.NONE)
            }
        }
    }

    @Test fun alternateContactCannotBorrowAVisibleHotspotAfterOnset() {
        withMappedBackService { shadow ->
            val mappings = ActionMappingStore(RuntimeEnvironment.getApplication())
            val service = checkNotNull(AirAccessibilityService.instance)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand().toMutableList().apply { this[12] = NormalizedLandmark.create(.65f, .65f, 0f) }
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.51f, .65f, 0f) }
            try {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.TAP)
                repeat(5) { publish(open, 1000L + it * 70L); looper.idle() }
                AirRuntime.setPointerState(.93f, .93f, tracking = true)
                assertFalse(service.isVisibleTapTargetReady(AirRuntime.actionEpoch, .93f, .93f))
                publish(closed, 1350L); looper.idle()
                val moved = AirRuntime.pointerSnapshot()
                assertTrue(service.isVisibleTapTargetReady(AirRuntime.actionEpoch, moved.x, moved.y))
                repeat(3) { publish(closed, 1420L + it * 70L); looper.idle() }
                publish(open, 1630L); looper.idle()
                assertTrue("A newly visible point cannot authorize a contact that began without a target",
                    shadow.gesturesDispatched.isEmpty())
            } finally {
                mappings.setMapping(RegisteredGesture.THUMB_INDEX_CONTACT, AirAction.NONE)
            }
        }
    }

    @Test fun mirroredTiltReturnsToCenterAndRunsOnlyTheChosenDirection() {
        withMappedBackService { shadow ->
            val context = RuntimeEnvironment.getApplication()
            val mappings = ActionMappingStore(context)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val neutral = hand().toMutableList().apply { this[0] = NormalizedLandmark.create(.5f, .68f, 0f) }
            val right = neutral.toMutableList().apply { this[9] = NormalizedLandmark.create(.38f, .5f, 0f) }
            try {
                mappings.setMapping(RegisteredGesture.PALM_TILT_LEFT, AirAction.HOME)
                mappings.setMapping(RegisteredGesture.PALM_TILT_RIGHT, AirAction.BACK)
                repeat(5) { publish(neutral, 1000L + it * 70L); looper.idle() }
                repeat(4) { publish(right, 1350L + it * 70L); looper.idle() }
                assertTrue(shadow.globalActionsPerformed.isEmpty())
                publish(neutral, 1630L); looper.idle()
                assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
                    shadow.globalActionsPerformed)
                assertTrue(shadow.gesturesDispatched.isEmpty())
            } finally {
                mappings.setMapping(RegisteredGesture.PALM_TILT_LEFT, AirAction.NONE)
                mappings.setMapping(RegisteredGesture.PALM_TILT_RIGHT, AirAction.NONE)
            }
        }
    }

    private fun assertConfiguredRightMotion(pointerEnabled: Boolean) {
        withMappedBackService { shadow ->
            val context = RuntimeEnvironment.getApplication()
            AirRuntime.pointerEnabled = pointerEnabled
            ActionMappingStore(context).setMapping(RegisteredGesture.VICTORY, AirAction.ARM_MOTION)
            context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE).edit()
                .putString("motion_direction_right", AirAction.HOME.name).commit()
            performRightMotion()

            assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME), shadow.globalActionsPerformed)
            assertTrue(shadow.gesturesDispatched.isEmpty())
        }
    }

    @Test fun actualDisabledDirectionConsumesTheClutchWithoutDispatching() {
        withMappedBackService { shadow ->
            val context = RuntimeEnvironment.getApplication()
            ActionMappingStore(context).setMapping(RegisteredGesture.VICTORY, AirAction.ARM_MOTION)
            context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE).edit()
                .putString("motion_direction_right", AirAction.NONE.name)
                .putString("motion_direction_left", AirAction.HOME.name).commit()
            performRightMotion()
            repeat(9) { step ->
                publish(hand().map { NormalizedLandmark.create(it.x() - .18f + step * .05f, it.y(), it.z()) },
                    2000L + step * 50L)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue(shadow.globalActionsPerformed.isEmpty())
            assertTrue(shadow.gesturesDispatched.isEmpty())
        }
    }

    private fun performRightMotion() {
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        primeClassifier()
        confirmGesture(1300L)
        for (time in listOf(1450L, 1550L, 1600L)) publish(hand(), time)
        repeat(5) { step ->
            val offset = .045f * (step + 1)
            publish(hand().map { NormalizedLandmark.create(it.x() - offset, it.y(), it.z()) }, 1750L + step * 50L)
            looper.idle()
        }
    }

    @Test fun devLoopRecordsClosedContactEvenWhenClickingIsDisabled() {
        val context = RuntimeEnvironment.getApplication() as Context
        AergisDevLoop.start(context)
        try {
            AirRuntime.pointerClickingEnabled = false
            fun contact(distance: Float) = hand().toMutableList().apply {
                this[4] = NormalizedLandmark.create(.5f, .5f, 0f)
                this[12] = NormalizedLandmark.create(.5f + distance * .2f, .5f, 0f)
            }
            publish(contact(.8f), 1000)
            publish(contact(.12f), 1033)
            publish(contact(.12f), 1066)
            publish(contact(.8f), 1100)
        } finally { AergisDevLoop.stop()?.get(5, java.util.concurrent.TimeUnit.SECONDS) }
        val root = java.io.File(context.filesDir, "devloop")
        val trace = org.json.JSONObject(root.resolve("trace.json").readText()).getJSONArray("records")
        val geometry = (0 until trace.length()).map(trace::getJSONObject).filter {
            it.optString("step") == "contact_geometry" && it.optDouble("contact_distance", 1.0) < .18
        }
        assertTrue("Closed geometry before action recognition must be retained", geometry.isNotEmpty())
        assertEquals("clicking_disabled", geometry.first().getString("gate"))
        assertFalse("A geometric candidate has no invented request", geometry.first().has("request_id"))
        val manifest = org.json.JSONObject(root.resolve("session.json").readText())
        assertEquals(1, manifest.optInt("contact_candidates", -1))
        assertEquals(1, manifest.optInt("contacts_without_action", -1))
        assertEquals(0, manifest.getInt("click_attempts"))
        assertEquals(0, manifest.getInt("missed_clicks"))
    }

    @Test fun devLoopAttributesActualHeldPointerTapToItsOriginalContact() {
        assertDevLoopPointerTapAttribution(deferred = false)
    }

    @Test fun devLoopAttributesActualTapDeliveredAfterReleaseToItsOriginalContact() {
        assertDevLoopPointerTapAttribution(deferred = true)
    }

    @Test fun devLoopCannotRecognizePendingTapBeforeHotspotOrAfterAuthorityLoss() {
        for (blockedBy in listOf("hotspot", "owner", "action_epoch", "input_epoch", "stale", "changed_target")) {
            assertDevLoopPointerTapAttribution(deferred = true, blockedBy = blockedBy)
            engine.close()
            engine = GestureRecognitionEngine(RuntimeEnvironment.getApplication())
        }
    }

    private fun assertDevLoopPointerTapAttribution(deferred: Boolean, blockedBy: String? = null) {
        val context = RuntimeEnvironment.getApplication() as Context
        val root = java.io.File(context.filesDir, "devloop")
        root.deleteRecursively()
        withMappedBackService { shadow ->
            // Service destruction restores READY; each scenario establishes fresh authority.
            AirRuntime.controlMode = ControlMode.ARMED
            val service = AirAccessibilityService.instance!!
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val hotspotField = AirAccessibilityService::class.java.getDeclaredField("visibleHotspot")
                .apply { isAccessible = true }
            val open = hand()
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            AergisDevLoop.start(context)
            try {
                repeat(4) { publish(open, 1000L + it * 100L); looper.idle() }
                val hotspot = hotspotField.get(service)
                assertNotNull("The real overlay must supply an applied hotspot", hotspot)
                if (deferred) hotspotField.set(service, null)
                publish(closed, 1400L)
                val epoch = AirRuntime.actionEpoch
                val input = AirRuntime.state.value.inputEpoch
                assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
                if (deferred) {
                    assertTrue("Confirmation without applied hotspot cannot dispatch", shadow.gesturesDispatched.isEmpty())
                    if (blockedBy == "changed_target") {
                        service.updatePointer(.9f, .2f, true, false)
                        looper.idle()
                    } else if (blockedBy != "hotspot") hotspotField.set(service, hotspot)
                    when (blockedBy) {
                        "action_epoch" -> AirRuntime.invalidatePendingActions(invalidateFrames = false)
                        "input_epoch" -> AirRuntime.invalidatePendingActions(invalidateFrames = true)
                    }
                    val released = if (blockedBy == "owner") open.map {
                        NormalizedLandmark.create(it.x() + .3f, it.y(), it.z())
                    } else open
                    publish(released, 1500L, rawHandedness = if (blockedBy == "owner") "Right" else "Left",
                        delayMs = if (blockedBy == "stale") 601L else 0L)
                }
                looper.idle()
                if (blockedBy == null) {
                    assertEquals("Real engine/service delivery must request exactly one native tap", 1, shadow.gesturesDispatched.size)
                    val tap = shadow.gesturesDispatched.single()
                    tap.callback()!!.onCompleted(tap.description())
                    publish(open, 1600L); looper.idle()
                } else assertTrue("$blockedBy cannot dispatch or acquire a recognized request", shadow.gesturesDispatched.isEmpty())
                AergisDevLoop.stop()?.get(5, java.util.concurrent.TimeUnit.SECONDS)
                val records = org.json.JSONObject(root.resolve("trace.json").readText()).getJSONArray("records")
                val rows = (0 until records.length()).map(records::getJSONObject)
                val recognized = rows.filter { it.optString("gate") == "recognized_for_dispatch" }
                if (blockedBy == null) {
                    val request = rows.single { it.optString("step") == "open" && it.optString("action") == "TAP" }
                    val geometry = rows.first { it.optString("step") == "contact_geometry" && it.has("contact_id") }
                    assertTrue("A real engine TAP must link its original contact", request.has("contact_id"))
                    assertEquals("A real TAP must retain the original contact", geometry.getLong("contact_id"), request.getLong("contact_id"))
                    assertEquals(epoch, request.getLong("session_epoch"))
                    assertEquals(input, request.getLong("input_epoch"))
                    assertEquals(1, recognized.size)
                    assertEquals("Recognition retains the confirmation camera frame, even after release", 1400L,
                        recognized.single().getLong("source_frame_id"))
                    assertEquals(geometry.getString("hand_id"), request.getString("hand_id"))
                    assertEquals(request.getLong("request_id"), recognized.single().getLong("request_id"))
                    assertEquals(request.getDouble("target_x"), recognized.single().getDouble("target_x"), 0.0)
                    assertEquals(request.getDouble("target_y"), recognized.single().getDouble("target_y"), 0.0)
                    assertTrue(rows.single { it.optString("step") == "contact_end" }
                        .getString("outcome") == "linked_to_request")
                } else assertTrue("$blockedBy cannot emit authoritative recognition early", recognized.isEmpty())
                val manifest = org.json.JSONObject(root.resolve("session.json").readText())
                assertEquals(if (blockedBy == null) 1 else 0, manifest.getInt("contacts_linked"))
                assertEquals(0, manifest.getInt("missed_clicks"))
                if (blockedBy == null) assertEquals(0, manifest.getInt("contacts_without_action"))
            } finally { AergisDevLoop.stop()?.get(5, java.util.concurrent.TimeUnit.SECONDS) }
        }
    }

    @Test fun clippedWristCannotResetVisibleOwnedPinchConfirmation() {
        fun pose(distance: Float, wrist: Float) = hand().toMutableList().apply {
            this[0] = NormalizedLandmark.create(wrist,wrist,0f)
            this[4] = NormalizedLandmark.create(.5f,.5f,0f)
            this[12] = NormalizedLandmark.create(.5f + distance * .2f,.5f,0f)
        }
        publish(pose(.8f,.5f),1000L)
        publish(pose(.8f,.5f),1033L)
        publish(pose(.2f,Float.NaN),1066L)
        assertEquals("Unused wrist loss must not erase the owned approach", PointerInteractionPhase.PINCHING,
            AirRuntime.pointerInteraction)
        assertTrue(AirRuntime.pointerTracking)
        publish(pose(.17f,Float.NaN),1099L)
        publish(pose(.20f,1.1f),1132L)
        publish(pose(.17f,Float.NaN),1165L)
        assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
    }

    @Test
    fun stoppedEngineCannotPublishLateInferenceIntoANewSession() {
        publish(hand(), 1000L)
        engine.close()
        AirRuntime.visionReady = false
        AirRuntime.setPointerState(.2f, .3f, false)
        val epoch = AirRuntime.actionEpoch
        publish(hand(), 1033L)
        assertFalse("Late inference must not reactivate stopped vision", AirRuntime.visionReady)
        assertFalse(AirRuntime.pointerTracking)
        assertEquals(.2f, AirRuntime.pointerX, 0f)
        assertEquals(epoch, AirRuntime.actionEpoch)
    }

    @Test
    fun actualEngineCoastsBrieflyWithoutFreshTrackingOrQueuedActions() {
        publish(hand(), 1000L)
        val last = AirRuntime.pointerSnapshot()
        val epoch = AirRuntime.actionEpoch
        publish(emptyList(), 1033L)
        assertEquals(PointerFeedback.COASTING, AirRuntime.pointerFeedback)
        assertFalse(AirRuntime.pointerTracking)
        assertFalse(AirRuntime.rawPointerSnapshot().tracking)
        assertEquals(last.x, AirRuntime.pointerX, 0f)
        assertEquals(last.y, AirRuntime.pointerY, 0f)
        assertTrue(AirRuntime.actionEpoch > epoch)
        publish(emptyList(), 1131L)
        assertEquals(PointerFeedback.NO_HAND, AirRuntime.pointerFeedback)
        assertFalse(AirRuntime.pointerTracking)
    }

    @Test
    fun actualEngineDoesNotCoastAcrossSafetyGateOrRejectedFrame() {
        publish(hand(), 1000L)
        AirRuntime.controlMode = ControlMode.PAUSED
        publish(emptyList(), 1033L)
        assertEquals(PointerFeedback.DISABLED, AirRuntime.pointerFeedback)
        AirRuntime.controlMode = ControlMode.ARMED
        publish(hand(), 1066L)
        publish(emptyList(), 1066L)
        assertEquals(PointerFeedback.VISION_REJECTED, AirRuntime.pointerFeedback)
        assertFalse(AirRuntime.pointerTracking)
    }

    @Test
    fun isolatedInvalidTipCoastsWithoutFreshActionEvidence() {
        publish(hand(), 1000L)
        val previous = AirRuntime.pointerSnapshot()
        val epoch = AirRuntime.actionEpoch
        publish(hand().toMutableList().apply {
            this[8] = NormalizedLandmark.create(Float.NaN, 0.65f, 0f)
        }, 1033L)
        assertEquals(PointerFeedback.COASTING, AirRuntime.pointerFeedback)
        assertFalse(AirRuntime.pointerTracking)
        assertEquals(previous.x, AirRuntime.pointerX, 0f)
        assertEquals(previous.y, AirRuntime.pointerY, 0f)
        assertTrue(AirRuntime.actionEpoch > epoch)
        publish(hand(), 1066L)
        assertTrue(AirRuntime.pointerTracking)
    }

    @Test
    fun replacingHandDoesNotInheritMotionFilterPosition() {
        publish(hand(), 1000L)
        val other = hand().map { NormalizedLandmark.create(it.x() + .3f, it.y(), it.z()) }
            .toMutableList().apply { this[8] = NormalizedLandmark.create(0.8f, 0.2f, 0f) }
        publish(other, 1033L, "Right")
        val expected = PointerCoordinateMapper.map(0.8f, 0.2f)
        assertEquals(expected.x, AirRuntime.pointerX, 0.0001f)
        assertEquals(expected.y, AirRuntime.pointerY, 0.0001f)
    }

    @Test fun offFrameIndexCannotPullRecoveredPointerTowardTheScreenEdge() {
        AirRuntime.pointerClickingEnabled = false
        repeat(4) { publish(hand(),1000L + it*100L) }
        val target = AirRuntime.pointerSnapshot()
        publish(hand().toMutableList().apply { this[8] = NormalizedLandmark.create(8f,.65f,0f) },1400L)
        assertFalse(AirRuntime.pointerTracking)
        publish(hand(),1500L)
        assertTrue(AirRuntime.pointerTracking)
        assertEquals(target.x,AirRuntime.pointerX,.0001f)
        assertEquals(target.y,AirRuntime.pointerY,.0001f)
    }

    @Test fun preferredHandLabelRefitPreservesOneAnchoredNativeClick() {
        withMappedBackService { shadow ->
            // The engine maps MediaPipe's raw Left category to physical Right.
            AirRuntime.handPreference = ControlHandPreference.RIGHT
            AirRuntime.gesturesEnabled = false
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            try {
                repeat(4) { publish(hand(),1000L + it*100L); looper.idle() }
                val target = AirRuntime.pointerSnapshot()
                val closed = hand().toMutableList().apply {
                    this[4] = NormalizedLandmark.create(.56f,.65f,0f)
                }
                publish(closed,1400L,rawHandedness = "Right"); looper.idle()
                assertEquals("A continuous palm must survive label refits with fixed hand preference",1,
                    shadow.gesturesDispatched.size)
                assertEquals(target.x,AirRuntime.pointerX,.0001f)
                assertEquals(target.y,AirRuntime.pointerY,.0001f)
                val tap = shadow.gesturesDispatched.single()
                tap.callback()!!.onCompleted(tap.description())
                publish(closed,1500L,rawHandedness = "Right"); looper.idle()
                assertEquals("A held contact remains consumed",1,shadow.gesturesDispatched.size)
            } finally { AirRuntime.handPreference = ControlHandPreference.EITHER }
        }
    }

    @Test
    fun vc49SameHandRecoveryAfterVisibilityGraceRetainsShockGuard() {
        TestingTools.setFilterMode(PointerFilterMode.VC49)
        publish(hand(), 1000L)
        val previous = AirRuntime.pointerSnapshot()
        publish(emptyList(), 1131L)
        assertEquals(PointerFeedback.NO_HAND, AirRuntime.pointerFeedback)
        publish(hand().toMutableList().apply { this[8] = NormalizedLandmark.create(0.8f, 0.65f, 0f) }, 1200L)
        assertTrue(AirRuntime.pointerTracking)
        assertTrue("Same-hand reacquisition must pass through shock guard", kotlin.math.abs(AirRuntime.pointerX - previous.x) < 0.06f)
    }

    @Test
    fun changingFilterUsesOnlyItsOwnNewMeasurementState() {
        publish(hand(), 1000L)
        TestingTools.setFilterMode(PointerFilterMode.VC49)
        publish(hand().toMutableList().apply { this[8] = NormalizedLandmark.create(0.8f, 0.65f, 0f) }, 1033L)
        assertEquals(PointerCoordinateMapper.map(0.8f, 0.65f).x, AirRuntime.pointerX, 0.0001f)
    }

    @Test
    fun gestureOnlyModeConsumesOnceAndRequiresNeutralAcrossPause() {
        AirRuntime.pointerEnabled = false
        AirRuntime.gesturesEnabled = true
        primeClassifier(start = 650L)
        repeat(6) { publish(hand(), 1000L + it * 33, gestureName = "Victory") }
        val field = GestureRecognitionEngine::class.java.getDeclaredField("gestureTransaction").apply { isAccessible = true }
        val transaction = field.get(engine) as GestureTransactionStateMachine
        assertEquals(GestureTransactionStateMachine.State.COOLDOWN, transaction.currentState())
        repeat(30) { publish(hand(), 1200L + it * 33, gestureName = "Victory") }
        assertEquals(GestureTransactionStateMachine.State.COOLDOWN, transaction.currentState())
        assertFalse(AirRuntime.pointerTracking)
        assertNotNull(AirRuntime.state.value.poseEvidence)
        publish(hand(), 2200L)
        publish(hand(), 2233L)
        assertEquals("Two frames are not a deliberate release", GestureTransactionStateMachine.State.COOLDOWN, transaction.currentState())
        publish(hand(), 2266L)
        publish(hand(), 2300L)
        assertEquals(GestureTransactionStateMachine.State.NEUTRAL, transaction.currentState())
        repeat(5) { publish(hand(), 2333L + it * 33, gestureName = "Open_Palm") }
        assertEquals(GestureTransactionStateMachine.State.COOLDOWN, transaction.currentState())
        AirRuntime.controlMode = ControlMode.PAUSED
        publish(hand(), 2500L, gestureName = "Victory")
        assertEquals("Pause must not rearm a held command", GestureTransactionStateMachine.State.COOLDOWN, transaction.currentState())
        AirRuntime.controlMode = ControlMode.ARMED
        repeat(20) { publish(hand(), 2550L + it * 40, gestureName = "Victory") }
        assertEquals(GestureTransactionStateMachine.State.COOLDOWN, transaction.currentState())
        publish(hand(), 3350L)
        publish(hand(), 3450L)
        assertEquals(GestureTransactionStateMachine.State.NEUTRAL, transaction.currentState())
        publish(hand(), 3500L, gestureName = "Victory")
        publish(hand(), 3600L, gestureName = "Victory")
        assertEquals(GestureTransactionStateMachine.State.COOLDOWN, transaction.currentState())
    }

    @Test
    fun precisionModeHoldsAnIsolatedTipSpikeAndRecoversWithoutChangingCalibration() {
        TestingTools.setFilterMode(PointerFilterMode.PRECISION)
        publish(hand(), 1000L)
        val before = AirRuntime.pointerSnapshot()
        publish(hand().toMutableList().apply { this[8] = NormalizedLandmark.create(.85f, .65f, 0f) }, 1033L)
        assertFalse(AirRuntime.pointerTracking)
        assertEquals(before.x, AirRuntime.pointerX, .0001f)
        publish(hand(), 1066L)
        assertTrue(AirRuntime.pointerTracking)
        assertEquals(before.x, AirRuntime.pointerX, .0001f)
    }

    @Test
    fun rejectedTipKeepsTheDisplayedPinchAnchorRatherThanTheUnanchoredFilterPoint() {
        TestingTools.setFilterMode(PointerFilterMode.PRECISION)
        AirRuntime.gesturesEnabled = true
        repeat(8) { publish(hand(), 1000L + it * 33L) }
        // Pinch anchoring may hold a displayed point behind the selected filter.
        AirRuntime.setPointerState(.42f, .55f, true)
        publish(hand().toMutableList().apply { this[8] = NormalizedLandmark.create(.65f, .5f, 0f) }, 1264L)
        assertFalse(AirRuntime.pointerTracking)
        assertEquals(.42f, AirRuntime.pointerX, .0001f)
        assertEquals(.55f, AirRuntime.pointerY, .0001f)
    }

    @Test
    fun readyModeSuppliesCalibrationSamplesWithoutPointerOrActionAuthority() {
        AirRuntime.controlMode = ControlMode.READY
        repeat(6) { publish(hand(), 1000L + it * 33L) }
        assertTrue(AirRuntime.rawPointerSnapshot().tracking)
        assertEquals(.5f, AirRuntime.rawPointerSnapshot().x, .0001f)
        assertEquals(.65f, AirRuntime.rawPointerSnapshot().y, .0001f)
        assertFalse(AirRuntime.pointerTracking)
        assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
        assertFalse(ActionSafetyPolicy.evaluate(AirAction.TAP, true, AirRuntime.controlMode,
            ForegroundSafety.SAFE).allowed)
        publish(emptyList(), 1200L)
        assertFalse(AirRuntime.rawPointerSnapshot().tracking)
    }

    @Test fun fourCornerCalibrationWorksWithActionsAndPointerOffAtTrackingLatency() {
        AirRuntime.controlMode = ControlMode.READY
        AirRuntime.pointerEnabled = false
        AirRuntime.gesturesEnabled = false
        val session = PointerCalibrationSession().apply { start() }
        var timestamp = 1000L
        for ((x, y) in listOf(.2f to .2f, .8f to .2f, .8f to .8f, .2f to .8f)) {
            val corner = hand().toMutableList().apply { this[8] = NormalizedLandmark.create(x, y, 0f) }
            repeat(4) {
                publish(corner, timestamp, delayMs = 500L)
                timestamp += 134L
            }
            val sample = AirRuntime.rawPointerSnapshot()
            assertTrue("Read-only calibration must not require action freshness or enabled pointer", sample.tracking)
            assertTrue(session.addSample(sample.x, sample.y))
            assertFalse(AirRuntime.pointerTracking)
            assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
        }
        assertEquals(4, session.sampleCount())
        assertNotNull(session.complete())
        publish(hand(), timestamp, delayMs = 601L)
        assertFalse("Calibration must still discard truly stale frames", AirRuntime.rawPointerSnapshot().tracking)
    }

    @Test
    fun calibrationPreviewRejectsProtectedContext() {
        AirRuntime.controlMode = ControlMode.READY
        repeat(6) { publish(hand(), 1000L + it * 33L) }
        assertTrue(AirRuntime.rawPointerSnapshot().tracking)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.PROTECTED))
        publish(hand(), 1233L)
        assertFalse(AirRuntime.rawPointerSnapshot().tracking)
        assertFalse(AirRuntime.pointerTracking)
    }

    @Test
    fun queuedCameraInputFromBeforePauseResumeNeverInitializesNativeModels() {
        val lease = FrameBufferPool().acquire(4)!!
        val frame = CapturedCameraFrame(RgbaFrameData(lease.buffer,1,1,4,4,0,1_000_000L,""),0L,0L,lease)
        AirRuntime.controlMode = ControlMode.PAUSED
        AirRuntime.controlMode = ControlMode.ARMED
        val epoch = AirRuntime.state.value.inputEpoch
        try {
            engine.analyze(frame)
            assertNull("Discarded input must not attempt unavailable native initialization",AirRuntime.visionError)
            for (field in listOf("recognizer","handLandmarker")) assertNull(
                GestureRecognitionEngine::class.java.getDeclaredField(field).apply { isAccessible = true }.get(engine))
            assertEquals("Discard cannot invalidate the newer camera context",epoch,AirRuntime.state.value.inputEpoch)
        } finally { frame.close() }
    }

    @Test
    fun cameraCallbackAfterResumeCannotAuthorizeAnExposureFromBeforeResume() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
        engine.cameraTimestampsRealtime = true
        val exposure = android.os.SystemClock.elapsedRealtimeNanos()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(20))
        AirRuntime.controlMode = ControlMode.PAUSED
        AirRuntime.controlMode = ControlMode.ARMED
        val epoch = AirRuntime.state.value.inputEpoch
        val lease = FrameBufferPool().acquire(4)!!
        val frame = CapturedCameraFrame(RgbaFrameData(lease.buffer, 1, 1, 4, 4, 0, exposure, ""),
            android.os.SystemClock.uptimeMillis(), android.os.SystemClock.elapsedRealtime(), lease)
        frame.use { engine.analyze(it) }
        assertEquals(epoch, AirRuntime.state.value.inputEpoch)
        assertNull(AirRuntime.visionError)
        assertEquals(1L, PipelineMetrics.shared.snapshot(android.os.SystemClock.uptimeMillis())
            .rejections["SOURCE_CONTEXT_CHANGED"])
    }

    @Test
    fun obsoleteRotationMetadataIsRejectedEvenWithUnknownSensorClock() {
        engine.expectedCameraRotationDegrees = 90
        val lease = FrameBufferPool().acquire(4)!!
        val frame = CapturedCameraFrame(RgbaFrameData(lease.buffer, 1, 1, 4, 4, 0, 1_000_000L, ""),
            android.os.SystemClock.uptimeMillis(), android.os.SystemClock.elapsedRealtime(), lease)
        frame.use { engine.analyze(it) }
        assertNull(AirRuntime.visionError)
        assertEquals(1L, PipelineMetrics.shared.snapshot(android.os.SystemClock.uptimeMillis())
            .rejections["SOURCE_CONTEXT_CHANGED"])
    }

    @Test
    fun hiddenPointerExpiredCommandFramesSkipNativeInitialization() {
        AirRuntime.pointerEnabled = false
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        engine.cameraTimestampsRealtime = true
        val cameraMs = android.os.SystemClock.elapsedRealtime() - 351L
        val lease = FrameBufferPool().acquire(4)!!
        val frame = CapturedCameraFrame(RgbaFrameData(lease.buffer,1,1,4,4,0,cameraMs * 1_000_000L,""),
            android.os.SystemClock.uptimeMillis(),android.os.SystemClock.elapsedRealtime(),lease)
        try {
            engine.analyze(frame)
            assertNull(AirRuntime.visionError)
            for (field in listOf("recognizer","handLandmarker")) assertNull(
                GestureRecognitionEngine::class.java.getDeclaredField(field).apply { isAccessible = true }.get(engine))
            assertFalse(AirRuntime.pointerTracking)
            assertEquals("A skipped command-age exposure cannot be reported as accepted vision",
                "STALE_RESULT",AirRuntime.state.value.visionTelemetry.lastRejectionReason)
        } finally { frame.close() }
    }

    @Test
    fun oldInFlightResultsCannotPrimeACommandAfterPauseResumeButFreshResultsRecover() {
        withMappedBackService { shadow ->
            AirRuntime.pointerEnabled = false
            primeClassifier()
            val capturedEpoch = AirRuntime.state.value.inputEpoch
            AirRuntime.controlMode = ControlMode.PAUSED
            AirRuntime.controlMode = ControlMode.ARMED
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            publish(hand(),1300L,gestureName="Victory",inputEpoch=capturedEpoch)
            publish(hand(),1400L,gestureName="Victory",inputEpoch=capturedEpoch)
            looper.idle()
            assertTrue("Old in-flight observations must never prime or dispatch in the resumed state",
                shadow.globalActionsPerformed.isEmpty())
            publish(hand(),1500L,gestureName="Victory",inputEpoch=AirRuntime.state.value.inputEpoch)
            looper.idle()
            assertTrue("A single new observation cannot borrow old confirmation",shadow.globalActionsPerformed.isEmpty())
            publish(hand(),1600L,gestureName="Victory",inputEpoch=AirRuntime.state.value.inputEpoch)
            looper.idle()
            assertEquals("Two current observations retain normal first-occurrence behavior",1,shadow.globalActionsPerformed.size)
        }
    }

    @Test
    fun recordedInterruptedContactDispatchesOneNativeTapAtTheFrozenPrecisionTarget() {
        withMappedBackService { shadow ->
            AirRuntime.gesturesEnabled = false
            AirRuntime.resetActionDispatchTelemetry()
            TestingTools.setFilterMode(PointerFilterMode.PRECISION)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            var anchor: PointerCoordinateMapper.Point? = null
            val rows = javaClass.getResourceAsStream("/recordings/pinch-20261030-105s.csv")!!
                .bufferedReader().use { it.readLines() }
                .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("timeMs") }
            for (row in rows) {
                val values = row.split(',')
                val elapsed = values[0].toLong()
                val pose = hand().toMutableList().apply {
                    // Replay recorded time, contact and depth in a synthetic stable palm;
                    // deliberate index travel challenges the final screen-space anchor.
                    this[4] = NormalizedLandmark.create(.45f,.65f,values[2].toFloat() * .2f)
                    this[12] = NormalizedLandmark.create(.45f + values[1].toFloat() * .2f,.65f,0f)
                    this[8] = NormalizedLandmark.create(.5f + elapsed * .00005f,.4f,0f)
                }
                publish(pose,1000L + elapsed)
                looper.idle()
                if (elapsed in 334L..1467L) {
                    if (anchor == null) anchor = PointerCoordinateMapper.Point(AirRuntime.pointerX,AirRuntime.pointerY)
                    assertEquals(anchor!!.x,AirRuntime.pointerX,.0001f)
                    assertEquals(anchor!!.y,AirRuntime.pointerY,.0001f)
                }
                assertEquals("Only the second recorded contact may dispatch; t=$elapsed",
                    if (elapsed < 1200L) 0 else 1,shadow.gesturesDispatched.size)
                if (elapsed == 1200L) {
                    val tap = shadow.gesturesDispatched.single()
                    assertFalse(tap.description().getStroke(0).willContinue())
                    tap.callback()!!.onCompleted(tap.description())
                }
            }
            assertTrue("The mapped classifier must not compete with contact",shadow.globalActionsPerformed.isEmpty())
            assertEquals(1L,AirRuntime.state.value.actionDispatchTelemetry.completed)
        }
    }

    @Test
    fun slowCameraPinchWithCroppedWristDispatchesExactlyOneNativeTap() {
        assertSlowCameraPinchDispatchesOneTap(hand().toMutableList().apply {
            this[0] = NormalizedLandmark.create(.5f, 1.02f, 0f)
        })
    }

    @Test
    fun slowCameraPinchWithExtendedIndexDispatchesExactlyOneNativeTap() {
        assertSlowCameraPinchDispatchesOneTap(hand().toMutableList().apply {
            // 1.75 times palm width is a plausible extended index, not a broken pinch.
            this[8] = NormalizedLandmark.create(.4f, .15f, 0f)
        })
    }

    @Test fun expiredCameraFramesRevokeActionsWithoutConstructingEitherNativeModel() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        engine.cameraTimestampsRealtime = true
        val lease = FrameBufferPool().acquire(4)!!
        val exposure = (android.os.SystemClock.elapsedRealtime() - 601L) * 1_000_000L
        val frame = CapturedCameraFrame(RgbaFrameData(lease.buffer, 1, 1, 4, 4, 0, exposure, ""), 0L, 0L, lease)
        val epoch = AirRuntime.actionEpoch
        try {
            engine.analyze(frame)
            for (field in listOf("recognizer", "handLandmarker")) assertNull(
                GestureRecognitionEngine::class.java.getDeclaredField(field).apply { isAccessible = true }.get(engine))
            assertTrue(AirRuntime.actionEpoch > epoch)
            assertFalse(AirRuntime.pointerTracking)
        } finally { frame.close() }
    }

    @Test fun hiddenPointerBriefLossPreservesTheControllingOwner() {
        AirRuntime.pointerEnabled = false
        publish(hand(), 1000L)
        publish(hand(), 1100L)
        val owner = GestureRecognitionEngine::class.java.getDeclaredField("lastPointerOwnerId").apply { isAccessible = true }
        val first = owner.get(engine)
        assertNotNull(first)
        publish(emptyList(), 1200L)
        publish(hand(), 1300L)
        assertEquals(first, owner.get(engine))
    }

    @Test fun customOnlyInferenceStillRequiresClassifierNeutralAfterAnOccurrence() {
        val mappings = ActionMappingStore(RuntimeEnvironment.getApplication())
        val prior = RegisteredGesture.entries.associateWith(mappings::mapping)
        try {
            RegisteredGesture.entries.forEach { mappings.setMapping(it, AirAction.NONE) }
            mappings.setMapping(RegisteredGesture.L_SHAPE, AirAction.HOME)
            AirRuntime.gesturesEnabled = true
            val policy = GestureRecognitionEngine::class.java.getDeclaredMethod("useLandmarksOnly").apply { isAccessible = true }
            assertEquals(true, policy.invoke(engine))
            val transaction = GestureRecognitionEngine::class.java.getDeclaredField("gestureTransaction")
                .apply { isAccessible = true }.get(engine) as GestureTransactionStateMachine
            transaction.process(GestureTransactionStateMachine.Input(AirAction.HOME, .99f, 1000L, true, "Left:1", "L_SHAPE"))
            assertEquals(false, policy.invoke(engine))
            transaction.process(GestureTransactionStateMachine.Input(AirAction.NONE, .99f, 1100L, true, "Left:1"))
            transaction.process(GestureTransactionStateMachine.Input(AirAction.NONE, .99f, 1200L, true, "Left:1"))
            assertEquals(true, policy.invoke(engine))
            mappings.setMapping(RegisteredGesture.VICTORY, AirAction.BACK)
            assertEquals(false, policy.invoke(engine))
        } finally { prior.forEach { (gesture, action) -> mappings.setMapping(gesture, action) } }
    }

    @Test fun hiddenPointerPinchRequestsSelectionOnceEvenWithUntrackableIndexAndCommandsOff() {
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirRuntime.pointerEnabled = false
        AirRuntime.gesturesEnabled = false
        AirRuntime.resetActionDispatchTelemetry()
        try {
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand().toMutableList().apply { this[8] = NormalizedLandmark.create(Float.NaN, .5f, 0f) }
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            var timestamp = 1000L
            fun frame(points: List<NormalizedLandmark>) {
                publish(points, timestamp, delayMs = 100L); timestamp += 134L; looper.idle()
            }
            repeat(4) { frame(open) }
            repeat(6) { frame(closed) }
            assertEquals(AirAction.SELECT_ITEM, AirRuntime.state.value.actionFeedback?.action)
            assertEquals("Missing selection reports unavailable once, never injects an invisible tap", 1L,
                AirRuntime.state.value.actionDispatchTelemetry.platformUnavailable)
            frame(emptyList())
            repeat(4) { frame(closed) }
            assertEquals("Held contact cannot replay after hand loss", 1L,
                AirRuntime.state.value.actionDispatchTelemetry.platformUnavailable)
            assertTrue(org.robolectric.Shadows.shadowOf(service).gesturesDispatched.isEmpty())
            assertFalse(AirRuntime.pointerTracking)
        } finally { controller.destroy() }
    }

    @Test fun trackedPinchDispatchesOneBoundedTapBeforeReleaseAndNeverDrags() {
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, service)
        try {
            AirRuntime.gesturesEnabled = true
            AirRuntime.resetActionDispatchTelemetry()
            val shadow = org.robolectric.Shadows.shadowOf(service)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            var timestamp = 1000L
            var completedChunks = 0
            fun frame(points: List<NormalizedLandmark>) {
                publish(points, timestamp, delayMs = 250L)
                timestamp += 134L
                looper.idle()
                while (completedChunks < shadow.gesturesDispatched.size) {
                    val chunk = shadow.gesturesDispatched[completedChunks++]
                    chunk.callback()!!.onCompleted(chunk.description())
                }
            }
            val open = hand()
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            repeat(4) { frame(open) }
            repeat(8) { frame(closed) }
            assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
            assertEquals("Hold must not dispatch empty continuations", 1, shadow.gesturesDispatched.size)
            val moved = closed.toMutableList().apply { this[8] = NormalizedLandmark.create(.5f, .85f, 0f) }
            repeat(12) { frame(moved) }
            assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
            assertEquals("Travel cannot create another output", 1, shadow.gesturesDispatched.size)
            assertTrue(shadow.gesturesDispatched.all {
                val bounds = android.graphics.RectF()
                it.description().getStroke(0).path.computeBounds(bounds, true)
                bounds.height() == 0f && bounds.width() == 0f
            })
            frame(moved.toMutableList().apply { this[4] = open[4] })
            assertFalse(shadow.gesturesDispatched.last().description().getStroke(0).willContinue())
            assertEquals(1L, AirRuntime.state.value.actionDispatchTelemetry.completed)
            assertEquals(0L, AirRuntime.state.value.actionDispatchTelemetry.cancelled)
        } finally { controller.destroy() }
    }

    @Test fun pinchWinsOverSameFrameClassifierAndPoseCannotReplayAfterRelease() {
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        try {
            AirRuntime.gesturesEnabled = true
            val shadow = org.robolectric.Shadows.shadowOf(service)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand()
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            repeat(3) { publish(open, 1000L + it * 100L) }
            looper.idle()
            publish(closed, 1334L, gestureName = "Victory")
            looper.idle()
            assertEquals(1, shadow.gesturesDispatched.size)
            assertTrue("Competing Back must not dispatch", shadow.globalActionsPerformed.isEmpty())
            val tap = shadow.gesturesDispatched.single()
            tap.callback()!!.onCompleted(tap.description())
            repeat(6) { publish(closed, 1468L + it * 134L, gestureName = "Victory"); looper.idle() }
            repeat(4) { publish(open, 2300L + it * 134L, gestureName = "Victory"); looper.idle() }
            assertEquals(1, shadow.gesturesDispatched.size)
            assertTrue(shadow.globalActionsPerformed.isEmpty())
            repeat(3) { publish(open, 2900L + it * 100L) }
            confirmGesture(3234L, open)
            looper.idle()
            assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
                shadow.globalActionsPerformed)
        } finally { controller.destroy() }
    }

    @Test fun pauseResumeBetweenFramesCannotReplayClosedPinch() {
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        try {
            AirRuntime.gesturesEnabled = true
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val shadow = org.robolectric.Shadows.shadowOf(service)
            val open = hand()
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            repeat(3) { publish(open, 1000L + it * 100L) }
            looper.idle()
            AirRuntime.controlMode = ControlMode.PAUSED
            AirRuntime.controlMode = ControlMode.ARMED
            repeat(4) { publish(closed, 1334L + it * 134L); looper.idle() }
            assertTrue(shadow.gesturesDispatched.isEmpty())
            publish(open, 1900L)
            looper.idle()
            publish(closed, 2034L)
            looper.idle()
            assertEquals(1, shadow.gesturesDispatched.size)
        } finally { controller.destroy() }
    }

    private fun assertSlowCameraPinchDispatchesOneTap(open: List<NormalizedLandmark>) {
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        val instance = AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }
        instance.set(null, service)
        try {
            AirRuntime.gesturesEnabled = true
            AirRuntime.resetActionDispatchTelemetry()
            val shadow = org.robolectric.Shadows.shadowOf(service)
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            publish(open, 1000L, delayMs = 500L)
            publish(open, 1200L, delayMs = 500L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            publish(closed, 1400L, delayMs = 500L)
            assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
            val anchor = AirRuntime.pointerSnapshot()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Recognition must inject before release", 1, shadow.gesturesDispatched.size)
            publish(open, 1600L, delayMs = 500L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("The full camera-to-accessibility path must request a tap", 1, shadow.gesturesDispatched.size)
            val tap = shadow.gesturesDispatched.single()
            assertFalse("A short pinch must be a complete tap, not a stuck held touch", tap.description().getStroke(0).willContinue())
            tap.callback()!!.onCompleted(tap.description())
            assertEquals(1L, AirRuntime.state.value.actionDispatchTelemetry.completed)
            assertEquals(anchor.x, AirRuntime.pointerX, .0001f)
            assertEquals(anchor.y, AirRuntime.pointerY, .0001f)
            publish(open, 1800L, delayMs = 500L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(1, shadow.gesturesDispatched.size)
        } finally { controller.destroy() }
    }

    @Test
    fun delayedPointerPinchCancelsAcrossStaleResultAndDisarm() {
        AirRuntime.gesturesEnabled = true
        val open = hand()
        val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
        publish(open, 1000L, delayMs = 500L)
        publish(open, 1200L, delayMs = 500L)
        publish(closed, 1400L, delayMs = 500L)
        assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
        publish(closed, 1600L, delayMs = 601L)
        assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
        publish(closed, 1800L, delayMs = 500L)
        assertEquals("Catch-up frame must not restore touch authority", PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
        publish(closed, 2000L, delayMs = 500L)
        assertEquals("Held contact cannot replay after catch-up", PointerInteractionPhase.AIMING, AirRuntime.pointerInteraction)
        AirRuntime.controlMode = ControlMode.PAUSED
        publish(closed, 2200L, delayMs = 500L)
        assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
        assertFalse(AirRuntime.pointerTracking)
    }

    @Test
    fun delayedBriefGapRetainsSameHandFilterHistory() {
        TestingTools.setFilterMode(PointerFilterMode.VC49)
        publish(hand(), 1000L, delayMs = 500L)
        val previous = AirRuntime.pointerSnapshot()
        publish(emptyList(), 1131L, delayMs = 500L)
        publish(hand().toMutableList().apply { this[8] = NormalizedLandmark.create(.8f, .65f, 0f) },
            1200L, delayMs = 500L)
        assertTrue("Retention uses observed time, not camera age plus gap",
            kotlin.math.abs(AirRuntime.pointerX - previous.x) < .06f)
    }

    @Test
    fun delayedClassifierEvidenceStillCannotConfirmCommands() {
        AirRuntime.pointerEnabled = false
        assertClassifierAgeRejected(500L)
    }

    @Test fun unsynchronizedSensorEpochDoesNotCreateStaleRejections() {
        publish(hand(), 1_000L, delayMs = 100_000L, measuredAgeMs = 100L)
        publish(hand(), 1_200L, delayMs = 100_000L, measuredAgeMs = 100L)
        assertTrue(AirRuntime.pointerTracking)
        assertEquals(PointerFeedback.TRACKING, AirRuntime.pointerFeedback)
        // A real processing backlog is still stale regardless of clock origin.
        publish(hand(), 1_400L, delayMs = 100_000L, measuredAgeMs = 601L)
        assertFalse(AirRuntime.pointerTracking)
        assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
    }

    @Test fun slowCadenceGapKeepsCursorPositionButCancelsTouchImmediately() {
        AirRuntime.gesturesEnabled = true
        publish(hand(), 1000L)
        publish(hand(), 1200L)
        val point = AirRuntime.pointerSnapshot()
        publish(emptyList(), 1400L)
        assertEquals(PointerFeedback.COASTING, AirRuntime.pointerFeedback)
        assertFalse("Held position is not fresh evidence", AirRuntime.pointerTracking)
        assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
        assertEquals(point.x, AirRuntime.pointerX, 0f)
        assertEquals(point.y, AirRuntime.pointerY, 0f)
        publish(emptyList(), 1800L)
        assertEquals(PointerFeedback.NO_HAND, AirRuntime.pointerFeedback)
    }

    @Test fun landmarkPoseUsesItsSavedMappingThroughTheFullEngine() {
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, service)
        try {
            ActionMappingStore(context).setMapping(RegisteredGesture.SHAKA, AirAction.BACK)
            AirRuntime.pointerEnabled = false
            AirRuntime.gesturesEnabled = true
            val pose = LandmarkGestureRecognizerTest.pose(RegisteredGesture.SHAKA).map {
                NormalizedLandmark.create(it.x, it.y, it.z)
            }
            val neutralPose = LandmarkGestureRecognizerTest.pose(null).map {
                NormalizedLandmark.create(it.x, it.y, it.z)
            }
            primeClassifier(neutralPose)
            repeat(8) { publish(pose, 1250L + it * 40L) }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Shaka", AirRuntime.lastGesture)
            assertEquals("Owned landmark gesture must reach native dispatch once", 1,
                org.robolectric.Shadows.shadowOf(service).globalActionsPerformed.size)
        } finally {
            prefs.edit().remove("gesture_SHAKA").commit()
            controller.destroy()
        }
    }

    @Test fun recordedDeviceLatencyCanConfirmMappedCommandsExactlyOnce() {
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, service)
        try {
            AirRuntime.gesturesEnabled = true
            primeClassifier()
            val ages = listOf(242L, 231L, 225L, 255L, 248L, 318L, 250L, 245L)
            ages.forEachIndexed { index, age ->
                publish(hand(), 1250L + index * 134L, gestureName = "Victory", delayMs = age)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
                org.robolectric.Shadows.shadowOf(service).globalActionsPerformed)
        } finally { controller.destroy() }
    }

    @Test fun briefRatioRejectedTransitionPreservesOneNativeCommandWithoutRearmingIt() {
        withMappedBackService { shadow ->
            primeClassifier()
            val transition = hand().toMutableList().apply {
                this[8] = NormalizedLandmark.create(.5f, .85f, 0f)
            }
            // The recorded case had 133 ms to the ratio rejection. Recovered command
            // evidence must still satisfy the short confirmation window before acting.
            publish(transition, 1333L, gestureName = "Victory", delayMs = 229L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(shadow.globalActionsPerformed.isEmpty())
            confirmGesture(1433L, delayMs = 231L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
                shadow.globalActionsPerformed)
            publish(transition, 1633L)
            repeat(8) { publish(hand(), 1733L + it * 100L, gestureName = "Victory") }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Rejected None and persistent pose cannot replay", 1, shadow.globalActionsPerformed.size)
            publish(hand(), 2533L); publish(hand(), 2633L)
            confirmGesture(2733L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Only genuine neutral rearms", 2, shadow.globalActionsPerformed.size)
        }
    }

    @Test fun prolongedRatioRejectionCannotConsumeFirstNativeCommand() {
        withMappedBackService { shadow ->
            primeClassifier()
            val transition = hand().toMutableList().apply {
                this[8] = NormalizedLandmark.create(.5f, .85f, 0f)
            }
            for (t in 1300L..1600L step 100L) publish(transition, t)
            repeat(8) { publish(hand(), 1700L + it * 100L, gestureName = "Victory") }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Only valid recovery dispatches the first occurrence once", 1,
                shadow.globalActionsPerformed.size)
            publish(hand(), 2500L); publish(hand(), 2600L)
            confirmGesture(2700L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(2, shadow.globalActionsPerformed.size)
        }
    }

    @Test fun queuedPinchExpiresBeforeNativeTap() {
        withMappedBackService { shadow ->
            AirRuntime.gesturesEnabled = false
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand()
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            repeat(4) { publish(open, 1000L + it * 100L); looper.idle() }
            publish(closed, 1400L, delayMs = 590L)
            assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(11))
            looper.idle()
            assertTrue("A camera tap past its 600 ms budget must never reach Android", shadow.gesturesDispatched.isEmpty())

            // A physical release and a new contact can still dispatch normally.
            repeat(4) { publish(open, 1500L + it * 100L); looper.idle() }
            publish(closed, 1900L, delayMs = 590L)
            looper.idle()
            assertEquals("Preserve the existing pointer-tap age allowance", 1, shadow.gesturesDispatched.size)
        }
    }

    @Test fun queuedClassifierActionExpiresBeforeAndroidDispatch() {
        withMappedBackService { shadow ->
            primeClassifier()
            confirmGesture(1333L, delayMs = 340L)
            assertEquals(AirAction.BACK, AirRuntime.state.value.actionFeedback?.action)
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(11))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue("A classifier action past its 350 ms budget must never reach Android",
                shadow.globalActionsPerformed.isEmpty())
        }
    }

    @Test fun pointerPinchAndMappedCommandsRunIndependently() {
        withMappedBackService { shadow ->
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            AirRuntime.gesturesEnabled = false
            AirRuntime.pointerClickingEnabled = true
            val open = hand()
            val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
            repeat(4) { publish(open, 1000L + it * 100L); looper.idle() }
            repeat(3) { publish(closed, 1400L + it * 100L); looper.idle() }
            assertEquals("Pointer taps must work with commands off", 1, shadow.gesturesDispatched.size)
            val tap = shadow.gesturesDispatched.single()
            tap.callback()!!.onCompleted(tap.description())
            AirRuntime.pointerClickingEnabled = false
            AirRuntime.gesturesEnabled = true
            repeat(4) { publish(open, 1800L + it * 100L); looper.idle() }
            repeat(3) { publish(closed, 2200L + it * 100L); looper.idle() }
            assertEquals("Pointer clicking switch blocks contact", 1, shadow.gesturesDispatched.size)
            repeat(4) { publish(open, 2600L + it * 100L); looper.idle() }
            confirmGesture(3000L, open); looper.idle()
            assertEquals("Commands remain available with clicking off", 1, shadow.globalActionsPerformed.size)
        }
    }

    @Test fun projectedContactWithDepthDisagreementDispatchesOneAnchoredTap() {
        withMappedBackService { shadow ->
            AirRuntime.gesturesEnabled = false
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            val open = hand()
            repeat(4) { publish(open, 1000L + it * 100L); looper.idle() }
            val target = AirRuntime.pointerSnapshot()
            val closed = open.toMutableList().apply {
                this[4] = NormalizedLandmark.create(.56f, .65f, -.05f)
            }
            publish(closed, 1400L); looper.idle()
            assertEquals(PointerInteractionPhase.PRESSED, AirRuntime.pointerInteraction)
            assertEquals(target.x, AirRuntime.pointerX, .0001f)
            assertEquals(target.y, AirRuntime.pointerY, .0001f)
            assertEquals("Contact must reach native dispatch with commands disabled", 1, shadow.gesturesDispatched.size)
            val tap = shadow.gesturesDispatched.single()
            tap.callback()!!.onCompleted(tap.description())
            repeat(4) { publish(closed, 1500L + it * 100L); looper.idle() }
            assertEquals("Depth refits during held contact cannot repeat", 1, shadow.gesturesDispatched.size)
            assertTrue(shadow.globalActionsPerformed.isEmpty())
        }
    }

    @Test fun depthSeparatedProjectedContactCannotReachNativeDispatch() {
        withMappedBackService { shadow ->
            AirRuntime.gesturesEnabled = false
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            repeat(4) { publish(hand(), 1000L + it * 100L); looper.idle() }
            val overlap = hand().toMutableList().apply {
                this[4] = NormalizedLandmark.create(.55f, .65f, -.08f)
            }
            repeat(4) { publish(overlap, 1400L + it * 100L); looper.idle() }
            assertTrue("The pointer must still track without granting contact authority", AirRuntime.pointerTracking)
            assertTrue("Visible overlap with clear depth separation cannot tap", shadow.gesturesDispatched.isEmpty())
        }
    }

    @Test fun quarterTurnContactVetoUsesUnrotatedSensorDepthUnits() {
        withMappedBackService { shadow ->
            AirRuntime.gesturesEnabled = false
            GestureRecognitionEngine::class.java.getDeclaredField("frameAspectRatio")
                .apply { isAccessible = true }.set(engine, .75f)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            fun sensor(points: List<NormalizedLandmark>) = points.map {
                // Inverse of the 270-degree x/y rotation; z stays in sensor-width units.
                NormalizedLandmark.create(1f - it.y(), it.x(), it.z())
            }
            repeat(4) { publish(sensor(hand()), 1000L + it * 100L, rotationDegrees = 270); looper.idle() }
            val separated = hand().toMutableList().apply {
                this[4] = NormalizedLandmark.create(.55f, .65f, -.051f)
            }
            publish(sensor(separated), 1400L, rotationDegrees = 270); looper.idle()
            assertTrue(AirRuntime.pointerTracking)
            assertTrue(".051 / .15 is .34, not .255: reject this contact", shadow.gesturesDispatched.isEmpty())
            val contact = separated.toMutableList().apply {
                this[4] = NormalizedLandmark.create(.55f, .65f, -.035f)
            }
            publish(sensor(contact), 1500L, rotationDegrees = 270); looper.idle()
            assertEquals("A smaller depth discrepancy still permits observed contact", 1, shadow.gesturesDispatched.size)
            val tap = shadow.gesturesDispatched.single()
            tap.callback()!!.onCompleted(tap.description())
        }
    }

    @Test fun trustedAnchorSurvivesBriefIndexJumpAndMissingTipWithoutRepeatingTap() {
        withMappedBackService { shadow ->
            AirRuntime.gesturesEnabled = false
            TestingTools.setFilterMode(PointerFilterMode.PRECISION)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            repeat(4) { publish(hand(), 1000L + it * 100L); looper.idle() }
            val target = AirRuntime.pointerSnapshot()
            val contact = hand().toMutableList().apply {
                this[4] = NormalizedLandmark.create(.56f, .65f, 0f)
                this[8] = NormalizedLandmark.create(.95f, .05f, 0f)
            }
            publish(contact, 1400L); looper.idle()
            assertTrue(AirRuntime.pointerTracking)
            assertEquals(target.x, AirRuntime.pointerX, .0001f)
            assertEquals(target.y, AirRuntime.pointerY, .0001f)
            assertEquals("A rejected index jump cannot consume an otherwise valid anchored tap", 1, shadow.gesturesDispatched.size)
            val tap = shadow.gesturesDispatched.single()
            tap.callback()!!.onCompleted(tap.description())
            contact[8] = NormalizedLandmark.create(Float.NaN, Float.NaN, Float.NaN)
            publish(contact, 1500L); looper.idle()
            publish(contact, 1600L); looper.idle()
            assertTrue(AirRuntime.pointerTracking)
            assertFalse("Refits grant no raw calibration evidence", AirRuntime.rawPointerSnapshot().tracking)
            assertEquals(1, shadow.gesturesDispatched.size)
            publish(contact, 1700L); looper.idle()
            assertFalse("The protected target must expire without trusted tip recovery", AirRuntime.pointerTracking)
            assertEquals(1, shadow.gesturesDispatched.size)
            contact[8] = hand()[8]
            publish(contact, 1800L); looper.idle()
            assertEquals("Reacquired closed contact cannot replay", 1, shadow.gesturesDispatched.size)
        }
    }

    @Test fun pauseCannotLendAnOldAnchorToANewClosedContact() {
        withMappedBackService { shadow ->
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            repeat(4) { publish(hand(), 1000L + it * 100L); looper.idle() }
            val approach = hand().toMutableList().apply { this[4] = NormalizedLandmark.create(.60f, .65f, 0f) }
            publish(approach, 1400L); looper.idle()
            AirRuntime.controlMode = ControlMode.PAUSED
            AirRuntime.controlMode = ControlMode.ARMED
            approach[4] = NormalizedLandmark.create(.56f, .65f, 0f)
            approach[8] = NormalizedLandmark.create(Float.NaN, Float.NaN, Float.NaN)
            publish(approach, 1500L); looper.idle()
            assertTrue(shadow.gesturesDispatched.isEmpty())
            assertFalse(AirRuntime.pointerTracking)
        }
    }

    @Test fun partialCustomPoseCanExecuteAndRearmWithoutUnusedJointVisibility() {
        withMappedBackService { shadow ->
            AirRuntime.pointerEnabled = false
            val context = RuntimeEnvironment.getApplication() as Context
            val prefs = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)
            val previous = prefs.getString("gesture_FOUR_FINGERS", null)
            try {
                ActionMappingStore(context).setMapping(RegisteredGesture.FOUR_FINGERS, AirAction.BACK)
                val custom = LandmarkGestureRecognizerTest.pose(RegisteredGesture.FOUR_FINGERS).map {
                    NormalizedLandmark.create(it.x, it.y, it.z)
                }.toMutableList().apply { this[7] = NormalizedLandmark.create(1.1f, .5f, 0f) }
                val neutral = custom.toMutableList().apply {
                    // Ambiguous bends produce no custom pose, while ownership stays identical.
                    for (tip in listOf(8, 12, 16, 20))
                        this[tip] = NormalizedLandmark.create(custom[tip - 3].x() + .10f, .39f, 0f)
                }
                primeClassifier(neutral)
                val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                repeat(6) { publish(custom, 1300L + it * 100L); looper.idle() }
                assertEquals(1, shadow.globalActionsPerformed.size)
                repeat(4) { publish(neutral, 2000L + it * 100L); looper.idle() }
                repeat(6) { publish(custom, 2400L + it * 100L); looper.idle() }
                assertEquals("Confident neutral with the same usable joints can rearm", 2, shadow.globalActionsPerformed.size)
            } finally {
                prefs.edit().apply { if (previous == null) remove("gesture_FOUR_FINGERS") else putString("gesture_FOUR_FINGERS", previous) }.commit()
            }
        }
    }

    private fun withMappedBackService(block: (org.robolectric.shadows.ShadowAccessibilityService) -> Unit) {
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)
        val previous = prefs.getString("gesture_VICTORY", null)
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, service)
        try {
            ActionMappingStore(context).setMapping(RegisteredGesture.VICTORY, AirAction.BACK)
            AirRuntime.gesturesEnabled = true
            block(org.robolectric.Shadows.shadowOf(service))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("gesture_VICTORY") else putString("gesture_VICTORY", previous)
            }.commit()
            controller.destroy()
        }
    }

    @Test fun commandAgeLimitStillRejectsBacklogWhileCursorCanTrack() {
        assertClassifierAgeRejected(351L)
        assertTrue(AirRuntime.pointerTracking)
    }

    private fun assertClassifierAgeRejected(ageMs: Long) {
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, service)
        try {
            AirRuntime.gesturesEnabled = true
            primeClassifier()
            repeat(8) { publish(hand(), 1250L + it * 134L, gestureName = "Victory", delayMs = ageMs) }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue("Stale evidence must not dispatch even after valid neutral",
                org.robolectric.Shadows.shadowOf(service).globalActionsPerformed.isEmpty())
        } finally { controller.destroy() }
    }

    @Test fun weakMissingUnknownAndDisabledEvidenceCannotReplayNativeCommand() {
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)
        prefs.edit().putString("gesture_THUMB_DOWN", "NONE").commit()
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, service)
        try {
            AirRuntime.pointerEnabled = false
            AirRuntime.gesturesEnabled = true
            primeClassifier()
            confirmGesture(1250L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val shadow = org.robolectric.Shadows.shadowOf(service)
            assertEquals(1, shadow.globalActionsPerformed.size)
            var t = 1450L
            for (category in listOf("None", "Thumb_Down", "Unknown", "", null)) {
                repeat(8) {
                    publish(hand(), t, gestureName = category ?: "None",
                        gestureScore = if (category == "None") .1f else .99f,
                        includeGesture = category != null)
                    t += 100L
                }
                repeat(3) { publish(hand(), t, gestureName = "Victory"); t += 100L }
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                assertEquals("$category is not valid release", 1, shadow.globalActionsPerformed.size)
            }
            publish(hand(), t); publish(hand(), t + 100L)
            confirmGesture(t + 150L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Actual confident neutral rearms", 2, shadow.globalActionsPerformed.size)
        } finally {
            prefs.edit().remove("gesture_THUMB_DOWN").commit()
            controller.destroy()
        }
    }

    @Test fun freshEngineDispatchesOnceAndPauseCannotReplayConsumedGesture() {
        val context = RuntimeEnvironment.getApplication() as Context
        val controller = org.robolectric.Robolectric.buildService(AirAccessibilityService::class.java).create()
        val service = controller.get()
        AirAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(service)
        AirRuntime.setForegroundContext(ForegroundContextState(safety = ForegroundSafety.SAFE))
        AirAccessibilityService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, service)
        try {
            AirRuntime.pointerEnabled = false
            AirRuntime.gesturesEnabled = true
            repeat(5) { publish(hand(), 1000L + it * 100L, gestureName = "Victory") }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val shadow = org.robolectric.Shadows.shadowOf(service)
            assertEquals("First valid startup pose dispatches once", 1, shadow.globalActionsPerformed.size)
            AirRuntime.controlMode = ControlMode.PAUSED
            AirRuntime.controlMode = ControlMode.ARMED
            repeat(4) { publish(hand(), 1650L + it * 100L, gestureName = "Victory") }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Pause/resume cannot replay the consumed pose", 1, shadow.globalActionsPerformed.size)
            publish(hand(), 2000L); publish(hand(), 2100L)
            confirmGesture(2150L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(2, shadow.globalActionsPerformed.size)
            engine.close()
            engine = GestureRecognitionEngine(context)
            repeat(5) { publish(hand(), 2200L + it * 100L, gestureName = "Victory") }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("A fresh engine accepts its first occurrence exactly once", 3,
                shadow.globalActionsPerformed.size)
        } finally { controller.destroy() }
    }

    private fun primeClassifier(pose: List<NormalizedLandmark> = hand(), start: Long = 1000L) {
        // First frame establishes geometry/ownership; then 100 ms of fresh neutral.
        publish(pose, start); publish(pose, start + 100L); publish(pose, start + 200L)
    }

    private fun confirmGesture(
        start: Long,
        landmarks: List<NormalizedLandmark> = hand(),
        gestureName: String = "Victory",
        delayMs: Long = 0L
    ) {
        publish(landmarks, start, gestureName = gestureName, delayMs = delayMs)
        publish(landmarks, start + 100L, gestureName = gestureName, delayMs = delayMs)
    }

    private fun hand(): List<NormalizedLandmark> = MutableList(21) {
        NormalizedLandmark.create(0.5f, 0.5f, 0f)
    }.apply {
        this[5] = NormalizedLandmark.create(0.4f, 0.5f, 0f)
        this[17] = NormalizedLandmark.create(0.6f, 0.5f, 0f)
        this[8] = NormalizedLandmark.create(0.5f, 0.65f, 0f)
        this[12] = NormalizedLandmark.create(0.55f, 0.65f, 0f)
    }

    @Test fun calibrationObservationUsesUptimeEvenWhenCameraClockIncludesSleep() {
        AirRuntime.controlMode = ControlMode.READY
        val before = android.os.SystemClock.uptimeMillis()
        // REALTIME camera timestamps include sleep; the activity's delivery-age clock does not.
        val cameraTimestamp = before + 3_600_000L
        publish(hand(), cameraTimestamp, delayMs = 100L, measuredAgeMs = 100L)
        val frame = requireNotNull(AirRuntime.state.value.calibrationGesture)
        val after = android.os.SystemClock.uptimeMillis()
        assertEquals("Gesture sample timing must retain its camera domain", cameraTimestamp, frame.timestampMs)
        assertTrue("UI observation must use uptime, independently of the camera clock",
            frame.observedAtMs in before..after)
        assertTrue("Fresh calibration evidence must pass the activity's delivery-age check",
            after - frame.observedAtMs in 0L..350L)
    }

    @Test fun disarmedCalibrationPublishesOnlyFreshOwnedEvidenceAndStopRevokesIt() {
        AirRuntime.controlMode = ControlMode.READY
        publish(hand(),1000L,delayMs=100L)
        val frame = AirRuntime.state.value.calibrationGesture
        assertEquals(1000L,frame?.timestampMs)
        assertEquals(AirRuntime.actionEpoch,frame?.epoch)
        assertFalse(AirRuntime.pointerTracking)
        publish(hand(),1200L,delayMs=500L)
        org.junit.Assert.assertNull(AirRuntime.state.value.calibrationGesture)
        assertTrue("Manual preview remains independent of action age",AirRuntime.rawPointerSnapshot().tracking)
        publish(hand(),1400L,delayMs=100L)
        org.junit.Assert.assertNotNull(AirRuntime.state.value.calibrationGesture)
        engine.stop()
        org.junit.Assert.assertNull(AirRuntime.state.value.calibrationGesture)
    }

    private fun publish(landmarks: List<NormalizedLandmark>, timestamp: Long, rawHandedness: String = "Left", gestureName: String = "None", delayMs: Long = 0L, measuredAgeMs: Long? = null, gestureScore: Float = .99f, includeGesture: Boolean = true, rotationDegrees: Int = 0, inputEpoch: Long? = null) {
        val hands = if (landmarks.isEmpty()) emptyList() else listOf(
            LandmarkProto.NormalizedLandmarkList.newBuilder().addAllLandmark(landmarks.map {
                LandmarkProto.NormalizedLandmark.newBuilder().setX(it.x()).setY(it.y()).setZ(it.z()).build()
            }).build()
        )
        val handedness = if (landmarks.isEmpty()) emptyList() else listOf(
            ClassificationProto.ClassificationList.newBuilder().addClassification(
                ClassificationProto.Classification.newBuilder().setScore(1f).setLabel(rawHandedness).build()
            ).build()
        )
        // MediaPipe's package-private factory consumes the same protobuf messages as camera inference.
        val factory = GestureRecognizerResult::class.java.getDeclaredMethod(
            "create", List::class.java, List::class.java, List::class.java, List::class.java, java.lang.Long.TYPE
        ).apply { isAccessible = true }
        val gestures = if (landmarks.isEmpty()) emptyList() else if (!includeGesture) listOf(
            ClassificationProto.ClassificationList.newBuilder().build()
        ) else listOf(
            ClassificationProto.ClassificationList.newBuilder().addClassification(
                ClassificationProto.Classification.newBuilder().setScore(gestureScore).setLabel(gestureName).build()
            ).build()
        )
        val result = factory.invoke(null, hands, emptyList<Any>(), handedness, gestures, timestamp) as GestureRecognizerResult
        if (inputEpoch != null) {
            val method = GestureRecognitionEngine::class.java.getDeclaredMethod(
                "publishWithAge",GestureRecognizerResult::class.java,java.lang.Long.TYPE,
                java.lang.Long.TYPE,java.lang.Integer.TYPE,java.lang.Long.TYPE,java.lang.Long.TYPE
            ).apply { isAccessible = true }
            method.invoke(engine,result,timestamp,timestamp + delayMs,rotationDegrees,measuredAgeMs ?: delayMs,inputEpoch)
            return
        }
        if (measuredAgeMs != null) {
            val method = GestureRecognitionEngine::class.java.getDeclaredMethod(
                "publishWithAge", GestureRecognizerResult::class.java, java.lang.Long.TYPE,
                java.lang.Long.TYPE, java.lang.Integer.TYPE, java.lang.Long.TYPE
            ).apply { isAccessible = true }
            method.invoke(engine, result, timestamp, timestamp + delayMs, rotationDegrees, measuredAgeMs)
            return
        }
        val method = GestureRecognitionEngine::class.java.getDeclaredMethod(
            "publish", GestureRecognizerResult::class.java, java.lang.Long.TYPE, java.lang.Long.TYPE, java.lang.Integer.TYPE
        ).apply { isAccessible = true }
        method.invoke(engine, result, timestamp, timestamp + delayMs, rotationDegrees)
    }

    @Test fun actualHeldPinchPicksUpMovesAndDropsWithoutExtraTap() =
        assertHeldPinchPicksUpMovesAndDropsWithoutExtraTap()

    @Test fun quickPinchInDragModeTapsOnceAtOriginalTarget() = assertQuickPinchTap()

    @Test fun lateReleaseStillTapsOriginalTargetOnce() = assertQuickPinchTap(irregular = true)

    @Test fun latePickupStillMovesAndDropsOnce() =
        assertHeldPinchPicksUpMovesAndDropsWithoutExtraTap(pickupAt = 1700L)

    private fun assertQuickPinchTap(irregular: Boolean = false) {
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("pointer_dragging_enabled", true).commit()
        try {
            withMappedBackService { shadow ->
                val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                val open = hand()
                val closed = open.toMutableList().apply { this[4] = NormalizedLandmark.create(.56f, .65f, 0f) }
                repeat(4) { publish(open, 1000L + it * 100L); looper.idle() }
                val x = AirRuntime.pointerX
                publish(closed, 1400L); looper.idle()
                if (irregular) {
                    publish(closed, 1524L); looper.idle()
                }
                val releaseAt = if (irregular) 1724L else 1500L
                assertTrue(shadow.gesturesDispatched.isEmpty())
                publish(open.map { NormalizedLandmark.create(it.x() + .04f, it.y(), it.z()) }, releaseAt)
                looper.idle()
                assertEquals(x, AirRuntime.pointerX, .001f)
                val tap = shadow.gesturesDispatched.single()
                assertFalse(tap.description().getStroke(0).willContinue())
                tap.callback()!!.onCompleted(tap.description())
                publish(open, releaseAt + 100L); looper.idle()
                assertEquals(1, shadow.gesturesDispatched.size)
            }
        } finally { prefs.edit().remove("pointer_dragging_enabled").commit() }
    }

    @Test fun establishedDragSurvivesOneMissingMiddleTipAndReleasesOnce() =
        assertHeldPinchPicksUpMovesAndDropsWithoutExtraTap(interrupted = true)

    private fun assertHeldPinchPicksUpMovesAndDropsWithoutExtraTap(pickupAt: Long = 1600L, interrupted: Boolean = false) {
        AirRuntime.resetActionDispatchTelemetry()
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("pointer_dragging_enabled", true).commit()
        try {
            withMappedBackService { shadow ->
                AirRuntime.gesturesEnabled = false
                val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                val open = hand().toMutableList().apply {
                    if (AirRuntime.pointerAnchor == PointerAnchor.PALM_CENTER)
                        this[8] = NormalizedLandmark.create(.42f, .65f, 0f)
                }
                val closed = open.toMutableList().apply {
                    this[AirRuntime.pointerAnchor.contactTip] = NormalizedLandmark.create(.56f, .65f, 0f)
                }
                repeat(4) { publish(open, 1000L + it * 100L); looper.idle() }
                publish(closed, 1400L); looper.idle()
                publish(closed, 1500L); looper.idle()
                assertTrue(shadow.gesturesDispatched.isEmpty())
                publish(closed, pickupAt); looper.idle()
                val down = shadow.gesturesDispatched.single()
                assertTrue("Sustained contact must keep the native finger down", down.description().getStroke(0).willContinue())
                down.callback()!!.onCompleted(down.description())
                if (interrupted) {
                    val partial = closed.toMutableList().apply {
                        this[12] = NormalizedLandmark.create(1.1f, .65f, 0f)
                    }
                    publish(partial, pickupAt + 50L); looper.idle()
                    assertEquals("Missing contact evidence must freeze the stroke", 1, shadow.gesturesDispatched.size)
                    assertTrue(AirAccessibilityService.instance!!.pinchDragActive)
                }
                val moved = closed.map { NormalizedLandmark.create(it.x() + .04f, it.y(), it.z()) }
                publish(moved, pickupAt + 100L); looper.idle()
                val move = shadow.gesturesDispatched.last()
                assertEquals(2, shadow.gesturesDispatched.size)
                assertTrue(move.description().getStroke(0).willContinue())
                move.callback()!!.onCompleted(move.description())
                publish(open.map { NormalizedLandmark.create(it.x() + .04f, it.y(), it.z()) }, pickupAt + 200L); looper.idle()
                val up = shadow.gesturesDispatched.last()
                assertEquals(3, shadow.gesturesDispatched.size)
                assertFalse("Separation ends the same touch", up.description().getStroke(0).willContinue())
                up.callback()!!.onCompleted(up.description())
                val droppedX = AirRuntime.pointerX
                publish(open.map { NormalizedLandmark.create(it.x() + .04f, it.y(), it.z()) }, pickupAt + 300L); looper.idle()
                assertTrue("Aiming after drop must not snap back to the pickup anchor",
                    kotlin.math.abs(AirRuntime.pointerX - droppedX) < .01f)
                assertEquals(1L, AirRuntime.state.value.actionDispatchTelemetry.completed)
                assertTrue(shadow.globalActionsPerformed.isEmpty())
            }
        } finally { prefs.edit().remove("pointer_dragging_enabled").commit() }
    }

    @Test fun mappedGestureCanStillReleaseMappedDrag() {
        withMappedBackService { shadow ->
            val context = RuntimeEnvironment.getApplication() as Context
            ActionMappingStore(context).setMapping(RegisteredGesture.VICTORY, AirAction.POINTER_DRAG)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            repeat(4) { publish(hand(), 1000L + it * 100L); looper.idle() }
            val service = AirAccessibilityService.instance!!
            service.dispatch(AirAction.POINTER_DRAG); looper.idle()
            val down = shadow.gesturesDispatched.single()
            assertTrue(service.precisionDragActive)
            down.callback()!!.onCompleted(down.description())
            confirmGesture(1400L); looper.idle()
            assertFalse("Mapped drag must not suppress its own release gesture", service.precisionDragActive)
            assertEquals(2, shadow.gesturesDispatched.size)
            assertFalse(shadow.gesturesDispatched.last().description().getStroke(0).willContinue())
        }
    }

    /** A small textured fingertip moves against a fixed background; the palm can vanish. */
    private fun publishTipImage(points: List<NormalizedLandmark>, timestamp: Long, dx: Int,
        rawLabel: String = "Left", flat: Boolean = false, ageMs: Long = 0L) {
        val w = 120
        val h = 120
        val texture = java.util.Random(317L).let { r -> IntArray(21 * 21) { r.nextInt(256) } }
        val buffer = java.nio.ByteBuffer.allocate(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val tx = x - (60 + dx) + 10
            val ty = y - 78 + 10
            val value = if (!flat && tx in 0..20 && ty in 0..20) texture[ty * 21 + tx] else 80
            buffer.put(value.toByte()); buffer.put(value.toByte()); buffer.put(value.toByte()); buffer.put(255.toByte())
        }
        buffer.rewind()
        val pixels = RgbaFrameData(buffer, w, h, w * 4, 4, 0, timestamp * 1_000_000L, "")
        val field = GestureRecognitionEngine::class.java.getDeclaredField("currentPixels").apply { isAccessible = true }
        field.set(engine, pixels)
        try { publish(points, timestamp, rawHandedness = rawLabel, measuredAgeMs = ageMs) }
        finally { field.set(engine, null) }
    }

    @Test fun partialInvalidTipHandsOffToImageTrackingBeforeModelDisappears() {
        withMappedBackService { shadow ->
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            repeat(4) { publishTipImage(hand(), 1000L + it * 100L, 0); looper.idle() }
            val positions = mutableListOf<Float>()
            val broken = hand().toMutableList().apply { this[8] = NormalizedLandmark.create(Float.NaN, .65f, 0f) }
            publishTipImage(broken, 1400L, 3)
            assertEquals("A partial failed result must not erase the acquired fingertip", .525f,
                AirRuntime.rawPointerSnapshot().x, .001f)
            // Continue well beyond ownership/visibility grace without model landmarks.
            repeat(30) { i ->
                val dx = 3 + i % 12
                publishTipImage(emptyList(), 1500L + i * 100L, dx)
                looper.idle()
                positions += AirRuntime.pointerX
                assertTrue("Image-only movement must reach the real visible pointer overlay",
                    AirAccessibilityService.instance!!.isVisibleTapTargetReady(AirRuntime.actionEpoch,
                        AirRuntime.pointerX, AirRuntime.pointerY))
                assertEquals("Actual fingertip image motion must survive sustained model dropout",
                    (60 + dx) / 120f, AirRuntime.rawPointerSnapshot().x, .001f)
                assertEquals(PointerFeedback.COASTING, AirRuntime.pointerFeedback)
                assertFalse("Image tracking must not invent hand/contact evidence", AirRuntime.pointerTracking)
            }
            assertTrue("Selected/display pointer must follow the image trajectory rather than freeze",
                positions.max() - positions.min() > .05f)
            assertTrue(shadow.gesturesDispatched.isEmpty())
            assertTrue(shadow.globalActionsPerformed.isEmpty())
        }
    }

    @Test fun establishedRightTipKeepsImageIdentityWhenOnlyTipAndUnknownHandLabelRemain() {
        withMappedBackService { shadow ->
            AirRuntime.handPreference = ControlHandPreference.RIGHT
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            repeat(4) { publishTipImage(hand(), 1000L + it * 100L, 0); looper.idle() }
            val acquiredX = AirRuntime.pointerX
            val onlyTip = MutableList(21) { NormalizedLandmark.create(Float.NaN, Float.NaN, 0f) }
                .apply { this[8] = NormalizedLandmark.create(.15f, .15f, 0f) }
            repeat(12) { i ->
                publishTipImage(onlyTip, 1400L + i * 100L, i + 1, rawLabel = "Unknown")
                looper.idle()
                assertEquals("Use the established visible tip, not a refitted partial-hand guess",
                    (61 + i) / 120f, AirRuntime.rawPointerSnapshot().x, .001f)
            }
            assertTrue(shadow.gesturesDispatched.isEmpty())
            assertTrue(shadow.globalActionsPerformed.isEmpty())
            assertTrue("The displayed pointer must move with the known fingertip", AirRuntime.pointerX < acquiredX - .06f)
        }
    }

    @Test fun imageOnlyTipCannotSurviveOcclusionOrBorrowStaleFrameAuthority() {
        repeat(4) { publishTipImage(hand(), 1000L + it * 100L, 0) }
        publishTipImage(emptyList(), 1400L, 3)
        val before = AirRuntime.pointerSnapshot()
        publishTipImage(emptyList(), 1500L, 6, flat = true)
        assertEquals(before.x, AirRuntime.pointerX, .0001f)
        assertEquals(before.y, AirRuntime.pointerY, .0001f)
        publishTipImage(emptyList(), 1600L, 9)
        assertEquals("A lost image track needs model reacquisition", before.x, AirRuntime.pointerX, .0001f)
        publishTipImage(hand(), 1700L, 0)
        val reseeded = AirRuntime.pointerSnapshot()
        publishTipImage(emptyList(), 1800L, 8, ageMs = 601L)
        assertEquals("A stale exposure cannot move even an otherwise recognizable fingertip",
            reseeded.x, AirRuntime.pointerX, .0001f)
        AirRuntime.controlMode = ControlMode.PAUSED
        publishTipImage(emptyList(), 1900L, 10)
        assertFalse(AirRuntime.pointerTracking)
    }

    @Test fun modelTipPositionRemainsIndependentOfAllOtherLandmarks() {
        publish(hand(), 1000L)
        val onlyTip = MutableList(21) { NormalizedLandmark.create(Float.NaN, Float.NaN, 0f) }
            .apply { this[8] = NormalizedLandmark.create(.58f, .65f, 0f) }
        publish(onlyTip, 1100L)
        assertTrue("A valid landmark 8 can move the pointer without palm/wrist/finger joints", AirRuntime.pointerTracking)
        assertEquals(.58f, AirRuntime.rawPointerSnapshot().x, .0001f)
        assertEquals(PointerInteractionPhase.IDLE, AirRuntime.pointerInteraction)
    }
}
