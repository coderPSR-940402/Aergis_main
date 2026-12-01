package com.airgesture.control

import com.airgesture.control.PointerCoordinateMapper.Point
import com.airgesture.control.gaze.GazeAimComparison
import com.airgesture.control.gaze.GazeDisplay
import org.junit.Assert.*
import org.junit.Test

class GazeAimComparisonTest {
    @Test fun aHelpfulDirectionCanStillBeOutsideTheEnvelope() {
        val comparison = GazeAimComparison(GazeDisplay(1000, 2000, 0), .035f)
        comparison.startTarget(Point(.52f, .5f), 1000L)
        for (time in 1_020L..2_500L step 30) {
            if ((time - 1020L) % 150L == 0L) comparison.observeGaze(Point(.56f, .5f), time)
            comparison.observeHand(Point(.5f, .5f), time, time, "owned")
        }
        comparison.finishTarget()
        val result = comparison.result()
        assertTrue(result.samples > 0)
        assertEquals(result.samples, result.toward)
        assertEquals(result.samples, result.outsideRadius)
        assertTrue(result.meanErrorPx.getValue(GazeAimComparison.Policy.HAND_ONLY) >
            result.meanErrorPx.getValue(GazeAimComparison.Policy.VALIDATED_RADIUS))
    }

    @Test fun missingHandTargetsAndMissingGazeFramesStayInTheResults() {
        val comparison = GazeAimComparison(GazeDisplay(1000, 2000, 0), .04f)
        comparison.startTarget(Point(.52f, .5f), 1000L)
        comparison.observeHand(Point(.5f, .5f), 900L, 1500L, "owned")
        comparison.finishTarget()
        comparison.startTarget(Point(.52f, .5f), 2000L)
        for (time in 2_020L..3_400L step 32) comparison.observeHand(Point(.5f, .5f), time, time, "owned")
        comparison.finishTarget()
        val result = comparison.result()
        assertEquals(2, result.targets)
        assertEquals(1, result.unavailableHandTargets)
        assertTrue(result.samples > 0)
        assertEquals(result.samples, result.unavailableGaze)
        assertFalse(result.meanErrorPx.containsKey(GazeAimComparison.Policy.INCUMBENT))
        assertFalse(result.meanErrorPx.containsKey(GazeAimComparison.Policy.VALIDATED_RADIUS))
    }

    @Test fun receivedButUnusableEyeFramesAreCountedSeparately() {
        val comparison = GazeAimComparison(GazeDisplay(1000, 2000, 0), null)
        comparison.startTarget(Point(.52f, .5f), 1000L)
        comparison.observeGaze(null, 1030L)
        comparison.observeGaze(Point(.7f, .7f), 1200L)
        for (time in 1020L..2400L step 30) comparison.observeHand(Point(.5f, .5f), time, time, "owned")
        val result = comparison.result()
        assertEquals(2, result.eyeFrames)
        assertEquals(1, result.modeledEyeFrames)
        assertEquals(result.samples, result.unavailableGaze)
        assertFalse(result.meanErrorPx.containsKey(GazeAimComparison.Policy.VALIDATED_RADIUS))
    }

    @Test fun gazePoliciesAverageOnlySamplesWithFreshStableGaze() {
        val comparison = GazeAimComparison(GazeDisplay(1000, 2000, 0), .04f)
        comparison.startTarget(Point(.52f, .5f), 1000L)
        for (time in 1020L..1600L step 30) {
            comparison.observeHand(Point(.5f, .5f), time, time, "owned")
        }
        comparison.observeGaze(Point(.56f, .5f), 1700L)
        comparison.observeGaze(Point(.56f, .5f), 1730L)
        comparison.observeHand(Point(.5f, .5f), 1730L, 1730L, "owned")
        comparison.observeGaze(Point(.56f, .5f), 1760L)
        comparison.observeHand(Point(.5f, .5f), 1760L, 1760L, "owned")
        comparison.finishTarget()

        val result = comparison.result()
        assertTrue(result.samples > 1)
        assertTrue(result.unavailableGaze > 0)
        assertEquals(result.samples, result.usableSamples.getValue(GazeAimComparison.Policy.HAND_ONLY))
        assertEquals(result.samples, result.usableSamples.getValue(GazeAimComparison.Policy.LOWER_HAND_GAIN))
        assertEquals(result.samples - result.unavailableGaze,
            result.usableSamples.getValue(GazeAimComparison.Policy.INCUMBENT))
        assertEquals(result.samples - result.unavailableGaze,
            result.usableSamples.getValue(GazeAimComparison.Policy.VALIDATED_RADIUS))
    }
}
