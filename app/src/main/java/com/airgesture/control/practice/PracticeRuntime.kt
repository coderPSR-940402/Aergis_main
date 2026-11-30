package com.airgesture.control.practice

import com.airgesture.control.AirRuntime
import com.airgesture.control.AirRuntimeState
import com.airgesture.control.ControlMode
import com.airgesture.control.ForegroundSafety
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Explicit foreground consent to publish camera evidence into a Practice page. */
internal object PracticeRuntime {
    data class CaptureTarget(val generation: Long, val trial: PracticeTrial, val inputEpoch: Long)
    private data class Active(
        val target: CaptureTarget,
        val packageName: String,
        val session: PracticeSession,
        var evidenceDeadlineMs: Long? = null
    )

    private val _state = MutableStateFlow<PracticeState?>(null)
    val state = _state.asStateFlow()
    private var active: Active? = null
    private var generation = 0L

    fun canStart(runtime: AirRuntimeState, packageName: String): Boolean =
        runtime.running && runtime.cameraReady && runtime.controlMode == ControlMode.READY &&
            runtime.foregroundContext.safety == ForegroundSafety.SAFE &&
            runtime.foregroundContext.packageName == packageName

    @Synchronized
    fun start(trial: PracticeTrial, packageName: String) {
        if (!canStart(AirRuntime.state.value, packageName)) return
        // Do not use exposures captured before the user started this trial.
        AirRuntime.invalidatePendingActions()
        val runtime = AirRuntime.state.value
        if (!canStart(runtime, packageName)) return
        val session = PracticeSession(trial)
        active = Active(CaptureTarget(++generation, trial, runtime.inputEpoch), packageName, session)
        _state.value = session.state
    }

    @Synchronized
    fun stop() {
        active = null
        _state.value = null
    }

    @Synchronized
    fun captureTarget(inputEpoch: Long): CaptureTarget? =
        current()?.target?.takeIf { it.inputEpoch == inputEpoch }

    @Synchronized
    fun observe(target: CaptureTarget, frame: PracticeFrame) {
        val trial = current()?.takeIf { it.target == target } ?: return
        trial.session.observe(frame)
        if (frame.accepted && frame.ageMs in 0L..PracticeSession.FRESH_MS) {
            trial.evidenceDeadlineMs = frame.observedUptimeMs + PracticeSession.MAX_GAP_MS
        }
        _state.value = trial.session.state
    }

    @Synchronized
    fun record(nowUptimeMs: Long) {
        val trial = current() ?: return
        trial.session.startRecording(nowUptimeMs)
        _state.value = trial.session.state
    }

    @Synchronized
    fun tick(nowUptimeMs: Long) {
        val trial = current() ?: return
        if (trial.target.trial == PracticeTrial.PERSONAL_MOVEMENT) {
            trial.session.tick(nowUptimeMs)
        } else {
            val deadline = trial.evidenceDeadlineMs
            if (deadline != null && nowUptimeMs > deadline) {
                trial.session.expireEvidence()
                trial.evidenceDeadlineMs = null
            }
        }
        _state.value = trial.session.state
    }

    private fun current(): Active? {
        val trial = active ?: return null
        val runtime = AirRuntime.state.value
        if (!canStart(runtime, trial.packageName) || runtime.inputEpoch != trial.target.inputEpoch) {
            stop()
            return null
        }
        return trial
    }
}
