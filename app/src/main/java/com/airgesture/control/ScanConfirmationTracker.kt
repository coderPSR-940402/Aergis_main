package com.airgesture.control

internal data class ScanTargetReceipt(val revision: Long, val epoch: Long, val drawnAtNs: Long, val timed: Boolean)

internal sealed interface ScanHandSignal {
    data object Neutral : ScanHandSignal
    data object Uncertain : ScanHandSignal
    data class Candidate(val action: AirAction, val origin: ActionOrigin, val identity: String) : ScanHandSignal
}

/** A particular observed occurrence. Only the gesture detectors can request dispatch. */
internal class ScanConfirmation internal constructor(
    val target: ScanTargetReceipt, val actionEpoch: Long, val signal: ScanHandSignal.Candidate
)

/** Matches camera exposure and onset to one drawn target across the camera and service threads. */
internal class ScanConfirmationTracker {
    private data class Open(val target: ScanTargetReceipt, val owner: String, val epoch: Long, val timeNs: Long)
    private data class Onset(val proof: ScanConfirmation, val owner: String, val timeNs: Long, val lastNs: Long)

    private var open: Open? = null
    private var onset: Onset? = null
    private var lastExposureNs = 0L

    @Synchronized
    fun observe(target: ScanTargetReceipt?, exposureNs: Long?, nowNs: Long, actionEpoch: Long,
        owner: String?, signal: ScanHandSignal, paceMs: Long): ScanConfirmation? {
        if (exposureNs == null || exposureNs <= lastExposureNs || exposureNs > nowNs ||
            nowNs - exposureNs > MAX_AGE_NS) {
            revoke()
            return null
        }
        lastExposureNs = exposureNs
        // Exposures surrounding onDraw or a scheduled boundary cannot establish a new onset.
        // Keep the same margin on manual draws, even if the next timer tick has been canceled.
        if (target == null || owner.isNullOrBlank() || exposureNs - target.drawnAtNs < BOUNDARY_NS ||
            signal == ScanHandSignal.Uncertain) {
            revoke()
            return null
        }
        if (signal == ScanHandSignal.Neutral) {
            onset = null
            open = Open(target, owner, actionEpoch, exposureNs)
            return null
        }
        signal as ScanHandSignal.Candidate
        val current = onset
        if (current != null) {
            if (current.proof.target == target && current.proof.actionEpoch == actionEpoch &&
                current.proof.signal == signal && current.owner == owner && isLive(current, nowNs) &&
                exposureNs - current.lastNs <= MAX_GAP_NS) {
                onset = current.copy(lastNs = exposureNs)
                return current.proof
            }
            revoke()
            return null
        }
        val ready = open
        open = null
        if (ready == null || ready.target != target || ready.epoch != actionEpoch || ready.owner != owner ||
            exposureNs - ready.timeNs > MAX_GAP_NS ||
            (target.timed && exposureNs - target.drawnAtNs >= paceMs * NS_PER_MS - BOUNDARY_NS)) return null
        return ScanConfirmation(target, actionEpoch, signal).also {
            onset = Onset(it, owner, exposureNs, exposureNs)
        }
    }

    @Synchronized
    fun accepts(proof: ScanConfirmation?, target: ScanTargetReceipt?, action: AirAction, origin: ActionOrigin,
        actionEpoch: Long, nowNs: Long): Boolean {
        val pending = onset ?: return false
        return proof === pending.proof && proof.target == target && proof.actionEpoch == actionEpoch &&
            proof.signal.action == action && proof.signal.origin == origin && isLive(pending, nowNs)
    }

    @Synchronized
    fun freezes(target: ScanTargetReceipt, nowNs: Long): Boolean =
        onset?.let { it.proof.target == target && isLive(it, nowNs) } == true

    @Synchronized
    fun revoke() {
        open = null
        onset = null
    }

    private fun isLive(pending: Onset, nowNs: Long): Boolean =
        nowNs - pending.lastNs <= MAX_AGE_NS && nowNs - pending.timeNs < MAX_HOLD_NS

    private companion object {
        const val NS_PER_MS = 1_000_000L
        const val BOUNDARY_NS = 64L * NS_PER_MS
        const val MAX_HOLD_NS = 650L * NS_PER_MS
        const val MAX_AGE_NS = VisionResultFreshnessPolicy.DEFAULT_MAX_AGE_MS * NS_PER_MS
        const val MAX_GAP_NS = VisionResultFreshnessPolicy.DEFAULT_MAX_GAP_MS * NS_PER_MS
    }
}
