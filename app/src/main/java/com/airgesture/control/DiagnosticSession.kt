package com.airgesture.control

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class DiagnosticExport(val pdf: File, val bundle: File)

/** Rates describe retained records only. A damaged line ends the current sequence. */
internal class RetainedCadence {
    private var previous: Long? = null
    private var elapsedMs = 0.0
    var intervals = 0
        private set
    var maximumGapMs = 0L
        private set
    val hz: Double? get() = if (intervals == 0) null else 1000.0 * intervals / elapsedMs

    fun breakSequence() { previous = null }

    fun record(timestampMs: Long) {
        val start = previous
        previous = timestampMs
        if (start == null || timestampMs <= start) return
        val gap = timestampMs - start
        intervals++
        elapsedMs += gap
        maximumGapMs = maxOf(maximumGapMs, gap)
    }
}

/** Writer-thread confined. Incremental logs remain available if export fails. */
internal class DiagnosticSession private constructor(val directory: File, private val metadata: JSONObject,
    private val maxFrames: Int, private val recovered: Boolean) {
    constructor(directory: File, metadata: JSONObject, maxFrames: Int) : this(directory, metadata, maxFrames, false)
    private val payloadLimit = metadata.optLong("payloadLimitBytes", DEFAULT_LIMIT)
        .coerceIn(1L, DEFAULT_LIMIT)
    private var payload = 0L
    private var segment = 0
    private var segmentStart: Long? = null
    var storageStop: String? = null
        private set

    // Reserve space for the eventual ZIP plus filesystem overhead and other app work.
    private fun reserve(bytes: Long): Boolean {
        if (storageStop != null) return false
        storageStop = when {
            payload + bytes > payloadLimit -> "Session payload limit reached"
            directory.usableSpace < payload + 2 * bytes + FREE_RESERVE -> "Low free space"
            else -> null
        }
        if (storageStop != null) return false
        payload += bytes
        return true
    }

    private fun frameLogs() = directory.listFiles().orEmpty()
        .filter { it.name == "frames.jsonl" || it.name.matches(Regex("frames-[0-9]{4}[.]jsonl")) }
        .sortedBy { if (it.name == "frames.jsonl") "" else it.name }

    private var writer: java.io.BufferedWriter? = null
    private var events: java.io.BufferedWriter? = null
    private var closed = recovered
    private var unreadableFrameRecords = 0
    private var stoppedAtMs: Long? = null
    private var frames = 0
    private var tracked = 0
    private var images = 0
    private var firstTimestamp: Long? = null
    private val cadence = RetainedCadence()
    private var inferenceSamples = 0
    private var inferenceTotal = 0.0
    private var inferenceMax = 0L
    private var lastFrame: JSONObject? = null
    private val reasons = linkedMapOf<String, Int>()
    private val lineage = linkedMapOf<String, MutableMap<String, PointerLineageMetrics>>()
    private var comparisonContext: List<String?>? = null
    private var comparisonTimestamp: Long? = null
    private var comparisonRun: String? = null
    private var comparisonRunCount = 0
    private val runCounts = mutableMapOf<String, Int>()
    private val pointerRejections = linkedMapOf<String, Int>()
    private var lastVisible: Boolean? = null
    private var visibilityInterruptions = 0
    private val heatmap = IntArray(100)
    var droppedRecords = 0L
    var imageFailures = 0L
    var stopReason = "User stopped"
    var writeError: String? = null

    init {
        require(maxFrames > 0)
        check(directory.mkdirs() || directory.isDirectory)
        if (!recovered) {
            check(!File(directory, "metadata.json").exists() && !File(directory, "frames.jsonl").exists()) {
                "Recording directory already contains evidence"
            }
            metadata.put("segmentDurationMs", SEGMENT_MS).put("payloadLimitBytes", payloadLimit)
                .put("sessionId", directory.name)
            File(directory, "metadata.json").writeText(metadata.toString(2))
            writer = File(directory, "frames.jsonl").bufferedWriter()
            events = File(directory, "events.jsonl").bufferedWriter()
        }
    }

    fun append(frame: JSONObject, jpeg: ByteArray?): Boolean {
        check(!closed) { "Recording already stopped" }
        if (frames >= maxFrames) return false
        val time = frame.getLong("timestampMs")
        val rotate = segmentStart?.let { time - it >= SEGMENT_MS } == true
        frame.put("recordingSegment", if (rotate) segment + 1 else segment)
        val filename = "images/frame-$time.jpg"
        if (jpeg != null) frame.put("image", filename)
        val line = frame.toString()
        if (!reserve(line.toByteArray().size + 1L + (jpeg?.size ?: 0))) return false
        if (rotate) {
            writer!!.close()
            segment++
            val next = File(directory, "frames-" + segment.toString().padStart(4, '0') + ".jsonl")
            check(next.createNewFile())
            writer = next.bufferedWriter()
        }
        if (rotate || segmentStart == null) segmentStart = time
        if (jpeg != null) {
            val image = File(directory, filename)
            image.parentFile?.mkdirs()
            image.writeBytes(jpeg)
        }
        writer!!.apply { write(line); newLine(); flush() }
        accumulate(frame)
        return true
    }

    private fun accumulate(frame: JSONObject) {
        val timestamp = frame.getLong("timestampMs")
        val image = frame.optString("image")
        if (image.matches(Regex("images/frame-[0-9]+\\.jpg")) && File(directory, image).isFile) images++
        if (firstTimestamp == null) firstTimestamp = timestamp
        cadence.record(timestamp)
        // Schema 1's top-level duration also included setup, publication and diagnostics.
        val timing = frame.optJSONObject("timing") ?: frame.takeIf { metadata.optInt("schema") >= 2 }
        timing?.optLong("inferenceMs", -1L)?.takeIf { it >= 0L }?.let { duration ->
            inferenceSamples++
            inferenceTotal += duration
            inferenceMax = maxOf(inferenceMax, duration)
        }
        val reason = frame.optString("reason", "UNKNOWN")
        reasons[reason] = (reasons[reason] ?: 0) + 1
        val pointer = frame.optJSONObject("pointer")
        if (pointer?.optBoolean("tracking") == true) {
            tracked++
            val x = pointer.optDouble("x")
            val y = pointer.optDouble("y")
            if (x.isFinite() && y.isFinite()) heatmap[(y.coerceIn(0.0, 1.0) * 10).toInt().coerceAtMost(9) * 10 +
                (x.coerceIn(0.0, 1.0) * 10).toInt().coerceAtMost(9)]++
        }
        val rejection = frame.optString("pointerRejection", "UNSPECIFIED")
        pointerRejections[rejection] = (pointerRejections[rejection] ?: 0) + 1
        if (frame.has("cursorVisible")) {
            val visible = frame.optBoolean("cursorVisible")
            if (lastVisible == true && !visible) visibilityInterruptions++
            lastVisible = visible
        }
        val comparison = frame.optJSONObject("comparison")
        fun point(name: String): PointerCoordinateMapper.Point? {
            val value = comparison?.optJSONObject(name) ?: return null
            val x = value.optDouble("x"); val y = value.optDouble("y")
            return if (value.opt("x") is Number && value.opt("y") is Number &&
                x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0) PointerCoordinateMapper.Point(x.toFloat(), y.toFloat()) else null
        }
        val measured = point("mappedTip"); val current = point("current"); val vc49 = point("vc49")
        val precision = point("precision")
        val classic = point("classic")
        if (measured != null && current != null && vc49 != null) {
            val segment = frame.optString("testSegment", "UNLABELLED")
            val context = listOf("testSegment", "filterMode", "commandOwnerId", "pointerAnchor", "calibration", "actionEpoch", "rotation")
                .map { key -> frame.opt(key)?.takeUnless { it == JSONObject.NULL }?.toString() } + (precision != null).toString() + (classic != null).toString()
            val gap = comparisonTimestamp?.let { timestamp - it }
            if (comparisonRun == null || context != comparisonContext || frame.optBoolean("ownerChanged") ||
                gap == null || gap !in 1L..150L) {
                comparisonRunCount++
                if (comparisonRunCount <= MAX_SUMMARY_RUNS) {
                    val count = (runCounts[segment] ?: 0) + 1
                    runCounts[segment] = count
                    comparisonRun = if (count == 1) segment else "$segment#$count"
                } else {
                    comparisonRun = segment
                }
            }
            comparisonContext = context
            comparisonTimestamp = timestamp
            // Long sessions with irregular inference may start a new run on every frame.
            // Bound both live metrics and the final JSON object graph. Raw logs stay intact.
            if (comparisonRunCount <= MAX_SUMMARY_RUNS) {
                val metrics = lineage.getOrPut(comparisonRun!!) { linkedMapOf() }
                for ((mode, value) in listOf("current" to current, "vc49" to vc49, "precision" to precision, "classic" to classic)) {
                    if (value != null) metrics.getOrPut(mode) { PointerLineageMetrics() }.sample(measured, value, segment == "STATIONARY")
                }
            }
        } else {
            comparisonRun = null
        }
        frames++
        lastFrame = frame
    }

    fun event(value: JSONObject) {
        check(!closed)
        val line = value.toString()
        if (!reserve(line.toByteArray().size + 1L)) return
        events!!.apply { write(line); newLine(); flush() }
    }

    fun finish(endedAtMs: Long): DiagnosticExport {
        val stoppedAt = stoppedAtMs ?: endedAtMs.also { stoppedAtMs = it }
        if (!closed) {
            // Closing is attempted independently; a write failure cannot prevent log preservation.
            runCatching { writer?.close() }.onFailure { writeError = "Frame log close failed" }
            runCatching { events?.close() }.onFailure { writeError = "Event log close failed" }
            writer = null
            events = null
            closed = true
        }
        val startedAt = metadata.optLong("startedAtMs", firstTimestamp ?: stoppedAt)
        val logs = frameLogs()
        val complete = !recovered && storageStop == null && writeError == null &&
            droppedRecords == 0L && imageFailures == 0L && stopReason == "User stopped"
        val summary = JSONObject().put("complete", complete).put("segments", logs.size).put("frames", frames).put("tracked", tracked).put("cameraSamples", images)
            .put("durationMs", (stoppedAt - startedAt).coerceAtLeast(0L))
            .put("trackingPercent", if (frames == 0) 0.0 else tracked * 100.0 / frames)
            .put("retainedFrameHz", cadence.hz ?: JSONObject.NULL).put("retainedFrameIntervals", cadence.intervals)
            .put("maximumFrameGapMs", cadence.maximumGapMs).put("inferenceSamples", inferenceSamples)
            .put("meanInferenceMs", if (inferenceSamples == 0) JSONObject.NULL else inferenceTotal / inferenceSamples)
            .put("maximumInferenceMs", if (inferenceSamples == 0) JSONObject.NULL else inferenceMax).put("reasons", JSONObject(reasons as Map<*, *>))
            .put("heatmap", JSONArray(heatmap.toList())).put("droppedRecords", if (recovered) JSONObject.NULL else droppedRecords)
            .put("imageFailures", if (recovered) JSONObject.NULL else imageFailures).put("stopReason", storageStop ?: stopReason)
            .put("recovered", recovered).put("unreadableFrameRecords", unreadableFrameRecords)
            .put("writeError", writeError ?: JSONObject.NULL).put("lastFrame", lastFrame ?: JSONObject.NULL)
        val comparisons = JSONObject()
        lineage.forEach { (segment, metrics) ->
            val modes = JSONObject()
            metrics.forEach { (mode, values) -> modes.put(mode, JSONObject(values.snapshot() as Map<*, *>)) }
            comparisons.put(segment, modes)
        }
        summary.put("lineageComparison", comparisons)
            .put("lineageRunsOmitted", (comparisonRunCount - MAX_SUMMARY_RUNS).coerceAtLeast(0))
            .put("visibilityInterruptions", visibilityInterruptions)
            .put("pointerRejections", JSONObject(pointerRejections as Map<*, *>))
        val eventFile = File(directory, "events.jsonl")
        val actionSummary = if (eventFile.isFile) eventFile.useLines { lines ->
            DiagnosticActionSummary.summarize(lines.filter { it.isNotBlank() }.map { line ->
                runCatching { JSONObject(line) }.getOrElse { JSONObject().put("event", "unreadable") }
            })
        } else DiagnosticActionSummary.summarize(emptySequence())
        summary.put("actionEvidence", actionSummary)
        File(directory, "summary.json").writeText(summary.toString(2))
        val pdf = File(directory, "report.pdf")
        DiagnosticReport.write(pdf, metadata, summary)
        val bundle = File(directory, "recording.zip")
        val temporary = File(directory, "recording.zip.partial")
        ZipOutputStream(temporary.outputStream().buffered()).use { zip ->
            // Preserve the legacy single-stream ZIP contract without a second on-disk copy.
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry("frames.jsonl"))
            val buffer = ByteArray(64 * 1024)
            var needsSeparator = false
            logs.forEach { log ->
                log.inputStream().use { input ->
                    var firstChunk = true
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        // A torn final line must not corrupt the first record of the next log.
                        if (firstChunk && needsSeparator) zip.write('\n'.code)
                        zip.write(buffer, 0, count)
                        firstChunk = false
                        needsSeparator = buffer[count - 1] != '\n'.code.toByte()
                    }
                }
            }
            zip.closeEntry()
            directory.walkTopDown().filter { it.isFile && it != bundle && it != temporary && it !in logs }.forEach { file ->
                // Recompressing already-compressed JPEG samples adds CPU cost during stop.
                zip.setLevel(if (file.extension == "jpg") Deflater.NO_COMPRESSION else Deflater.BEST_SPEED)
                zip.putNextEntry(ZipEntry(file.relativeTo(directory).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        check(temporary.renameTo(bundle)) { "Could not finalize recording ZIP" }
        return DiagnosticExport(pdf, bundle)
    }

    companion object {
        private const val MAX_SUMMARY_RUNS = 512
        private const val SEGMENT_MS = 120_000L
        private const val FREE_RESERVE = 64L * 1024 * 1024
        const val DEFAULT_LIMIT = 1024L * 1024 * 1024
        /** Rebuild derived reports only. Original metadata, logs and images are never opened for writing. */
        @JvmStatic
        fun recover(directory: File): DiagnosticSession {
            val metadata = JSONObject(File(directory, "metadata.json").readText())
            val session = DiagnosticSession(directory, metadata, 36_000, true)
            session.stopReason = "Recovered interrupted recording"
            var lastTimestamp = metadata.optLong("startedAtMs", 0L)
            check(File(directory, "frames.jsonl").isFile)
            session.frameLogs().forEach { log ->
                log.useLines { lines ->
                    lines.filter { it.isNotBlank() }.forEach { line ->
                        val frame = runCatching {
                            val value = JSONObject(line)
                            val time = value.opt("timestampMs")
                            require(time is Number && time.toDouble().isFinite() && time.toDouble() >= 0 &&
                                time.toDouble() == time.toLong().toDouble())
                            require(session.frames < session.maxFrames)
                            value
                        }.getOrNull()
                        if (frame == null) {
                            session.unreadableFrameRecords++
                            session.cadence.breakSequence()
                            session.lastVisible = null
                            session.comparisonRun = null
                        } else {
                            session.accumulate(frame)
                            lastTimestamp = maxOf(lastTimestamp, frame.getLong("timestampMs"))
                        }
                    }
                }
            }
            // Uptime from a later process or reboot cannot measure this session's duration.
            session.stoppedAtMs = lastTimestamp
            session.writeError = "Recovered from retained logs; queue losses and image failures are unknown. " +
                "Unreadable frame records: ${session.unreadableFrameRecords}. Raw evidence is preserved."
            return session
        }
    }

}
