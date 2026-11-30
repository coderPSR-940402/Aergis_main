package com.airgesture.control.practice

/** Logical switch rehearsal scoped to in-app sample tiles. */
internal class PracticeSwitch {
    private var startedAt: Long? = null
    private var frozenAt: Long? = null
    private var frozenTarget: Int? = null
    val previewing: Boolean get() = frozenTarget != null

    fun start(nowMs: Long) {
        stop()
        startedAt = nowMs
    }

    fun stop() {
        startedAt = null
        frozenAt = null
        frozenTarget = null
    }

    fun targetAt(nowMs: Long): Int? {
        val start = startedAt ?: return null
        val frozen = frozenAt
        if (frozen != null) {
            if (nowMs - frozen in 0 until PREVIEW_MS) return frozenTarget
            stop()
            return null
        }
        val age = nowMs - start
        if (age < 0 || age >= PACE_MS * TARGETS * 2) {
            stop()
            return null
        }
        return (age / PACE_MS % TARGETS).toInt()
    }

    fun press(nowMs: Long): Int? {
        val target = targetAt(nowMs) ?: return null
        val frozen = frozenAt
        if (frozen == null) {
            frozenAt = nowMs
            frozenTarget = target
            return null
        }
        if (nowMs - frozen < MIN_CONFIRM_MS) return null
        stop()
        return target
    }

    companion object {
        const val TARGETS = 4
        private const val PACE_MS = 1200L
        private const val PREVIEW_MS = 2500L
        private const val MIN_CONFIRM_MS = 250L
    }
}
