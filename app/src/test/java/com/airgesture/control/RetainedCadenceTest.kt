package com.airgesture.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RetainedCadenceTest {
    @Test fun measuresIntervalsAndIncludesStalls() {
        val cadence = RetainedCadence()
        assertNull(cadence.hz)
        cadence.record(0L)
        assertNull(cadence.hz)
        cadence.record(50L)
        cadence.record(250L)
        assertEquals(8.0, requireNotNull(cadence.hz), 0.0001)
        assertEquals(200L, cadence.maximumGapMs)
        assertEquals(2, cadence.intervals)
    }

    @Test fun ignoresDamageAndNonIncreasingIntervals() {
        val cadence = RetainedCadence()
        cadence.record(100L)
        cadence.record(100L)
        cadence.record(50L)
        cadence.record(150L)
        cadence.breakSequence()
        cadence.record(1000L)
        cadence.record(1100L)
        assertEquals(10.0, requireNotNull(cadence.hz), 0.0001)
        assertEquals(100L, cadence.maximumGapMs)
        assertEquals(2, cadence.intervals)
    }
}
