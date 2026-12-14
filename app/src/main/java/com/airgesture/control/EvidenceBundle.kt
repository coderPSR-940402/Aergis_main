package com.airgesture.control

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object EvidenceBundle {
    fun finish(context: Context, dir: File, reason: String, drops: Int?): Boolean {
        val metadata = runCatching { JSONObject(File(dir, "config.json").readText()) }
            .getOrElse { JSONObject().put("schema", 1).put("configIncomplete", true) }
        val movie = File(dir, "camera.mkv")
        val log = File(dir, "timeline.jsonl")
        val findings = StringBuilder()
        var frames = 0
        var ingress = 0
        var analyzed = 0
        var noHand = 0
        var errors = 0
        var gaps = 0
        var stalls = 0
        var rejected = 0
        var duration = 0L
        var peakHeap = 0L
        var targetResponses = 0
        var lastResult = -1L
        var lastEmpty = false
        val dispatches = mutableMapOf<Long, Long>()
        val targets = mutableListOf<Long>()
        val analyzedIds = mutableSetOf<String>()
        val images = mutableMapOf<String, Long>()
        val callbackLatency = mutableListOf<Long>()
        var first = -1L
        var last = -1L
        var maxGap = 0L
        var uncertain = 0
        var minOffset = Long.MAX_VALUE
        var maxOffset = Long.MIN_VALUE
        val latency = mutableListOf<Long>()
        val requests = mutableMapOf<Long, Long>()
        val actionTimes = mutableListOf<Long>()
        val exposures = mutableMapOf<String, Long>()
        fun flag(ms: Long, detail: String) {
            if (findings.length < 32000) findings.appendLine("${ms}ms  $detail")
        }
        if (log.exists()) log.forEachLine { line ->
            val row = runCatching { JSONObject(line) }.getOrNull()
            if (row == null) { errors++; return@forEachLine }
            val t = row.optLong("ms")
            val id = row.optString("frameId")
            duration = maxOf(duration, t)
            when (row.optString("kind")) {
                "video" -> {
                    if (row.optLong("offset") + row.optLong("size") > movie.length()) {
                        errors++
                        flag(t, "incomplete video block")
                        return@forEachLine
                    }
                    if (first < 0) first = t
                    val gap = if (last >= 0) t - last else t
                    if (gap > 50) { gaps++; flag(t, "recording gap ${gap}ms") }
                    maxGap = maxOf(maxGap, gap)
                    last = t
                    images[id] = t
                    frames++
                }
                "ingress" -> {
                    ingress++
                    val sensor = row.optLong("sensorNs") / 1000000
                    if (row.optString("clock") == "arrival") {
                        uncertain++
                        if (sensor > 0) {
                            val offset = t - sensor
                            minOffset = minOf(minOffset, offset)
                            maxOffset = maxOf(maxOffset, offset)
                        }
                    } else exposures[id] = sensor - metadata.optLong("elapsedRealtimeOriginMs")
                }
                "analysis" -> analyzedIds.add(id)
                "platform_dispatch" -> if (row.optBoolean("accepted")) dispatches[row.optLong("requestId")] = t
                "hotspot_callback" -> if (row.optBoolean("visible")) exposures[id]?.let { callbackLatency.add(t - it) }
                "inference_end" -> {
                    if (lastResult >= 0 && t - lastResult > 500) {
                        stalls++
                        flag(t, "inference gap ${t - lastResult}ms")
                    }
                    lastResult = t
                    analyzed++
                    if (row.optInt("handsDetected") == 0) {
                        noHand++
                        if (!lastEmpty) flag(t, "no-hand interval begins")
                        lastEmpty = true
                    } else if (lastEmpty) {
                        flag(t, "landmarks resume")
                        lastEmpty = false
                    }
                }
                "analysis_end" -> if (row.has("fault")) { errors++; flag(t, row.optString("fault")) }
                "capture_failed" -> { errors++; flag(t, "camera copy failed") }
                "heartbeat" -> {
                    peakHeap = maxOf(peakHeap, row.optLong("heap"))
                    if (row.optLong("inferenceAgeMs") > 500 || row.optLong("videoAgeMs") > 300) {
                        stalls++
                        flag(t, "pipeline stall")
                    }
                }
                "decision" -> {
                    if (row.has("comparison")) exposures[id]?.let {
                        latency.add(t - it)
                        if (t - it > 100) flag(t, "late decision ${t - it}ms")
                    }
                    if (row.optString("gate").endsWith("rejected")) flag(t, row.optString("gate"))
                }
                "action_requested" -> {
                    requests[row.optLong("requestId")] = t
                    exposures[id]?.let { actionTimes.add(t - it) }
                    flag(t, "requested ${row.optString("action")} #${row.optLong("requestId")}")
                }
                "action_outcome" -> {
                    val result = row.optString("outcome")
                    if (result.contains("DENIED") || result.contains("REJECT") || result.contains("FAILED")) rejected++
                    flag(t, "#${row.optLong("requestId")} $result · effect unverified")
                    if (result != "SUBMITTED") requests.remove(row.optLong("requestId"))
                }
                "target" -> {
                    val phase = row.optString("phase")
                    if (phase == "DOWN") targets.add(t)
                    if (phase == "UP") targetResponses++
                    if (phase != "MOVE") flag(t, "target $phase · ${row.optString("ui")}")
                }
                "frame_skipped" -> flag(t, row.optString("reason"))
            }
        }
        requests.forEach { (id, t) -> flag(t, "#$id outcome unknown") }
        val unmatched = images.filterKeys { it !in analyzedIds }
        unmatched.values.take(20).forEach { flag(it, "no analysis trace for recorded frame") }
        dispatches.forEach { (id, t) ->
            val nearby = targets.any { it - t in -10..300 }
            flag(t, "#$id dispatched · " + if (nearby) "target down nearby (time only)" else "no target down observed within 300ms")
        }
        if (last >= 0 && duration - last > 50) {
            gaps++
            maxGap = maxOf(maxGap, duration - last)
            flag(last, "tail without footage ${duration - last}ms")
        }
        val fps = if (last > first) (frames - 1) * 1000.0 / (last - first) else 0.0
        fun p95(values: List<Long>) = values.sorted().getOrNull((values.size * 95 + 99) / 100 - 1)
        val partial = reason != "user" || drops != 0 || errors > 0 || frames != ingress || frames == 0 || gaps > 0 || stalls > 0 || fps < 29 || analyzed == 0 || uncertain > 0
        metadata.put("partial", partial).put("reason", reason).put("drops", drops ?: JSONObject.NULL)
            .put("frames", frames).put("ingress", ingress).put("results", analyzed).put("noHand", noHand)
            .put("fps", fps).put("maxGapMs", maxGap).put("gaps", gaps).put("errors", errors)
            .put("stalls", stalls).put("rejections", rejected).put("arrivalOnlyFrames", uncertain)
            .put("arrivalOffsetSpreadMs", if (maxOffset >= minOffset) maxOffset - minOffset else JSONObject.NULL)
            .put("exposureToPointerDecisionP95Ms", p95(latency) ?: JSONObject.NULL)
            .put("exposureToRequestP95Ms", p95(actionTimes) ?: JSONObject.NULL)
            .put("exposureToHotspotCallbackP95Ms", p95(callbackLatency) ?: JSONObject.NULL)
            .put("pointerSamples", latency.size).put("actionSamples", actionTimes.size)
            .put("hotspotSamples", callbackLatency.size).put("videoWithoutAnalysisTrace", unmatched.size)
            .put("durationMs", duration).put("peakJavaHeapBytes", peakHeap)
            .put("rawBytesPerMinute", if (duration > 0) (movie.length() + log.length()) * 60000 / duration else JSONObject.NULL)
            .put("videoBytes", movie.length())
        File(dir, "manifest.json").writeText(metadata.toString(2))
        File(dir, "report.txt").writeText("""
            Aergis build ${metadata.optString("build")} ${metadata.optString("sha")} · ${metadata.optString("model")}
            ${if (partial) "INCOMPLETE" else "Clean stop"} ($reason) · bindings and thresholds in manifest and decisions
            $frames video / $ingress ingress · ${"%.1f".format(fps)} fps · max gap $maxGap ms · drops $drops
            $analyzed results · $noHand no hand · $rejected denied/rejected/failed · $errors faults
            ${unmatched.size} frames without analysis trace · $targetResponses target releases · $stalls stall indicators
            Exposure to decision / applied hotspot / action request p95 ms  ${p95(latency) ?: "unknown"} / ${p95(callbackLatency) ?: "unknown"} / ${p95(actionTimes) ?: "unknown"}
            Mode ${metadata.optString("controlMode")} · ${metadata.optString("pointerAnchor")} · drag ${metadata.optString("drag")}
            Validation matrix
            Camera coverage  ${if (fps < 29 || gaps > 0 || frames != ingress) "FAIL" else if (partial) "INCONCLUSIVE" else "PASS"}
            Pipeline  ${if (stalls + errors > 0) "FAIL" else if (analyzed == 0 || partial) "INCONCLUSIVE" else "PASS"}
            Decision latency (100 ms)  ${p95(latency)?.let { if (it > 100) "FAIL" else "PASS" } ?: "INCONCLUSIVE"}
            Target response attribution  ${if (targets.isEmpty() && dispatches.isEmpty()) "NOT EXERCISED" else "INCONCLUSIVE"}
            Tap / hold / drag  INCONCLUSIVE · verify physical attempts in camera.mkv and responses in target events.
            Dispatch callbacks alone cannot establish UI response. External responses, unclear or out-of-frame motion remain unverified.
            Exact frame IDs. $uncertain arrival-only frames have unknown absolute exposure delay. See manifest for jitter.
            Extract ZIP, open replay.html and choose camera.mkv and timeline.jsonl together. Findings (first 32 KB)
        """.trimIndent() + "\n" + findings)
        context.assets.open("replay.html").use { input -> File(dir, "replay.html").outputStream().use { input.copyTo(it) } }
        val temp = File(dir, "bundle.tmp")
        ZipOutputStream(temp.outputStream().buffered()).use { zip ->
            for (name in listOf("manifest.json", "report.txt", "replay.html", "timeline.jsonl", "camera.mkv")) {
                val file = File(dir, name)
                if (!file.exists()) continue
                zip.setLevel(if (file == movie) 0 else 4)
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        check(temp.renameTo(File(dir, "bundle.zip")))
        return partial
    }
}
