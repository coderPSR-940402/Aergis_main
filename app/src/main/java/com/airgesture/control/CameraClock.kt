package com.airgesture.control

/** Camera2 guarantees cross-clock comparison only for a declared REALTIME source. */
internal enum class FrameTimeSource {
    /** Camera timestamp, elapsed-realtime domain. */
    CAMERA_ELAPSED_REALTIME,

    /** Legacy recordings only; UNKNOWN sensor clocks must not be guessed as uptime. */
    CAMERA_UPTIME,

    /** Frame age since capture callback, not sensor exposure; sensor intervals are retained. */
    ANALYZER_UPTIME
}

internal object CameraClock {
    // The engine supplies an exposure only for a declared Camera2 REALTIME source.
    fun exposureAgeMs(exposureNs: Long?, callbackNs: Long?): Long? {
        if (exposureNs == null || exposureNs <= 0 || callbackNs == null || callbackNs < exposureNs) return null
        return (callbackNs - exposureNs) / 1_000_000L
    }

    @Suppress("UNUSED_PARAMETER")
    fun detect(cameraTimestampNs: Long, uptimeMs: Long, elapsedRealtimeMs: Long,
        realtimeSource: Boolean = false): FrameTimeSource =
        if (cameraTimestampNs > 0L && realtimeSource) FrameTimeSource.CAMERA_ELAPSED_REALTIME
        else FrameTimeSource.ANALYZER_UPTIME

    fun exposedBefore(source: FrameTimeSource, timestampNs: Long, boundaryElapsedNs: Long): Boolean =
        source == FrameTimeSource.CAMERA_ELAPSED_REALTIME && timestampNs < boundaryElapsedNs

    fun deliveryMs(source: FrameTimeSource, timestampNs: Long, receivedElapsedMs: Long): Long? =
        if (source == FrameTimeSource.CAMERA_ELAPSED_REALTIME && timestampNs > 0L)
            (receivedElapsedMs - timestampNs / 1_000_000L).takeIf { it >= 0L }
        else null

    fun sampleTimestampMs(cameraTimestampNs: Long, receivedUptimeMs: Long): Long =
        if (cameraTimestampNs > 0L) cameraTimestampNs / 1_000_000L else receivedUptimeMs

    fun ageMs(source: FrameTimeSource, cameraTimestampNs: Long, receivedUptimeMs: Long,
        nowUptimeMs: Long, nowElapsedMs: Long): Long = when (source) {
        FrameTimeSource.CAMERA_ELAPSED_REALTIME -> nowElapsedMs - cameraTimestampNs / 1_000_000L
        else -> nowUptimeMs - receivedUptimeMs
    }
}

/** Confined to one CameraX analyzer executor and one binding. Only commit successful copies. */
internal class ExposureOrder {
    private var newestMs = Long.MIN_VALUE

    fun shouldSkip(timestampNs: Long, realtime: Boolean): Boolean =
        realtime && (timestampNs <= 0L || timestampNs / 1_000_000L <= newestMs)

    fun copied(timestampNs: Long, receivedElapsedMs: Long) {
        // A malformed future exposure must not prevent recovery on the next callback.
        val sampleMs = timestampNs / 1_000_000L
        if (sampleMs <= receivedElapsedMs && sampleMs > newestMs) newestMs = sampleMs
    }
}

/** Wrap the serial analyzer executor so queued time is measured before CameraX calls analyze. */
internal class CameraAnalyzerExecutor(
    private val delegate: java.util.concurrent.Executor,
    private val uptimeMs: () -> Long
) : java.util.concurrent.Executor {
    // Only accessed by the serial capture worker.
    var delayMs = 0L
        private set

    override fun execute(command: Runnable) {
        val submitted = uptimeMs()
        delegate.execute {
            delayMs = uptimeMs() - submitted
            command.run()
        }
    }
}
