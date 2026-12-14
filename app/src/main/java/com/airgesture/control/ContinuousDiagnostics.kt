package com.airgesture.control

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal object ContinuousDiagnostics {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile var foreground = false
    private val source = ThreadLocal<String>()
    @Volatile private var current: Run? = null
    @Volatile var message = ""
        private set
    @Volatile var sessions: List<File> = emptyList()
        private set
    @Volatile var saved: File? = null
        private set
    @Volatile var busy = false
        private set
    val ready get() = current?.ready == true && active
    val traceId get() = if (active) source.get() else null
    val active get() = current?.reason == ""
    val elapsed get() = current?.let { now() - it.start } ?: 0L
    private fun now() = SystemClock.elapsedRealtime()
    private fun root(context: Context) = File(context.filesDir, "continuous")
    fun frameId(frame: CapturedCameraFrame) = "${frame.timestampNs}/${frame.receivedElapsedMs}"

    @Synchronized fun start(context: Context) {
        if (busy || active) return
        if (!foreground) {
            message = "Open Aergis first"
            return
        }
        if (!AirRuntime.cameraReady || !TestingTools.state.value.mirror) {
            message = "Camera unavailable"
            return
        }
        val app = context.applicationContext
        val run = Run(File(root(app), UUID.randomUUID().toString()), now())
        busy = true
        message = "Checking camera and storage"
        current = run
        worker.execute {
            try {
                run.record(app)
                message = "Saving…"
                if (run.dir.exists()) {
                    val partial = EvidenceBundle.finish(app, run.dir, run.reason, run.drops.get())
                    remember(run.dir)
                    message = if (!partial && !run.degraded) "Saved locally" else "Incomplete · ${run.reason}"
                } else message = run.reason
            } catch (e: Exception) {
                message = "Incomplete · ${e.javaClass.simpleName} · retry on reopen"
            } finally {
                current = null
                busy = false
            }
        }
    }

    private fun remember(dir: File) {
        sessions = listOf(dir) + sessions.filterNot { it == dir }
        saved = dir
    }

    fun select(dir: File) {
        if (!busy && dir in sessions) {
            saved = dir
            message = "Saved · ${dir.name.take(8)}"
        }
    }

    fun recover(context: Context) {
        val app = context.applicationContext
        worker.execute {
            root(app).listFiles()?.filter { it.isDirectory }?.sortedBy { it.lastModified() }?.forEach { dir ->
                runCatching {
                    if (!File(dir, "bundle.zip").exists()) {
                        EvidenceBundle.finish(app, dir, "interrupted", null)
                        message = "Recovered · incomplete"
                    }
                    remember(dir)
                }.onFailure { message = "Recovery incomplete · check storage" }
            }
        }
    }

    fun stop(reason: String) { current?.stop(reason) }

    fun capture(frame: CapturedCameraFrame, realtime: Boolean) {
        val run = current ?: return
        if (run.reason.isNotEmpty()) return
        runCatching { run.capture(frame, realtime) }.onFailure { run.stop("camera copy error") }
    }

    fun begin(frame: CapturedCameraFrame) {
        if (!active) return
        source.set(frameId(frame))
        event("analysis", JSONObject().put("queueMs", now() - frame.receivedElapsedMs))
    }

    fun end() { source.remove() }

    inline fun infer(block: () -> com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult):
        com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult {
        if (!active) return block()
        event("inference_start")
        val start = SystemClock.uptimeMillis()
        return block().also { result ->
            event("inference_end", JSONObject().put("handsDetected", result.landmarks().size)
                .put("durationMs", SystemClock.uptimeMillis() - start))
        }
    }

    fun decision(encode: () -> JSONObject) {
        val run = current ?: return
        if (run.reason.isEmpty()) run.offer(Entry("decision", now() - run.start, traceId, JSONObject(), encode = encode))
    }

    fun event(kind: String, data: JSONObject = JSONObject(), id: String? = traceId) {
        val run = current ?: return
        if (run.reason.isEmpty()) run.offer(Entry(kind, now() - run.start, id, data))
    }

    private class Entry(val kind: String, val ms: Long, val id: String?, val data: JSONObject,
        val pixels: RgbaFrameData? = null, val lease: FrameBufferPool.Lease? = null, val encode: (() -> JSONObject)? = null)

    internal fun limitReason(bytes: Long, free: Long, duration: Long): String? = when {
        duration >= 600000 -> "time limit"
        bytes >= 256L * 1024 * 1024 -> "size limit"
        free < bytes + 48L * 1024 * 1024 -> "low storage"
        else -> null
    }

    private class Run(val dir: File, val start: Long) {
        val drops = AtomicInteger()
        @Volatile var ready = false
        @Volatile var degraded = false
        @Volatile var reason = ""
        private var stoppedAt = 0L
        private var windowStart = start
        private var windowFrames = 0
        private val queue = ArrayBlockingQueue<Entry>(512)
        private val pool = FrameBufferPool()
        private var previous = -1L
        private var rotation = -1
        private var lastSensor = -1L
        @Volatile private var lastImage = start
        @Volatile private var lastInference = start

        @Synchronized fun stop(why: String) {
            if (reason.isEmpty()) {
                stoppedAt = now() - start
                reason = why
            }
        }

        private fun warn(detail: String) {
            degraded = true
            message = "Incomplete · $detail"
        }

        fun offer(entry: Entry) {
            if (entry.kind == "inference_end") lastInference = start + entry.ms
            if (!queue.offer(entry)) {
                entry.lease?.close()
                drops.incrementAndGet()
                warn("queue overflow")
            }
        }

        fun capture(frame: CapturedCameraFrame, realtime: Boolean) {
            val at = frame.receivedElapsedMs
            val sensor = frame.timestampNs
            val pts = if (realtime && sensor > 0) sensor / 1000000 else at
            val id = frameId(frame)
            if (pts < start) return
            if (pts > at + 1) return stop("invalid sensor clock")
            val info = JSONObject().put("sensorNs", sensor.toString()).put("receivedMs", at - start)
                .put("clock", if (!realtime || sensor <= 0) "arrival" else "sensorRealtime")
            if (lastSensor > 0 && sensor > 0) info.put("sensorGapMs", (sensor - lastSensor) / 1e6)
            lastSensor = sensor
            offer(Entry("ingress", at - start, id, info))
            if (rotation >= 0 && rotation != frame.rotationDegrees) return stop("rotation")
            rotation = frame.rotationDegrees
            if (pts <= previous) {
                drops.incrementAndGet()
                warn("unmatched timestamp")
                return
            }
            if ((if (previous >= 0) pts - previous else pts - start) > 50) warn("camera gap")
            previous = pts
            if (!realtime || sensor <= 0) warn("arrival clock")
            windowFrames++
            if (at - windowStart >= 1000) {
                if (windowFrames * 1000L < 29 * (at - windowStart)) warn("below 29 fps")
                windowStart = at
                windowFrames = 0
            }
            val rgba = frame.data
            require(rgba.buffer.remaining() <= 8 * 1024 * 1024)
            val lease = pool.acquire(rgba.buffer.remaining())
            if (lease == null) {
                drops.incrementAndGet()
                warn("video overflow")
                return
            }
            lease.buffer.put(rgba.buffer.duplicate()).flip()
            offer(Entry("video", pts - start, id, JSONObject(), rgba.copy(buffer = lease.buffer), lease))
        }

        fun record(context: Context) {
            if (context.filesDir.usableSpace < 96L * 1024 * 1024) return stop("Low storage")
            if (!dir.mkdirs()) return stop("Storage unavailable")
            val mappings = ActionMappingStore(context)
            val bindings = JSONObject()
            RegisteredGesture.entries.forEach {
                bindings.put(it.name, JSONObject().put("action", mappings.mapping(it).name)
                    .put("tuning", mappings.tuning(it).toString()))
            }
            val state = AirRuntime.state.value
            val metadata = JSONObject().put("controlMode", state.controlMode.name)
                .put("pointerEnabled", state.pointerEnabled).put("pointerAnchor", state.pointerAnchor.name)
                .put("pointerClickingEnabled", state.pointerClickingEnabled).put("gesturesEnabled", state.gesturesEnabled)
                .put("handPreference", state.handPreference.name).put("filter", TestingTools.state.value.filterMode.name)
                .put("uptimeAtConfigMs", SystemClock.uptimeMillis()).put("configElapsedMs", now() - start)
                .put("motion", JSONObject().apply {
                    ArmedMotionDirection.entries.forEach { put(it.name, mappings.motionMapping(it).name) }
                })
                .put("schema", 1).put("elapsedRealtimeOriginMs", start)
                .put("version", BuildConfig.VERSION_NAME).put("build", BuildConfig.VERSION_CODE)
                .put("sha", BuildConfig.SOURCE_COMMIT).put("model", Build.MODEL).put("sdk", Build.VERSION.SDK_INT)
                .put("bindings", bindings).put("drag", mappings.pointerDraggingEnabled())
                .put("time", "ms since elapsedRealtimeOriginMs. PTS = sensorRealtime floored to ms or analyzer arrival. Exact ID = sensorNs/arrivalElapsedMs. Unknown sensor offset excluded.")
                .put("image", "upright mirrored MJPEG, full frame")
                .put("wallStartMs", System.currentTimeMillis() - (now() - start))
                .put("correlation", "frameId exact; requestId exact where supplied; target and touch time only")
            File(dir, "config.json").writeText(metadata.toString())
            val video = File(dir, "camera.mkv")
            val log = File(dir, "timeline.jsonl")
            val power = context.getSystemService(PowerManager::class.java)
            val lock = context.getSystemService(KeyguardManager::class.java)
            var next = start
            var movie: EvidenceMovie? = null
            var bitmap: Bitmap? = null
            var surface: Canvas? = null
            var rotated: Bitmap? = null
            val matrix = Matrix()
            val jpeg = ByteArrayOutputStream()
            try {
                video.outputStream().buffered().use { out ->
                    log.bufferedWriter().use { timeline ->
                        offer(Entry("start", 0, null, JSONObject().put("freeBytes", dir.usableSpace)))
                        ready = true
                        while (reason.isEmpty() || queue.isNotEmpty()) {
                            val t = now()
                            if (t >= next && reason.isEmpty()) {
                                next = t + 250
                                out.flush()
                                timeline.flush()
                                val bytes = video.length() + log.length()
                                val limit = limitReason(bytes, dir.usableSpace, t - start)
                                when {
                                    !power.isInteractive || lock.isKeyguardLocked -> stop("screen locked")
                                    !TestingTools.state.value.mirror -> stop("mirror closed")
                                    !AirRuntime.cameraReady || t - lastImage > 1500 -> stop("camera unavailable")
                                    limit != null -> stop(limit)
                                    t - lastImage > 300 -> warn("video stalled")
                                    t - lastInference > 500 -> warn("inference stalled")
                                }
                                offer(Entry("heartbeat", t - start, null, JSONObject().put("drops", drops.get())
                                    .put("videoAgeMs", t - lastImage).put("inferenceAgeMs", t - lastInference)
                                    .put("bytes", bytes).put("heap", Runtime.getRuntime().run { totalMemory() - freeMemory() })))
                            }
                            val entry = queue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                            val data = entry.encode?.invoke() ?: entry.data
                            entry.pixels?.let { p ->
                                try {
                                    val raw = bitmap ?: Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).also { bitmap = it }
                                    require(raw.width == p.width && raw.height == p.height)
                                    raw.copyPixelsFromBuffer(p.buffer)
                                    val upright = rotated ?: run {
                                        val swap = p.rotationDegrees % 180 != 0
                                        val w = if (swap) p.height else p.width
                                        val h = if (swap) p.width else p.height
                                        matrix.setTranslate(-p.width / 2f, -p.height / 2f)
                                        matrix.postRotate(p.rotationDegrees.toFloat())
                                        matrix.postScale(-1f, 1f)
                                        matrix.postTranslate(w / 2f, h / 2f)
                                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                                            rotated = it
                                            surface = Canvas(it)
                                        }
                                    }
                                    surface!!.drawBitmap(raw, matrix, null)
                                    jpeg.reset()
                                    check(upright.compress(Bitmap.CompressFormat.JPEG, 85, jpeg))
                                    val mux = movie ?: EvidenceMovie(out, upright.width, upright.height).also { movie = it }
                                    data.put("offset", mux.append(entry.ms, jpeg.toByteArray())).put("size", jpeg.size())
                                    lastImage = start + entry.ms
                                    if (!degraded) message = "Recording locally"
                                } finally { entry.lease?.close() }
                            }
                            timeline.appendLine(data.put("kind", entry.kind).put("ms", entry.ms).put("frameId", entry.id).toString())
                        }
                        timeline.appendLine(JSONObject().put("kind", "stop").put("ms", stoppedAt).put("reason", reason).toString())
                    }
                }
            } catch (e: Exception) {
                reason = "writer error ${e.javaClass.simpleName}"
            } finally {
                rotated?.recycle()
                bitmap?.recycle()
                if (movie == null) reason = "No footage · $reason"
            }
        }
    }
}
