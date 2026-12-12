package com.airgesture.control

import com.airgesture.control.filtering.Point3D
import org.junit.Assert.*
import org.junit.Test

/** Click confirmation is a one-shot event; actual hotspot delivery may lag. */
class PinchTapDeliveryTest {
    @Test fun trustedConfirmationDeliversExactlyOnce() {
        val interpreter = approach()
        assertTrue(interpreter.processFrame(pose(true), 94L)!!.isClickEngaged)
        assertTrue(interpreter.takePendingTap(94L, true))
        assertFalse(interpreter.takePendingTap(94L, true))
        assertFalse(interpreter.hasPendingTap)
    }

    @Test fun untrustedOrUnappliedHotspotDefersButOnlyForTheSameHeldContact() {
        val interpreter = approach()
        assertTrue(interpreter.processFrame(pose(true), 94L)!!.isClickEngaged)
        assertFalse(interpreter.takePendingTap(94L, false))
        assertTrue(interpreter.hasPendingTap)
        assertFalse(interpreter.processFrame(pose(true), 127L)!!.isClickEngaged)
        assertTrue(interpreter.processFrame(pose(true), 160L)!!.isPinchPressed)
        assertTrue(interpreter.takePendingTap(160L, true))
        assertFalse(interpreter.takePendingTap(160L, true))
        for (t in 193L..600L step 33L) {
            interpreter.processFrame(pose(true), t)
            assertFalse(interpreter.takePendingTap(t, true))
        }
    }

    @Test fun confirmedContactSurvivesPromptReleaseUntilItsAppliedHotspotCanDispatch() {
        val interpreter = approach()
        interpreter.processFrame(pose(true), 94L)
        assertTrue(interpreter.hasPendingTap)
        interpreter.processFrame(pose(false), 127L)
        assertTrue("release cannot erase an already confirmed contact", interpreter.hasPendingTap)
        assertFalse(interpreter.takePendingTap(127L, false))
        assertTrue(interpreter.takePendingTap(127L, true))
        assertFalse(interpreter.takePendingTap(127L, true))
    }

    @Test fun releaseWithNoAppliedHotspotExpiresAndNeverReplays() {
        val interpreter = approach()
        interpreter.processFrame(pose(true), 94L)
        interpreter.processFrame(pose(false), 127L)
        assertFalse(interpreter.takePendingTap(127L, false))
        for (t in 160L..358L step 33L) interpreter.processFrame(pose(false), t)
        assertFalse(interpreter.hasPendingTap)
        assertFalse(interpreter.takePendingTap(358L, true))
    }

    @Test fun untrustedContactExpiresEvenWithoutPollingDispatch() {
        val interpreter = approach()
        interpreter.processFrame(pose(true), 94L)
        for (t in 127L..358L step 33L) interpreter.processFrame(pose(true), t)
        assertFalse("stale pending taps must not survive", interpreter.hasPendingTap)
        assertFalse(interpreter.takePendingTap(358L, true))
    }

    @Test fun releasePendingTapIsCancelledByDisabledActionOrClockDiscontinuity() {
        val blocked = approach()
        blocked.processFrame(pose(true), 94L)
        blocked.processFrame(pose(false), 127L, actionsAllowed = false)
        assertFalse(blocked.takePendingTap(127L, true))

        val repeated = approach()
        repeated.processFrame(pose(true), 94L)
        repeated.processFrame(pose(false), 94L)
        assertFalse(repeated.hasPendingTap)

        val gap = approach()
        gap.processFrame(pose(true), 94L)
        gap.processFrame(pose(false), 500L)
        assertFalse(gap.hasPendingTap)
    }

    @Test fun queuedTapDropsOnActionBlockAndReset() {
        val interpreter = approach()
        interpreter.processFrame(pose(true), 94L)
        interpreter.processFrame(pose(true), 127L, actionsAllowed = false)
        assertFalse(interpreter.hasPendingTap)
        assertFalse(interpreter.takePendingTap(127L, true))
        val resumed = interpreter.processFrame(pose(true), 160L)!!
        assertFalse(resumed.isClickEngaged)

        val reset = approach()
        reset.processFrame(pose(true), 94L)
        reset.resetActions()
        assertFalse(reset.hasPendingTap)
        assertFalse(reset.takePendingTap(94L, true))
    }

    @Test fun invalidGeometryInvalidTimestampAndMissingTipDropPending() {
        val badGeometry = approach()
        badGeometry.processFrame(pose(true), 94L)
        badGeometry.processFrame(pose(true).apply { this[4] = Point3D(Float.NaN, .5f) }, 127L)
        assertFalse(badGeometry.hasPendingTap)

        val staleFrame = approach()
        staleFrame.processFrame(pose(true), 94L)
        staleFrame.processFrame(pose(true), 94L)
        assertFalse(staleFrame.hasPendingTap)

        val missing = approach()
        missing.processFrame(pose(true), 94L)
        assertNull(missing.processFrame(emptyList(), 127L))
        assertFalse(missing.hasPendingTap)
    }

    @Test fun newContactMustObserveSeparationBeforeRearming() {
        val interpreter = approach()
        interpreter.processFrame(pose(true), 94L)
        assertTrue(interpreter.takePendingTap(94L, true))
        assertFalse(interpreter.processFrame(pose(true), 160L)!!.isClickEngaged)
        interpreter.processFrame(pose(false), 200L)
        interpreter.processFrame(pose(false), 233L)
        assertFalse(interpreter.processFrame(pose(true), 266L)!!.isClickEngaged)
        assertTrue(interpreter.processFrame(pose(true), 326L)!!.isClickEngaged)
        assertTrue(interpreter.takePendingTap(326L, true))
        assertFalse(interpreter.takePendingTap(326L, true))
    }

    @Test fun alreadyClosedAtAcquisitionNeverEnqueuesClick() {
        val interpreter = GestureInterpreter()
        for (t in listOf(1L, 34L, 100L, 180L)) {
            assertFalse(interpreter.processFrame(pose(true), t)!!.isClickEngaged)
            assertFalse(interpreter.hasPendingTap)
        }
    }

    @Test fun cadenceSweepSeparatesQuickReleaseFromContinuedContact() {
        for (step in 16L..200L) {
            for (hold in listOf(false, true)) {
                val interpreter = approach()
                interpreter.processFrame(pose(true), 94L)
                val actions = mutableListOf<AirAction>()
                for (age in 0L..500L step step) {
                    val t = 94L + age
                    if (age > 0) interpreter.processFrame(pose(if (hold) age <= 250 else age < 125), t)
                    val action = interpreter.takePointerAction(t, true, true)
                    if (action != AirAction.NONE) actions.add(action)
                }
                assertEquals("step=$step hold=$hold",
                    listOf(if (hold) AirAction.POINTER_DRAG else AirAction.TAP), actions)
            }
        }
    }

    @Test fun refitOrGapCannotProveSustainedContact() {
        for (tip in listOf(Point3D(.51f, .5f), Point3D(.55f, .5f, .1f))) {
            val interpreter = approach()
            interpreter.processFrame(pose(true), 94L)
            assertTrue(interpreter.processFrame(pose(true).apply { this[4] = tip }, 194L)!!.isPinchPressed)
            interpreter.processFrame(pose(true), 244L)
            assertEquals(AirAction.NONE, interpreter.takePointerAction(244L, true, true))
        }
        val stalled = approach()
        stalled.processFrame(pose(true), 94L)
        stalled.processFrame(pose(true), 295L)
        assertEquals(AirAction.NONE, stalled.takePointerAction(295L, true, true))
    }

    @Test fun blockedPickupCannotBecomeAReleaseClick() {
        val interpreter = approach()
        interpreter.processFrame(pose(true), 94L)
        interpreter.processFrame(pose(true), 219L)
        assertEquals(AirAction.NONE, interpreter.takePointerAction(219L, false, true))
        interpreter.processFrame(pose(false), 250L)
        assertEquals(AirAction.NONE, interpreter.takePointerAction(250L, true, true))
    }

    @Test fun irregularCadenceDeliversExactlyOneCorrectAction() {
        val random = java.util.Random(253)
        val open = pose(false)
        val closed = pose(true)
        for (maxGap in listOf(100, 125, 200)) repeat(10_000) { trial ->
            val interpreter = GestureInterpreter()
            val hold = trial % 2 == 0
            val expected = if (hold) AirAction.POINTER_DRAG else AirAction.TAP
            var age = -100L
            var delivered = AirAction.NONE
            while (age <= 600) {
                val contact = age >= 0 && age < (if (hold) 350 else 125)
                val t = 1000 + age
                interpreter.processFrame(if (contact) closed else open, t)
                val action = interpreter.takePointerAction(t, true, true)
                if (action != AirAction.NONE) {
                    assertEquals(AirAction.NONE, delivered)
                    delivered = action
                }
                age += if (age < 0) 100 else 16 + random.nextInt(maxGap - 15)
            }
            assertEquals("maxGap=$maxGap trial=$trial", expected, delivered)
        }
    }

    @Test fun lateDecisionRequiresAnUninterruptedVerifiedPinchAndImmediateDelivery() {
        fun pending(ready: Boolean = true, interrupted: Boolean = false): GestureInterpreter {
            val g = approach()
            g.processFrame(pose(true), 94L)
            assertEquals(AirAction.NONE, g.takePointerAction(94L, true, true))
            if (interrupted) {
                g.processFrame(pose(true).apply { this[4] = Point3D(.51f, .5f) }, 150L)
                assertEquals(AirAction.NONE, g.takePointerAction(150L, true, true))
            }
            g.processFrame(pose(true), 218L)
            assertEquals(AirAction.NONE, g.takePointerAction(218L, ready, true))
            return g
        }
        for (held in listOf(false, true)) {
            val g = pending()
            g.processFrame(pose(held), 418L)
            assertEquals(if (held) AirAction.POINTER_DRAG else AirAction.TAP,
                g.takePointerAction(418L, true, true))
            assertEquals(AirAction.NONE, g.takePointerAction(418L, true, true))
            for (bad in listOf(pending(false), pending(interrupted = true))) {
                bad.processFrame(pose(held), 418L)
                assertEquals(AirAction.NONE, bad.takePointerAction(418L, true, true))
            }
            val gap = pending()
            gap.processFrame(pose(held), 419L)
            assertEquals(AirAction.NONE, gap.takePointerAction(419L, true, true))
            val blocked = pending()
            blocked.processFrame(pose(held), 418L)
            assertEquals(AirAction.NONE, blocked.takePointerAction(418L, false, true))
            assertFalse(blocked.hasPendingTap)
            assertEquals(AirAction.NONE, blocked.takePointerAction(418L, true, true))
        }
    }

    @Test fun invalidDepthCannotDeliverPendingTapInEitherMode() {
        for (holdToDrag in listOf(false, true)) {
            val g = approach()
            g.processFrame(pose(true), 94L)
            g.takePointerAction(94L, false, holdToDrag)
            g.processFrame(pose(false), 160L, depthScale = Float.NaN)
            assertEquals(AirAction.NONE, g.takePointerAction(160L, true, holdToDrag))
            assertFalse(g.hasPendingTap)
        }
    }

    @Test fun invalidOrAmbiguousLateEvidenceCannotSupplyRelease() {
        for (case in listOf("depth", "band", "disabled", "mode", "reset")) {
            val g = approach()
            g.processFrame(pose(true), 94L)
            g.takePointerAction(94L, true, true)
            g.processFrame(pose(true), 218L)
            g.takePointerAction(218L, true, true)
            if (case == "reset") g.resetActions()
            val frame = pose(false)
            if (case == "band") frame[4] = Point3D(.51f, .5f)
            g.processFrame(frame, 418L, actionsAllowed = case != "disabled",
                depthScale = if (case == "depth") Float.NaN else 1f)
            assertEquals(case, AirAction.NONE, g.takePointerAction(418L, true, case != "mode"))
            assertFalse(g.hasPendingTap)
        }
    }

    private fun approach() = GestureInterpreter().also {
        it.processFrame(pose(false), 1L)
        it.processFrame(pose(true), 34L)
    }

    private fun pose(closed: Boolean) = MutableList(21) { Point3D(.5f, .5f) }.apply {
        this[4] = Point3D(if (closed) .55f else .2f, .5f)
        this[5] = Point3D(.4f, .5f)
        this[17] = Point3D(.6f, .5f)
        this[8] = Point3D(.60f, .5f)
        this[12] = Point3D(.56f, .5f)
    }
}
