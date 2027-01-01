package com.airgesture.control

/** Immutable confirmation provenance; never consulted for control authority. */
internal data class PointerTapContactEvidence(
    val frameId: Long, val owner: String, val epoch: Long, val input: Long
)

/**
 * Thin observer bridge between Aergis' existing action pipeline and [LiveDiagnostics].
 *
 * This object deliberately owns no gesture, pointer, dispatch, or accessibility state. The
 * authoritative request id, frozen target and terminal outcomes remain owned by the existing
 * runtime; DevLoop only mirrors them into the diagnostic correlator.
 */
internal object AergisDevLoop {
    @Volatile private var worker: DevLoopWorker? = null
    private var finalizing: java.util.concurrent.Future<*>? = null
    private val contactValidator = com.airgesture.control.filtering.KinematicValidator()

    /** Serializes the capture lifecycle boundary with read-only shell snapshot queries. */
    @Synchronized fun <T> readEvidence(block: (String) -> T): T = block(
        if (worker != null) "active" else if (finalizing?.isDone == false) "finalizing" else "inactive"
    )

    @Synchronized fun start(context: android.content.Context) {
        if (worker != null) return
        runCatching {
            DevLoopWorker(java.io.File(context.filesDir, "devloop"),
                "${BuildConfig.SOURCE_COMMIT}:${BuildConfig.VERSION_CODE}",
                android.os.SystemClock::uptimeMillis, System::currentTimeMillis,
                { android.util.Log.i("AergisDevLoop", it) }).also { worker = it; it.start() }
        }
    }

    @Synchronized fun stop(): java.util.concurrent.Future<*>? {
        val previous = worker
        worker = null
        return runCatching { previous?.stop() }.getOrNull().also { finalizing = it }
    }

    fun isObservingFrames(): Boolean = worker != null

    fun sampleFrame(sample: LiveDiagnosticSample, rawX: Float?, rawY: Float?, tracking: Boolean) {
        runCatching { worker?.observe { sample(sample, rawX, rawY, tracking) } }
    }

    /** Copy geometry before recognition/action gates; never feed it back into control. */
    fun recordContactGeometry(points: List<com.airgesture.control.filtering.Point3D>,
        aspect: Float, depthScale: Float, frameId: Long, owner: String?, epoch: Long, input: Long,
        gate: String, anchor: PointerAnchor) {
        val current = worker ?: return
        runCatching {
            val distance = anchor.contactSignal(contactValidator.calculateNormalizedFingerDistance(points, aspect, anchor.contactTip))
            val depth = contactValidator.calculateNormalizedFingerDepthDistance(points, aspect, depthScale, anchor.contactTip)
            val now = android.os.SystemClock.uptimeMillis()
            current.observe { contactGeometry(frameId, now, owner, epoch, input, distance, depth, gate) }
        }
    }

    fun recordContactDecision(frameId: Long, gate: String) {
        val now = android.os.SystemClock.uptimeMillis()
        runCatching { worker?.observe { contactDecision(frameId, now, gate) } }
    }

    fun recordPendingPointerTap(evidence: PointerTapContactEvidence?) {
        val now = android.os.SystemClock.uptimeMillis()
        runCatching { worker?.observe { pendingPointerTap(evidence, now) } }
    }

    fun recordSelectionUnconfirmed(requestId: Long, reason: String) {
        val now = android.os.SystemClock.uptimeMillis()
        runCatching { worker?.observe { selectionUnconfirmed(requestId, now, reason) } }
    }

    fun checkpoint() {
        val now = android.os.SystemClock.uptimeMillis()
        val wall = System.currentTimeMillis()
        runCatching { worker?.observe { checkpoint(now, wall) } }
    }

    @Volatile
    private var diagnostics: LiveDiagnostics? = null

    fun install(liveDiagnostics: LiveDiagnostics) {
        diagnostics = liveDiagnostics
    }

    fun uninstall() {
        diagnostics = null
    }

    internal fun installForTest(liveDiagnostics: LiveDiagnostics) = install(liveDiagnostics)

    internal fun resetForTest() = uninstall()

    fun openAction(
        requestId: Long,
        openedUptimeMs: Long,
        action: String,
        frozenTargetX: Float,
        frozenTargetY: Float,
        sessionEpoch: Long,
        inputEpoch: Long,
        pointerTapContact: PointerTapContactEvidence? = null
    ) {
        runCatching { worker?.observe { open(requestId, openedUptimeMs, action, frozenTargetX, frozenTargetY,
            sessionEpoch, inputEpoch, pointerTapContact) } }
        val current = diagnostics ?: return
        runCatching {
            current.openInteraction(
                requestId = requestId,
                openedUptimeMs = openedUptimeMs,
                action = action,
                frozenTargetX = frozenTargetX,
                frozenTargetY = frozenTargetY,
                sessionEpoch = sessionEpoch,
                inputEpoch = inputEpoch
            )
        }
    }

    fun recordActionOutcome(
        outcome: ActionDispatchOutcome,
        requestId: Long,
        uptimeMs: Long
    ) {
        runCatching { worker?.observe { outcome(outcome, requestId, uptimeMs) } }
        val current = diagnostics ?: return
        runCatching {
            when (outcome) {
                ActionDispatchOutcome.SUBMITTED -> current.recordDispatch(requestId, uptimeMs)
                ActionDispatchOutcome.COMPLETED -> current.recordOutcome(
                    requestId = requestId,
                    terminal = LiveInteractionTerminal.SUCCESS,
                    uptimeMs = uptimeMs
                )
                ActionDispatchOutcome.CANCELLED -> current.recordOutcome(
                    requestId = requestId,
                    terminal = LiveInteractionTerminal.CANCELLED,
                    uptimeMs = uptimeMs,
                    reasonCode = "cancelled"
                )
                ActionDispatchOutcome.POLICY_DENIED -> current.recordFailure(
                    requestId, uptimeMs, "policy_denied"
                )
                ActionDispatchOutcome.PLATFORM_REJECTED -> current.recordFailure(
                    requestId, uptimeMs, "platform_rejected"
                )
                ActionDispatchOutcome.PLATFORM_UNAVAILABLE -> current.recordFailure(
                    requestId, uptimeMs, "platform_unavailable"
                )
                ActionDispatchOutcome.EXECUTION_FAILED -> current.recordFailure(
                    requestId, uptimeMs, "execution_failed"
                )
            }
        }
    }

    private fun LiveDiagnostics.recordFailure(
        requestId: Long,
        uptimeMs: Long,
        reasonCode: String
    ) {
        recordOutcome(
            requestId = requestId,
            terminal = LiveInteractionTerminal.FAILED,
            uptimeMs = uptimeMs,
            reasonCode = reasonCode
        )
    }
}
