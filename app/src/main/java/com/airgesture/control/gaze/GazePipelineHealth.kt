package com.airgesture.control.gaze

/** Bounded counters for diagnosing currentness and model availability without storing frames. */
internal class GazePipelineHealth {
    data class Snapshot(
        val offered: Long,
        val admitted: Long,
        val cadenceDropped: Long,
        val busyDropped: Long,
        val invalidAge: Long,
        val lateResults: Long,
        val modelFailures: Long,
        val unusableResults: Long,
        val published: Long
    )

    private var offered = 0L
    private var admitted = 0L
    private var cadenceDropped = 0L
    private var busyDropped = 0L
    private var invalidAge = 0L
    private var lateResults = 0L
    private var modelFailures = 0L
    private var unusableResults = 0L
    private var published = 0L

    @Synchronized fun reset() {
        offered = 0L; admitted = 0L; cadenceDropped = 0L; busyDropped = 0L
        invalidAge = 0L; lateResults = 0L; modelFailures = 0L; unusableResults = 0L; published = 0L
    }

    @Synchronized fun offered() { offered++ }
    @Synchronized fun admitted() { admitted++ }
    @Synchronized fun cadenceDropped() { cadenceDropped++ }
    @Synchronized fun busyDropped() { busyDropped++ }
    @Synchronized fun invalidAge() { invalidAge++ }
    @Synchronized fun result(observation: GazeLab.Observation) {
        if (observation.features == null) {
            when {
                observation.message.startsWith("Eye sample arrived late") -> lateResults++
                observation.message.startsWith("Gaze model unavailable") -> modelFailures++
                else -> unusableResults++
            }
        } else published++
    }

    @Synchronized fun snapshot() = Snapshot(
        offered, admitted, cadenceDropped, busyDropped, invalidAge, lateResults,
        modelFailures, unusableResults, published
    )
}
