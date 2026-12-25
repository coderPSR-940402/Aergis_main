package com.airgesture.control
import com.airgesture.control.gaze.GazeCalibration
import org.junit.Assert.*
import org.junit.Test
class GazeCalibrationTest {
    @Test fun headDriftDoesNotMoveTheEstimateWhenIrisFeaturesAlreadyPredictTargets() {
        val fit = GazeCalibration()
        val points = listOf(.15, .5, .85)
        val samples = points.flatMap { x -> points.map { y ->
            GazeCalibration.Sample(doubleArrayOf(.45 + .05 * x, .12 + .045 * y, .5, .5 + .2 * (y - .5)), x, y)
        } }
        assertTrue(fit.fit(samples))
        val lookingAtCenter = doubleArrayOf(.475, .1425, .5, .56)
        assertEquals(.5f, fit.estimate(lookingAtCenter)!!.second, .015f)
    }
    @Test fun regularizationDoesNotFlattenUsableNarrowEyeMotion() {
        val fit = GazeCalibration()
        val points = listOf(.15, .5, .85)
        val samples = points.flatMap { x -> points.map { y ->
            GazeCalibration.Sample(doubleArrayOf(.45 + .05 * x, .12 + .045 * y, .5, .5), x, y)
        } }
        assertTrue(fit.fit(samples))
        val predicted = fit.estimate(doubleArrayOf(.46, .156, .5, .5))!!
        assertEquals(.2f, predicted.first, .015f)
        assertEquals(.8f, predicted.second, .015f)
    }
    @Test fun personalizedFitPredictsAHeldOutTarget() {
        val fit = GazeCalibration()
        val samples = listOf(.1, .5, .9).flatMap { x -> listOf(.1, .5, .9).map { y ->
            GazeCalibration.Sample(doubleArrayOf(x, y, 0.0, 0.0), x, y)
        } }
        assertTrue(fit.fit(samples))
        val prediction = fit.estimate(doubleArrayOf(.3, .7, 0.0, 0.0))!!
        assertEquals(.3f, prediction.first, .01f); assertEquals(.7f, prediction.second, .01f)
    }
    @Test fun absentDegenerateAndNonFiniteCalibrationNeverProducesTarget() {
        val fit = GazeCalibration()
        assertNull(fit.estimate(doubleArrayOf(.5, .5, 0.0, 0.0)))
        assertFalse(fit.fit(List(9) { GazeCalibration.Sample(doubleArrayOf(.5,.5,0.0,0.0),.5,.5) }))
        assertNull(fit.estimate(doubleArrayOf(Double.NaN, .5, 0.0, 0.0)))
    }

    @Test fun robustFitLimitsInfluenceOfOneCorruptedCalibrationSample() {
        val fit = GazeCalibration()
        val samples = listOf(.1, .5, .9).flatMap { x ->
            listOf(.1, .5, .9).map { y ->
                val corrupted = x == .5 && y == .5
                GazeCalibration.Sample(doubleArrayOf(x, y, 0.0, 0.0),
                    if (corrupted) .95 else x, if (corrupted) .05 else y)
            }
        }

        assertTrue(fit.fit(samples))
        val prediction = fit.estimate(doubleArrayOf(.3, .7, 0.0, 0.0))!!
        assertEquals(.3f, prediction.first, .08f)
        assertEquals(.7f, prediction.second, .08f)
    }

    @Test fun unfamiliarPostureRejectsAnOtherwiseValidIrisEstimate() {
        val fit = GazeCalibration()
        val posture = GazeCalibration.Posture(.20, .01, .46, .02)
        val samples = listOf(.1, .5, .9).flatMap { x -> listOf(.1, .5, .9).map { y ->
            GazeCalibration.Sample(doubleArrayOf(x, y, .5, .5), x, y, posture)
        } }
        assertTrue(fit.fit(samples))
        val eyes = doubleArrayOf(.3, .7, .5, .5)
        assertNotNull(fit.model!!.estimate(eyes, posture))
        assertNull(fit.model!!.estimate(eyes, posture.copy(yaw = .13)))
        assertNull(fit.model!!.estimate(eyes, posture.copy(scale = .27)))
        assertNull(fit.model!!.estimate(eyes, null))
    }

    @Test fun dispersedOrInvalidCalibrationPosturesAreRejected() {
        val points = listOf(.1, .5, .9)
        val reference = GazeCalibration.Posture(.20, .01, .02, .03)
        val dispersed = points.flatMap { x -> points.map { y ->
            val posture = if (x == .9 && y == .9) reference.copy(yaw = .10) else reference
            GazeCalibration.Sample(doubleArrayOf(x, y, .5, .5), x, y, posture)
        } }
        assertFalse(GazeCalibration().fit(dispersed))

        val invalid = dispersed.map { it.copy(posture = reference.copy(scale = Double.NaN)) }
        assertFalse(GazeCalibration().fit(invalid))
    }
}
