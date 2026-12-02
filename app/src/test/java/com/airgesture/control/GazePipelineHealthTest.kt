package com.airgesture.control

import com.airgesture.control.gaze.GazeLab
import com.airgesture.control.gaze.GazePipelineHealth
import org.junit.Assert.assertEquals
import org.junit.Test

class GazePipelineHealthTest {
    @Test fun snapshotSeparatesAdmissionDropsAndObservationOutcomes() {
        val health = GazePipelineHealth()
        health.offered()
        health.admitted()
        health.cadenceDropped()
        health.busyDropped()
        health.invalidAge()
        health.result(GazeLab.Observation(null, 1L, "Eye sample arrived late. Try Extra time."))
        health.result(GazeLab.Observation(null, 2L, "Gaze model unavailable."))
        health.result(GazeLab.Observation(null, 3L, "Keep both eyes visible."))
        health.result(GazeLab.Observation(doubleArrayOf(.1, .2), 4L, "Eyes detected"))

        assertEquals(GazePipelineHealth.Snapshot(1L, 1L, 1L, 1L, 1L, 1L, 1L, 1L, 1L), health.snapshot())
        health.reset()
        assertEquals(GazePipelineHealth.Snapshot(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L), health.snapshot())
    }
}
