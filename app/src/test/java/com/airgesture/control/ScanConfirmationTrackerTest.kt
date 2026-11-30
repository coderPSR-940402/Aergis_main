package com.airgesture.control

import org.junit.Assert.*
import org.junit.Test

class ScanConfirmationTrackerTest {
    private val tracker = ScanConfirmationTracker()
    private val first = target(1, 100)
    private val second = target(2, 500)
    private val pinch = ScanHandSignal.Candidate(AirAction.SELECT_ITEM, ActionOrigin.POINTER, "thumb_middle")
    private val pose = ScanHandSignal.Candidate(AirAction.SELECT_ITEM, ActionOrigin.GESTURE, "pose")

    @Test fun exposureFromBeforeTheDrawCannotArmTheNewTarget() {
        assertNull(sample(second, 480, ScanHandSignal.Neutral, 560))
        assertNull(sample(second, 580, pinch, 630))
        assertFalse(tracker.freezes(second, ns(630)))
    }

    @Test fun changingFromTimedToManualHighlightCannotRetargetTheOccurrence() {
        sample(first, 200, ScanHandSignal.Neutral)
        val proof = sample(first, 260, pinch)
        assertNotNull(proof)
        assertTrue(tracker.freezes(first, ns(300)))
        val manual = second.copy(timed = false)
        assertNull(sample(manual, 580, pinch))
        assertFalse(tracker.accepts(proof, manual, AirAction.SELECT_ITEM, ActionOrigin.POINTER, 8, ns(590)))
    }

    @Test fun proofMustMatchTheSameDrawEpochActionAndOrigin() {
        sample(first, 200, ScanHandSignal.Neutral)
        val proof = sample(first, 260, pinch)
        assertTrue(tracker.accepts(proof, first, AirAction.SELECT_ITEM, ActionOrigin.POINTER, 8, ns(280)))
        assertFalse(tracker.accepts(proof, first, AirAction.SELECT_ITEM, ActionOrigin.GESTURE, 8, ns(280)))
        assertFalse(tracker.accepts(proof, first, AirAction.ADJUST_SELECTED_UP, ActionOrigin.POINTER, 8, ns(280)))
        assertFalse(tracker.accepts(proof, first, AirAction.SELECT_ITEM, ActionOrigin.POINTER, 9, ns(280)))
    }

    @Test fun changedOwnerOrGestureAndAmbiguityRequireFreshOpenEvidence() {
        sample(first, 200, ScanHandSignal.Neutral)
        val proof = sample(first, 240, pinch)
        assertNull(sample(first, 260, ScanHandSignal.Uncertain))
        assertFalse(tracker.accepts(proof, first, AirAction.SELECT_ITEM, ActionOrigin.POINTER, 8, ns(280)))
        assertNull(sample(first, 280, pinch))
        sample(first, 300, ScanHandSignal.Neutral)
        assertNull(sample(first, 320, pinch, owner = "other"))
        sample(first, 350, ScanHandSignal.Neutral)
        assertNotNull(sample(first, 380, pinch))
        assertNull(sample(first, 400, pose))
    }

    @Test fun nominalSwitchBoundaryRejectsLateOnsetEvenWhenTheLoopHasNotAdvanced() {
        sample(first, 800, ScanHandSignal.Neutral)
        assertNull(sample(first, 860, pinch, 870))
        sample(first, 840, ScanHandSignal.Neutral)
        assertNull(sample(first, 920, pinch, 930))
    }

    @Test fun aHeldCandidateTimesOutAndCannotKeepTheScannerFrozen() {
        sample(first, 200, ScanHandSignal.Neutral)
        val proof = sample(first, 250, pinch)
        assertNotNull(proof)
        assertNotNull(sample(first, 450, pinch))
        assertNotNull(sample(first, 650, pinch))
        assertFalse(tracker.freezes(first, ns(900)))
        assertFalse(tracker.accepts(proof, first, AirAction.SELECT_ITEM, ActionOrigin.POINTER, 8, ns(900)))
        assertNull(sample(first, 910, pinch))
    }

    @Test fun missingOrReplayedExposureCannotContinueAnOccurrence() {
        sample(first, 200, ScanHandSignal.Neutral)
        assertNotNull(sample(first, 260, pose))
        assertNull(tracker.observe(first, null, ns(270), 8, "hand", pose, 800))
        assertNull(sample(first, 270, pose))
        sample(first, 300, ScanHandSignal.Neutral)
        assertNull(sample(first, 280, pose, 320))
        assertNull(sample(first, 290, pose, 330))
    }

    private fun sample(target: ScanTargetReceipt, exposure: Long, signal: ScanHandSignal,
        now: Long = exposure + 15, owner: String = "hand") =
        tracker.observe(target, ns(exposure), ns(now), 8, owner, signal, 800)

    private fun target(revision: Long, drawMs: Long) = ScanTargetReceipt(revision, 2, ns(drawMs), true)
    private fun ns(ms: Long) = ms * 1_000_000L
}
