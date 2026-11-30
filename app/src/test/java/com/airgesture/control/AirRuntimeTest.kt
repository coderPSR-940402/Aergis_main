package com.airgesture.control

import com.airgesture.control.filtering.PoseGeometryEvidence
import com.airgesture.control.filtering.PoseGeometryRejectionReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AirRuntimeTest {
    @Test fun mappedPauseRevokesQueuedInputAndRequiresAnArmedLiveSession() {
        val oldMode = AirRuntime.controlMode
        val oldRunning = AirRuntime.running
        val oldPointer = AirRuntime.state.value.pointer
        try {
            AirRuntime.running = true
            AirRuntime.controlMode = ControlMode.READY
            assertFalse(AirRuntime.pauseArmedControl())
            AirRuntime.controlMode = ControlMode.ARMED
            AirRuntime.setPointerState(.5f, .5f, true)
            val epoch = AirRuntime.actionEpoch
            assertTrue(AirRuntime.pauseArmedControl())
            assertEquals(ControlMode.PAUSED, AirRuntime.controlMode)
            assertTrue(AirRuntime.actionEpoch > epoch)
            assertFalse(AirRuntime.state.value.pointer.tracking)
            assertFalse(AirRuntime.pauseArmedControl())
        } finally {
            AirRuntime.running = oldRunning
            AirRuntime.controlMode = oldMode
            AirRuntime.setPointerState(oldPointer.x, oldPointer.y, oldPointer.tracking)
        }
    }
    @Test fun returningToTheSameControlModeCannotReauthorizeOldCameraInput() {
        val previous = AirRuntime.controlMode
        try {
            AirRuntime.controlMode = ControlMode.ARMED
            val captured = AirRuntime.state.value.inputEpoch
            AirRuntime.controlMode = ControlMode.PAUSED
            AirRuntime.controlMode = ControlMode.ARMED
            assertTrue(AirRuntime.state.value.inputEpoch > captured)
            val current = AirRuntime.state.value.inputEpoch
            AirRuntime.controlMode = ControlMode.ARMED
            assertEquals("No-op state writes do not discard current input",current,AirRuntime.state.value.inputEpoch)
        } finally { AirRuntime.controlMode = previous }
    }

    @Test fun exposureBoundaryAdvancesOnlyWhenCameraAuthorityChanges() {
        val before = AirRuntime.state.value
        ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(20))
        AirRuntime.invalidatePendingActions(clearSelection = false)
        assertEquals(before.inputEpochStartedElapsedNs, AirRuntime.state.value.inputEpochStartedElapsedNs)
        AirRuntime.invalidatePendingActions()
        assertEquals(android.os.SystemClock.elapsedRealtimeNanos(), AirRuntime.state.value.inputEpochStartedElapsedNs)
        assertTrue(AirRuntime.state.value.inputEpochStartedElapsedNs > before.inputEpochStartedElapsedNs)
    }

    @Test fun visionRevocationCannotStarveCurrentCameraFrames() {
        val before = AirRuntime.state.value
        AirRuntime.invalidatePendingActions(clearSelection = false)
        assertTrue(AirRuntime.actionEpoch > before.actionEpoch)
        assertEquals(before.inputEpoch,AirRuntime.state.value.inputEpoch)
        AirRuntime.invalidatePendingActions(invalidateFrames = false)
        assertEquals(before.inputEpoch,AirRuntime.state.value.inputEpoch)
        AirRuntime.invalidatePendingActions()
        assertTrue("External configuration invalidation revokes input provenance",
            AirRuntime.state.value.inputEpoch > before.inputEpoch)
    }

    @Test
    fun pointerToggleInvalidatesQueuedAndHeldActionsOnlyWhenChanged() {
        AirRuntime.pointerEnabled = true
        val before = AirRuntime.actionEpoch
        AirRuntime.pointerEnabled = false
        assertTrue(AirRuntime.actionEpoch > before)
        val disabled = AirRuntime.actionEpoch
        AirRuntime.pointerEnabled = false
        assertEquals(disabled, AirRuntime.actionEpoch)
        AirRuntime.pointerEnabled = true
    }

    @Test
    fun visionFailureRevokesGestureAuthorityWhenPointerIsDisabled() {
        AirRuntime.pointerEnabled = false
        val before = AirRuntime.actionEpoch
        AirRuntime.revokeVisionAuthority()
        assertTrue("Vision failure must invalidate queued gesture actions", AirRuntime.actionEpoch > before)
        AirRuntime.pointerEnabled = true
    }

    @Test fun briefVisionLossRevokesQueuedActionsButKeepsSelectionAuthority() {
        val before = AirRuntime.state.value
        AirRuntime.invalidatePendingActions(clearSelection = false)
        assertTrue(AirRuntime.actionEpoch > before.actionEpoch)
        assertEquals(before.selectionEpoch, AirRuntime.state.value.selectionEpoch)
        AirRuntime.controlMode = ControlMode.OFF
        val off = AirRuntime.state.value.selectionEpoch
        AirRuntime.controlMode = ControlMode.ARMED
        assertTrue(AirRuntime.state.value.selectionEpoch > off)
        AirRuntime.invalidatePendingActions()
        assertTrue(AirRuntime.state.value.selectionEpoch > off + 1L)
        AirRuntime.controlMode = ControlMode.OFF
    }

    @Test
    fun pointerStateIsClampedAndPublishedAsOneSnapshot() {
        AirRuntime.setPointerState(-0.5f, 1.5f, tracking = true)

        val state = AirRuntime.state.value
        assertEquals(0f, state.pointerX, 0f)
        assertEquals(1f, state.pointerY, 0f)
        assertTrue(state.pointerTracking)
        assertEquals(state.pointer, AirRuntime.pointerSnapshot())

        AirRuntime.setPointerState(0f, 0f, tracking = false)
    }

    @Test
    fun rawPointerStateIsClampedAndIndependentFromMappedPointer() {
        AirRuntime.setPointerState(0.8f, 0.9f, tracking = true)
        AirRuntime.setRawPointerState(-1f, 2f, tracking = true)

        assertEquals(0.8f, AirRuntime.pointerSnapshot().x, 0f)
        assertEquals(0.9f, AirRuntime.pointerSnapshot().y, 0f)
        assertEquals(0f, AirRuntime.rawPointerSnapshot().x, 0f)
        assertEquals(1f, AirRuntime.rawPointerSnapshot().y, 0f)

        AirRuntime.setPointerState(0f, 0f, tracking = false)
        AirRuntime.setRawPointerState(0f, 0f, tracking = false)
    }

    @Test
    fun runtimePropertyUpdatesArePublishedToObservers() {
        AirRuntime.running = true
        assertTrue(AirRuntime.state.value.running)

        AirRuntime.running = false
        assertFalse(AirRuntime.state.value.running)
    }

    @Test
    fun actionEpochChangesForSafetyStateButNotPointerMovement() {
        AirRuntime.controlMode = ControlMode.OFF
        val initialEpoch = AirRuntime.actionEpoch

        AirRuntime.setPointerState(0.2f, 0.3f, tracking = true)
        assertEquals(initialEpoch, AirRuntime.actionEpoch)

        AirRuntime.controlMode = ControlMode.READY
        assertTrue(AirRuntime.actionEpoch > initialEpoch)

        val readyEpoch = AirRuntime.actionEpoch
        AirRuntime.gesturesEnabled = false
        assertTrue(AirRuntime.actionEpoch > readyEpoch)

        AirRuntime.gesturesEnabled = true
        AirRuntime.controlMode = ControlMode.OFF
        AirRuntime.setPointerState(0f, 0f, tracking = false)
    }

    @Test
    fun visionTelemetryCountsAcceptedAndRejectedReasons() {
        AirRuntime.resetVisionTelemetry()
        val policy = VisionResultFreshnessPolicy(maxAgeMs = 20L, maxGapMs = 30L)

        AirRuntime.recordVisionResult(policy.evaluate(100L, 105L))
        AirRuntime.recordVisionResult(policy.evaluate(100L, 106L))
        AirRuntime.recordVisionResult(policy.evaluate(200L, 205L))

        val telemetry = AirRuntime.state.value.visionTelemetry
        assertEquals(3L, telemetry.totalResults)
        assertEquals(1L, telemetry.acceptedResults)
        assertEquals(2L, telemetry.rejectedResults)
        assertEquals(1L, telemetry.duplicateResults)
        assertEquals(1L, telemetry.excessiveGapResults)
        assertEquals("EXCESSIVE_GAP", telemetry.lastRejectionReason)

        AirRuntime.resetVisionTelemetry()
    }

    @Test
    fun actionDispatchTelemetryCountsEachPlatformOutcome() {
        AirRuntime.resetActionDispatchTelemetry()

        ActionDispatchOutcome.entries.forEach(AirRuntime::recordActionDispatchOutcome)

        val telemetry = AirRuntime.state.value.actionDispatchTelemetry
        assertEquals(ActionDispatchOutcome.entries.size.toLong(), telemetry.totalOutcomes)
        assertEquals(1L, telemetry.policyDenied)
        assertEquals(1L, telemetry.platformRejected)
        assertEquals(1L, telemetry.completed)
        assertEquals(1L, telemetry.cancelled)
        assertEquals(1L, telemetry.submitted)
        assertEquals(1L, telemetry.platformUnavailable)
        assertEquals(1L, telemetry.executionFailed)
        assertEquals(ActionDispatchOutcome.entries.last(), telemetry.lastOutcome)

        AirRuntime.resetActionDispatchTelemetry()
    }

    @Test
    fun poseEvidenceIsPublishedToUiStateAsAggregateData() {
        val evidence = PoseGeometryEvidence(
            landmarkCount = 21,
            finiteLandmarkCount = 21,
            normalizedPalmWidth = 0.2f,
            indexBoneToPalmRatio = 0.8f,
            fingertipToPalmRatio = 0.1f,
            accepted = true,
            rejectionReason = PoseGeometryRejectionReason.NONE
        )

        AirRuntime.recordPoseEvidence(evidence)

        assertEquals(evidence, AirRuntime.uiStateSnapshot().poseEvidence)
        assertEquals(21, AirRuntime.uiStateSnapshot().poseEvidence?.finiteLandmarkCount)
    }

    @Test
    fun uiStateDoesNotChangeForPointerCoordinatesWhenTrackingStateIsUnchanged() {
        AirRuntime.setPointerState(0.1f, 0.2f, tracking = true)
        val first = AirRuntime.uiStateSnapshot()

        AirRuntime.setPointerState(0.8f, 0.9f, tracking = true)

        assertEquals(first, AirRuntime.uiStateSnapshot())
        AirRuntime.setPointerState(0f, 0f, tracking = false)
    }
}
