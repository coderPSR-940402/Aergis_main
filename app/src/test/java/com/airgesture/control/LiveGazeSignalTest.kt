package com.airgesture.control

import com.airgesture.control.PointerCoordinateMapper.Point
import com.airgesture.control.gaze.GazeDisplay
import com.airgesture.control.gaze.LiveGazeSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveGazeSignalTest {
    private val display = GazeDisplay(1000, 2000, 0)
    private val center = Point(.5f, .5f)
    private val right = Point(.52f, .5f)

    @Test fun rejectsMissingOldFutureAndDisagreeingSamplesAndRequiresFreshRecovery() {
        val signal = LiveGazeSignal()
        signal.accept(center, 1000L, display)
        signal.accept(center, 1000L, display)
        assertNull(signal.estimate(1010L))
        signal.accept(right, 1150L, display)
        assertNull(signal.estimate(1149L))
        assertEquals(right, signal.estimate(1400L))
        assertNull(signal.estimate(1401L))

        val down = Point(.5f, .54f)
        signal.accept(down, 1300L, display)
        assertNull(signal.estimate(1310L)) // .04 screen heights is .08 short edges.
        signal.accept(null, 1450L, display)
        signal.accept(center, 1600L, display)
        assertNull(signal.estimate(1610L))
        signal.accept(right, 1750L, display)
        assertEquals(right, signal.estimate(1760L))
        val snapshot = signal.snapshot(1760L)
        assertEquals(true, snapshot.stable)
        assertEquals(10L, snapshot.ageMs)
        assertEquals(6L, snapshot.acceptedSamples)
        assertEquals(1L, snapshot.rejectedSamples)
        assertEquals(1L, snapshot.dropoutSamples)
        assertEquals(1, snapshot.consecutiveStableSamples)
        signal.clear()
        assertNull(signal.estimate(1761L))
        val cleared = signal.snapshot(1761L)
        assertEquals(false, cleared.stable)
        assertNull(cleared.ageMs)
        assertEquals(0L, cleared.acceptedSamples)
    }
}
