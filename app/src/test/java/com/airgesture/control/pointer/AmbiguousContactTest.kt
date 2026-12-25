package com.airgesture.control.pointer

import org.junit.Assert.*
import org.junit.Test

class AmbiguousContactTest {
    @Test fun reportedSamplesCannotLockOrClickEvenWithFavorableDepth() {
        val gate = ClickHysteresisStateMachine()
        // Synthetic open and initial approach. Only the six fixture rows are measured.
        gate.processFrame(.5f, 39650)
        gate.processFrame(.22f, 39723)
        assertTrue(gate.isPointerLocked)
        javaClass.getResourceAsStream("/recordings/ambiguous-contact-1533.csv")!!
            .bufferedReader().useLines { rows ->
                rows.filter { it.first().isDigit() }.forEach { row ->
                    val (time, distance) = row.split(',')
                    assertFalse(gate.processFrame(distance.toFloat(), time.toLong()))
                    assertEquals(time, time.toLong() < 39973L, gate.isPointerLocked)
                }
            }
    }

    @Test fun overdueFrameNeverConvertsTimeoutToLowCadenceClick() {
        val gate = ClickHysteresisStateMachine()
        gate.processFrame(.5f, 0)
        gate.processFrame(.21f, 40)
        gate.processFrame(.16f, 75)
        assertFalse(gate.processFrame(.15f, 300))
        assertEquals("AMBIGUOUS_ENGAGEMENT_TIMEOUT", gate.contactRejection)
        assertFalse(gate.isPointerLocked)
        assertFalse(gate.processFrame(.15f, 330))
        assertNull(gate.contactRejection)
        assertTrue(gate.processFrame(.15f, 380))
    }

    @Test fun expiredApproachCannotSupplyContactEvidenceOrRelockOnBandNoise() {
        val gate = ClickHysteresisStateMachine()
        gate.processFrame(.5f, 0)
        gate.processFrame(.22f, 33)
        assertFalse(gate.processFrame(.17f, 67))
        assertFalse(gate.processFrame(.21f, 183))
        assertFalse(gate.processFrame(.19f, 282))
        assertTrue(gate.isPointerLocked)
        assertFalse(gate.processFrame(.22f, 283))
        assertEquals("AMBIGUOUS_ENGAGEMENT_TIMEOUT", gate.contactRejection)
        assertFalse(gate.isPointerLocked)
        assertFalse(gate.processFrame(.21f, 317))
        assertFalse(gate.isPointerLocked)
        assertFalse(gate.processFrame(.17f, 350))
        assertTrue(gate.processFrame(.16f, 400))
        for (time in 500L..2000L step 100L) {
            assertFalse(gate.processFrame(.16f, time))
            assertTrue(gate.isPointerLocked)
        }
        assertTrue(gate.dragReady)
        assertFalse(gate.processFrame(.33f, 2100))
        assertFalse(gate.isPointerLocked)
        assertTrue(gate.processFrame(.14f, 2200))
    }
}
