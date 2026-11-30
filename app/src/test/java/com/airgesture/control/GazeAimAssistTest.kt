package com.airgesture.control

import com.airgesture.control.PointerCoordinateMapper.Point
import com.airgesture.control.gaze.GazeAimAssist
import com.airgesture.control.gaze.GazeDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class GazeAimAssistTest {
    private val right = Point(.54f, .5f)
    private val hand = Point(.5f, .5f)

    @Test fun matchedReplayReducesSteadyAimErrorWithoutAddingJitter() {
        val off = GazeAimAssist()
        val on = GazeAimAssist()
        var offError = 0f
        var onError = 0f
        var offVariation = 0f
        var onVariation = 0f
        var previousOff = 0f
        var previousOn = 0f
        for (frame in 0..45) {
            val time = 1000L + frame * 33L
            val observed = hand.copy(x = hand.x + if (frame % 2 == 0) .001f else -.001f)
            val baseline = off.update(observed, time, null)
            val assisted = on.update(observed, time, right)
            if (frame >= 15) {
                offError += (right.x - baseline.x) * (right.x - baseline.x)
                onError += (right.x - assisted.x) * (right.x - assisted.x)
                offVariation += abs(baseline.x - previousOff)
                onVariation += abs(assisted.x - previousOn)
            }
            previousOff = baseline.x
            previousOn = assisted.x
        }
        val offRms = sqrt(offError / 31)
        val onRms = sqrt(onError / 31)
        println("Matched steady-aim replay RMS off=$offRms on=$onRms; absolute frame-to-frame motion off=$offVariation on=$onVariation")
        assertTrue(onRms < offRms * .8f)
        assertTrue(onVariation <= offVariation * 1.05f)
    }

    @Test fun lostSignalDecaysAndRecoveryRampsInsteadOfJumping() {
        val assist = GazeAimAssist()
        val corrected = warm(assist)
        val lost = assist.update(hand, 1530L, null)
        assertTrue(lost.x in hand.x..corrected.x && lost.x != hand.x)
        var output = lost
        for (time in 1560L..1850L step 30) {
            val next = assist.update(hand, time, null)
            assertTrue(next.x in hand.x..output.x)
            output = next
        }
        assertEquals(hand, output)
        val recovered = assist.update(hand, 1860L, right)
        assertTrue(recovered.x > hand.x && recovered.x < corrected.x)
    }

    @Test fun fastHandTravelAndDistantGazeCannotTakeOver() {
        val assist = GazeAimAssist()
        assertEquals(hand, assist.update(hand, 1000L, Point(.9f, .9f)))
        assertEquals(hand, assist.update(hand, 1033L, Point(.9f, .9f)))
        val corrected = warm(assist, 1100L)
        val moved = Point(.61f, .5f)
        val output = assist.update(moved, 1633L, Point(.59f, .5f))
        assertTrue(output.x >= moved.x && output.x - moved.x < corrected.x - hand.x)
        assertTrue(output.x - corrected.x > .09f)
    }

    @Test fun contactAndDragHoldThePriorCorrectionEvenWhenGazeChangesOrDrops() {
        val assist = GazeAimAssist()
        val corrected = warm(assist)
        val contact = assist.update(hand, 1530L, Point(.35f, .5f), hold = true)
        assertEquals(corrected, contact)
        var previous = contact
        for (frame in 1..10) {
            val drag = hand.copy(x = hand.x + frame * .016f)
            val current = assist.update(drag, 1530L + frame * 33, null, hold = true)
            assertEquals(.016f, current.x - previous.x, .00001f)
            previous = current
        }
        val released = assist.update(Point(.66f, .5f), 1893L, null)
        assertTrue(released.x in .66f..previous.x)
        assertTrue(released.x < previous.x)
    }

    @Test fun frozenCorrectionKeepsTheFullDragRangeReachable() {
        val assist = GazeAimAssist()
        warm(assist)
        var previous = -1f
        for (frame in 0..100) {
            val hand = Point(frame / 100f, .5f)
            val drag = assist.update(hand, 1530L + frame * 33L, null, hold = true)
            assertTrue(drag.x > previous)
            if (frame == 0 || frame == 100) assertEquals(hand, drag)
            previous = drag.x
        }
    }

    @Test fun correctionUsesOnlyTheGapBeyondTheRadiusAndReleasesSmoothlyOnCrossing() {
        val display = GazeDisplay(1080, 2400, 0)
        val assist = GazeAimAssist(uncertaintyAware = true)
        var output = hand
        for (time in 1_000L..1_500L step 25) {
            output = assist.update(hand, time, right, display = display, uncertaintyRadius = .03f)
        }
        assertEquals(.506f, output.x, .00001f)
        val inside = Point(.52f, .5f)
        val first = assist.update(hand, 1525L, inside, display = display, uncertaintyRadius = .03f)
        assertEquals(.5035f, first.x, .00001f)
        for (time in 1550L..1675L step 25) {
            output = assist.update(hand, time, inside, display = display, uncertaintyRadius = .03f)
        }
        assertEquals(hand, output)
    }

    @Test fun abruptRayChangeDoesNotMoveTheTranslationMoreThanTheOffsetSlew() {
        val display = GazeDisplay(1080, 2400, 0)
        val assist = GazeAimAssist(uncertaintyAware = true)
        var previous = hand
        for (time in 1_000L..1_500L step 25) {
            previous = assist.update(hand, time, Point(.60f, .5f), display = display, uncertaintyRadius = .03f)
        }
        val next = assist.update(hand, 1525L, Point(.5f, .55f), display = display, uncertaintyRadius = .03f)
        assertEquals(.0025f, display.distance(next.x - previous.x, next.y - previous.y), .00001f)
    }

    @Test fun unqualifiedGazeLeavesHandOnlyPathAndEndpointsUnchanged() {
        val assist = GazeAimAssist(uncertaintyAware = true)
        for (index in 0..100) {
            val point = Point(index / 100f, .5f)
            assertEquals(point, assist.update(point, index * 25L, right, uncertaintyRadius = Float.NaN))
        }
    }

    @Test fun uncertaintyPolicyDoesNotAllowAValidatedRadiusToBecomeTheCorrectionCap() {
        val display = GazeDisplay(1080, 2400, 0)
        val assist = GazeAimAssist(uncertaintyAware = true)
        var output = hand
        for (time in 1_000L..1_500L step 25) {
            output = assist.update(hand, time, Point(.62f, .5f), display = display, uncertaintyRadius = .06f)
        }
        assertEquals(.52f, output.x, .00001f)
        val held = assist.update(hand, 1525L, Point(.4f, .5f), hold = true,
            display = display, uncertaintyRadius = .03f)
        assertEquals(output, held)
    }

    private fun warm(assist: GazeAimAssist, start: Long = 1000L): Point {
        var aim = hand
        for (dt in 0L..500L step 25) aim = assist.update(hand, start + dt, right)
        assertTrue(aim.x > hand.x)
        return aim
    }
}
