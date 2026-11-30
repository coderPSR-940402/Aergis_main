package com.airgesture.control

import com.airgesture.control.gaze.GazeValidation
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class GazeValidationTest {
    @Test fun portraitScreenUsesPixelDimensionsInsteadOfSquareNormalizedCoordinates() {
        val horizontal = GazeValidation.measure(.6f, .5f, .5f, .5f, 1080f, 2400f)!!
        val vertical = GazeValidation.measure(.5f, .6f, .5f, .5f, 1080f, 2400f)!!
        assertEquals(108.0, horizontal.distancePx, .001)
        assertEquals(240.0, vertical.distancePx, .001)
        assertEquals(108.0 / hypot(1080.0, 2400.0) * 100.0,
            horizontal.diagonalPercent, .0001)
        assertTrue(vertical.diagonalPercent > horizontal.diagonalPercent * 2)
        assertEquals(240.0, vertical.verticalPx, .001)
    }

    @Test fun landscapeOrientationWeightsHorizontalDistanceMoreThanVertical() {
        val horizontal = GazeValidation.measure(.6f, .5f, .5f, .5f, 2400f, 1080f)!!
        val vertical = GazeValidation.measure(.5f, .6f, .5f, .5f, 2400f, 1080f)!!
        assertEquals(240.0, horizontal.horizontalPx, .001)
        assertEquals(108.0, vertical.verticalPx, .001)
        assertTrue(horizontal.diagonalPercent > vertical.diagonalPercent * 2)
    }

    @Test fun reportsSignedOffsetsAndRejectsInvalidScreenGeometry() {
        val error = GazeValidation.measure(.4f, .6f, .5f, .5f, 1000f, 2000f)!!
        assertEquals(-100.0, error.horizontalPx, .001)
        assertEquals(200.0, error.verticalPx, .001)
        assertNull(GazeValidation.measure(Float.NaN, .5f, .5f, .5f, 1000f, 2000f))
        assertNull(GazeValidation.measure(.5f, .5f, .5f, .5f, 0f, 2000f))
        assertNull(GazeValidation.measure(1.5f, .5f, .5f, .5f, 1000f, 2000f))
    }

    @Test fun medianAndWorstIndicesWorkForOddAndEvenHeldOutSets() {
        fun e(n: Double) = GazeValidation.Error(n, 0.0, 0.0, 0.0)
        val four = GazeValidation.summarize(listOf(e(13.2), e(6.4), e(6.0), e(4.5)))!!
        assertEquals(6.2, four.medianPercent, .0001)
        assertEquals(13.2, four.worstPercent, .0001)
        assertEquals(0, four.worstIndex)
        val five = GazeValidation.summarize(listOf(e(2.0), e(8.0), e(3.0), e(1.0), e(4.0)))!!
        assertEquals(3.0, five.medianPercent, .0001)
        assertEquals(1, five.worstIndex)
        assertNull(GazeValidation.summarize(emptyList()))
    }

    @Test fun validationTargetsCoverCanvasCornersEdgesAndCenterWithoutReusingTrainingPairs() {
        val targets = GazeValidation.targets
        assertEquals(9, targets.size)
        assertEquals(9, targets.map { it.x to it.y }.distinct().size)
        val training = listOf(.15f, .5f, .85f).flatMap { x ->
            listOf(.15f, .5f, .85f).map { y -> x to y }
        }
        assertTrue(targets.none { (it.x to it.y) in training })
        assertTrue(targets.any { it.label == "Center" })
        assertTrue(targets.any { it.label == "Top-left" })
        assertTrue(targets.any { it.label == "Bottom-right" })
    }
    @Test fun rejectedPredictionsRemainVisibleAndDoNotBiasMedianOrWorstIndex() {
        fun e(n: Double) = GazeValidation.Error(n, 0.0, 0.0, 0.0)
        val summary = GazeValidation.summarizeAvailable(listOf(null, e(2.0), null, e(8.0), e(4.0)))
        assertEquals(3, summary.measurableCount)
        assertEquals(2, summary.unavailableCount)
        assertEquals(4.0, summary.medianPercent!!, .0001)
        assertEquals(8.0, summary.worstPercent!!, .0001)
        assertEquals(3, summary.worstIndex)
    }

    @Test fun allFailedPredictionsDoNotManufactureAccuracyStatistic() {
        val summary = GazeValidation.summarizeAvailable(List(9) { null })
        assertEquals(0, summary.measurableCount)
        assertEquals(9, summary.unavailableCount)
        assertNull(summary.medianPercent)
        assertNull(summary.worstPercent)
        assertNull(summary.worstIndex)
    }

    @Test fun assistRequiresAllHeldOutTargetsAndAcceptableMedianAndWorstError() {
        fun error(percent: Double) = GazeValidation.Error(percent, 0.0, 0.0, 0.0)
        val acceptable = List(9) { error(4.0) }
        org.junit.Assert.assertTrue(GazeValidation.passesAssistCheck(acceptable))
        org.junit.Assert.assertFalse(GazeValidation.passesAssistCheck(acceptable.take(8) + null))
        org.junit.Assert.assertFalse(GazeValidation.passesAssistCheck(acceptable.take(8) + error(10.1)))
        org.junit.Assert.assertFalse(GazeValidation.passesAssistCheck(List(9) { error(5.1) }))
    }

    @Test fun evidenceRadiusIncludesWorstExposureAndRejectsAnUncoveredConfirmation() {
        val display = com.airgesture.control.gaze.GazeDisplay(1000, 2000, 0)
        val good = GazeValidation.measure(.54f, .5f, .5f, .5f, 1000f, 2000f)!!
        val error = GazeValidation.measure(.56f, .5f, .5f, .5f, 1000f, 2000f)!!
        val evidence = List(9) { listOf(good) }.toMutableList()
        evidence[4] = listOf(good, error)
        val radius = GazeValidation.empiricalRadius(display, evidence)!!
        assertEquals(.07f, radius, .00001f)
        val exceeds = GazeValidation.measure(.58f, .5f, .5f, .5f, 1000f, 2000f)!!
        assertTrue(GazeValidation.isCovered(display, radius, listOf(error)))
        assertFalse(GazeValidation.isCovered(display, radius, listOf(good, exceeds)))
        assertFalse(GazeValidation.isCovered(display, radius, null))
        assertNull(GazeValidation.empiricalRadius(display, evidence.take(8) + null))
    }

}
