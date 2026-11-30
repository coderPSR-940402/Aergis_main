package com.airgesture.control

import com.airgesture.control.filtering.Point3D
import com.airgesture.control.practice.PracticeFeedback
import com.airgesture.control.practice.PracticeFrame
import com.airgesture.control.practice.PracticeSession
import com.airgesture.control.practice.PracticeSwitch
import com.airgesture.control.practice.PracticeTrial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeExperimentsTest {
    @Test fun alternateContactNeedsOwnedOpenHoldAndReleaseAndRejectsMiddleContact() {
        val trial = PracticeSession(PracticeTrial.THUMB_INDEX)
        trial.observe(frame(100, index = .52f))
        trial.observe(frame(240, index = .52f))
        trial.observe(frame(350, index = .52f, middle = .52f))
        trial.observe(frame(410))
        assertEquals(0, trial.state.attempts)
        trial.observe(frame(480, index = .52f))
        trial.observe(frame(600, index = .52f))
        assertEquals(PracticeFeedback.RELEASE, trial.state.feedback)
        trial.observe(frame(680))
        assertEquals(1, trial.state.attempts)
    }

    @Test fun newOwnerAndStaleFrameCannotFinishAnOldContact() {
        val trial = PracticeSession(PracticeTrial.THUMB_INDEX)
        trial.observe(frame(100))
        trial.observe(frame(200, index = .52f))
        trial.observe(frame(320, index = .52f))
        trial.observe(frame(410, age = 500))
        assertEquals(PracticeFeedback.STALE, trial.state.feedback)
        trial.observe(frame(500, owner = "other"))
        assertEquals(0, trial.state.attempts)
    }

    @Test fun tiltNeedsNeutralBetweenAttemptsAndReportsMirroredDirections() {
        val trial = PracticeSession(PracticeTrial.PALM_TILTS)
        trial.observe(frame(100, middleBase = .62f))
        trial.observe(frame(230, middleBase = .62f))
        assertEquals(0, trial.state.attempts)
        trial.observe(frame(350))
        trial.observe(frame(430, middleBase = .62f))
        trial.observe(frame(560, middleBase = .62f))
        assertEquals(PracticeFeedback.LEFT, trial.state.feedback)
        trial.observe(frame(650, middleBase = .38f))
        trial.observe(frame(780, middleBase = .38f))
        assertEquals(1, trial.state.attempts)
        trial.observe(frame(870))
        trial.observe(frame(950, middleBase = .38f))
        trial.observe(frame(1080, middleBase = .38f))
        assertEquals(PracticeFeedback.RIGHT, trial.state.feedback)
        assertEquals(2, trial.state.attempts)
    }

    @Test fun imageTipNeedsAcquisitionAndAnAnchoredPreviewBeforeConfirmation() {
        val trial = PracticeSession(PracticeTrial.ISOLATED_TIP)
        val tip = Point3D(.5f, .5f)
        trial.observe(frame(100, owner = null, imageTip = tip, hand = emptyList()))
        assertEquals(PracticeFeedback.ACQUIRE_TIP, trial.state.feedback)
        trial.observe(frame(200, tipCanAcquire = true))
        trial.observe(frame(300, owner = null, imageTip = tip, hand = emptyList()))
        trial.observe(frame(500, owner = null, imageTip = tip, hand = emptyList()))
        trial.observe(frame(700, owner = null, imageTip = tip, hand = emptyList()))
        assertEquals(PracticeFeedback.PREVIEW, trial.state.feedback)
        assertNotNull(trial.state.anchor)
        assertEquals(0, trial.state.attempts)
        trial.observe(frame(900, owner = null, imageTip = tip, hand = emptyList()))
        trial.observe(frame(1100, owner = null, imageTip = tip, hand = emptyList()))
        trial.observe(frame(1300, owner = null, imageTip = tip, hand = emptyList()))
        trial.observe(frame(1480, owner = null, imageTip = tip, hand = emptyList()))
        trial.observe(frame(1680, owner = null, imageTip = tip, hand = emptyList()))
        assertEquals(1, trial.state.attempts)
    }

    @Test fun movingAwayOrAnAmbiguousFrameRevokesTheTipPreview() {
        val trial = PracticeSession(PracticeTrial.ISOLATED_TIP)
        trial.observe(frame(100, tipCanAcquire = true))
        for (time in listOf(200L, 400L, 600L)) trial.observe(imageFrame(time, .5f))
        assertEquals(PracticeFeedback.PREVIEW, trial.state.feedback)
        trial.observe(imageFrame(660, .65f))
        assertEquals(null, trial.state.anchor)
        trial.observe(imageFrame(730, .5f).copy(ambiguous = true))
        assertEquals(PracticeFeedback.AMBIGUOUS, trial.state.feedback)
        trial.observe(imageFrame(850, .5f))
        assertEquals(PracticeFeedback.ACQUIRE_TIP, trial.state.feedback)
        assertEquals(0, trial.state.attempts)
    }

    @Test fun cameraSilenceRevokesTheTipPreviewAndRequiresNewHandAcquisition() {
        val trial = PracticeSession(PracticeTrial.ISOLATED_TIP)
        trial.observe(frame(100, tipCanAcquire = true))
        for (time in listOf(200L, 400L, 600L)) trial.observe(imageFrame(time, .5f))
        assertEquals(PracticeFeedback.PREVIEW, trial.state.feedback)
        trial.expireEvidence()
        assertEquals(null, trial.state.anchor)
        assertEquals(PracticeFeedback.STALE, trial.state.feedback)
        trial.observe(imageFrame(720, .5f))
        assertEquals(PracticeFeedback.ACQUIRE_TIP, trial.state.feedback)
        assertEquals(0, trial.state.attempts)
    }

    @Test fun personalMovementUsesPositiveNegativeTrainingAndLeavesRehearsalsHeldOut() {
        val trial = PracticeSession(PracticeTrial.PERSONAL_MOVEMENT)
        assertTrue(trial.startRecording(1000))
        assertFalse(trial.startRecording(1001))
        record(trial, 1000, .14f)
        record(trial, 5000, .13f)
        record(trial, 9000, .15f)
        record(trial, 13_000, -.12f)
        record(trial, 17_000, -.15f)
        record(trial, 21_000, -.13f)
        assertEquals(3, trial.state.teaching?.positiveExamples)
        assertEquals(3, trial.state.teaching?.negativeExamples)
        record(trial, 25_000, -.13f) // Deliberate held-out miss for a positive prompt.
        record(trial, 29_000, .14f) // Deliberate held-out false match for a negative prompt.
        assertEquals(1, trial.state.teaching?.misses)
        assertEquals(1, trial.state.teaching?.falseMatches)
        record(trial, 33_000, .14f)
        record(trial, 37_000, -.14f)
        assertEquals(1, trial.state.teaching?.hits)
        assertEquals(1, trial.state.teaching?.correctRejections)
        assertEquals(3, trial.state.teaching?.positiveExamples)
        assertEquals(3, trial.state.teaching?.negativeExamples)
    }

    @Test fun interruptedTeachingWindowCannotBecomeATrainingExample() {
        val trial = PracticeSession(PracticeTrial.PERSONAL_MOVEMENT)
        assertTrue(trial.startRecording(1000))
        for (offset in 2000..3400 step 200) {
            trial.observe(frame(1000L + offset, owner = if (offset < 2600) "hand" else "other"))
        }
        trial.tick(4600)
        assertEquals(0, trial.state.teaching?.positiveExamples)
        assertEquals(PracticeFeedback.RECORDING_REJECTED, trial.state.feedback)
    }

    @Test fun truncatedTeachingWindowCannotBecomeATrainingExample() {
        val trial = PracticeSession(PracticeTrial.PERSONAL_MOVEMENT)
        val start = 1000L
        assertTrue(trial.startRecording(start))
        for (offset in 2000..3000 step 200) {
            val dx = .13f * (offset - 2000) / 1000
            trial.observe(frame(start + offset, hand = hand().map { it.copy(x = it.x + dx) }))
        }
        trial.tick(4600)
        assertEquals(0, trial.state.teaching?.positiveExamples)
        assertEquals(PracticeFeedback.RECORDING_REJECTED, trial.state.feedback)
    }

    @Test fun localSwitchFreezesPreviewAndExpiryPreventsAnUnintendedConfirmation() {
        val pilot = PracticeSwitch()
        pilot.start(0)
        assertEquals(1, pilot.targetAt(1200))
        assertEquals(null, pilot.press(1200))
        assertEquals(1, pilot.targetAt(2400))
        assertEquals(1, pilot.press(2450))
        assertEquals(null, pilot.targetAt(3800))
        pilot.start(4000)
        pilot.press(4100)
        assertEquals(null, pilot.press(7000))
        assertEquals(null, pilot.targetAt(7000))
    }

    private fun record(trial: PracticeSession, at: Long, travel: Float) {
        trial.startRecording(at)
        for (offset in 2000..3400 step 200) {
            val dx = travel * (offset - 2000) / 1400
            val hand = hand().map { it.copy(x = it.x + dx) }
            trial.observe(frame(at + offset, hand = hand))
        }
        trial.tick(at + 3600)
    }

    private fun imageFrame(time: Long, x: Float) = frame(time, owner = null, hand = emptyList(), imageTip = Point3D(x, .5f))

    private fun frame(
        time: Long,
        index: Float = .60f,
        middle: Float = .70f,
        middleBase: Float = .50f,
        age: Long = 0,
        owner: String? = "hand",
        imageTip: Point3D? = null,
        hand: List<Point3D> = hand(index, middle, middleBase),
        tipCanAcquire: Boolean = false
    ) = PracticeFrame(time, time + age, age, owner, hand, 1f, 1f,
        imageTip = imageTip, tipCanAcquire = tipCanAcquire)

    private fun hand(index: Float = .60f, middle: Float = .70f, middleBase: Float = .50f) =
        MutableList(21) { Point3D(.5f, .5f) }.apply {
            this[0] = Point3D(.50f, .68f)
            this[4] = Point3D(.50f, .42f)
            this[5] = Point3D(.42f, .48f)
            this[8] = Point3D(index, .42f)
            this[9] = Point3D(middleBase, .48f)
            this[12] = Point3D(middle, .42f)
            this[17] = Point3D(.58f, .48f)
        }
}
