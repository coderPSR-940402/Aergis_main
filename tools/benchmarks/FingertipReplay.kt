package com.airgesture.control

import java.util.Locale
import java.util.Random
import kotlin.math.*

/** Standalone paired JVM replay. Run tools/benchmarks/run_fingertip.sh from the repo. */
private data class Frame(val x: Double, val y: Double, val pixels: FloatArray, val visible: Boolean, val reseed: Boolean)
private data class Scene(val name: String, val w: Int, val h: Int, val frames: List<Frame>)
private data class Wave(val x: Double, val y: Double, val phase: Double)

private fun scene(name: String, seed: Long): Scene {
    val w = if (name == "camera-size") 640 else 128
    val h = if (name == "camera-size") 480 else 96
    val random = Random(seed)
    val waves = List(16) { Wave(random.nextDouble() * 1.7 - .85, random.nextDouble() * 1.7 - .85,
        random.nextDouble() * 2 * PI) }
    val background = FloatArray(w * h) { (42 + random.nextInt(24)).toFloat() }
    val count = if (name == "camera-size") 12 else 36
    val frames = List(count) { i ->
        val cx = w / 2.0
        val cy = h / 2.0
        val x = when (name) {
            "exact-hold", "stationary" -> cx
            "fractional-hold" -> cx + if (i > 0) .48 else 0.0
            "fine-aim" -> cx + .025 * i
            "edge" -> if (seed % 2L == 0L) .0 + i * .21 else w - 1.0 - i * .21
            "reversals" -> cx + 10.7 * sin(i * 1.2)
            "occlusion" -> cx + if (i >= 19) 8.0 + .21 * (i - 19) else .21 * i
            else -> cx + .24 * i
        }
        val y = when (name) {
            "exact-hold", "stationary" -> cy
            "fractional-hold" -> cy + if (i > 0) .31 else 0.0
            "reversals" -> cy - 5.1 * sin(i * 1.2)
            "fine-aim" -> cy - .014 * i
            "edge" -> cy - i * .13
            "occlusion" -> cy
            else -> cy - .17 * i
        }
        val visible = name != "occlusion" || i !in 13..18
        val pixels = background.copyOf()
        if (visible) {
            // A textured tip with attenuated rim. Partial visibility removes the separate
            // peripheral "hand" as the sequence progresses; the reference tip stays present.
            if (name == "partial-hand" && i < 12) {
                for (py in y.toInt() + 15 until min(h, y.toInt() + 30))
                    for (px in max(0, x.toInt() - 10)..min(w - 1, x.toInt() + 10))
                        pixels[py * w + px] = 153f
            }
            for (py in max(0, floor(y - 18).toInt())..min(h - 1, ceil(y + 18).toInt())) {
                for (px in max(0, floor(x - 18).toInt())..min(w - 1, ceil(x + 18).toInt())) {
                    val dx = px - x
                    val dy = py - y
                    val mix = ((18 - hypot(dx, dy)) / 4).coerceIn(0.0, 1.0)
                    val texture = 130 + 12 * waves.sumOf { sin(it.x * dx + it.y * dy + it.phase) }
                    val k = py * w + px
                    val noise = if (mix > 0 && name != "exact-hold") (random.nextDouble() - .5) * 4 else 0.0
                    pixels[k] = ((1 - mix) * pixels[k] + mix * texture + noise).roundToInt().coerceIn(0, 255).toFloat()
                }
            }
        }
        Frame(x, y, pixels, visible, i == 0 || name == "occlusion" && i == 19)
    }
    return Scene(name, w, h, frames)
}

private class Metrics {
    val error = mutableListOf<Double>()
    val latency = mutableListOf<Double>()
    val jitter = mutableListOf<Double>()
    val reacquisition = mutableListOf<Double>()
    val reacquisitionResidual = mutableListOf<Double>()
    var visible = 0
    var missing = 0
    var occluded = 0
    var falseMatches = 0
}

private fun replay(scene: Scene, candidate: Boolean, metrics: Metrics, recordAccuracy: Boolean) {
    val old = if (!candidate) BaselinePatchTracker() else null
    val new = if (candidate) FingertipPatchTracker() else null
    var lastX = Double.NaN
    var lastY = Double.NaN
    var truthX = Double.NaN
    var truthY = Double.NaN
    for ((i, frame) in scene.frames.withIndex()) {
        val luma: (Int, Int) -> Float = { x, y -> frame.pixels[y * scene.w + x] }
        if (frame.reseed) {
            old?.seed(scene.w, scene.h, frame.x.roundToInt(), frame.y.roundToInt(), luma)
            new?.seed(scene.w, scene.h, frame.x.roundToInt(), frame.y.roundToInt(), luma)
        }
        // Time only the actual tracker. Exclude creation, rendering, seeding, and reference-less polls.
        val searching = old?.hasReference ?: new!!.hasReference
        val start = System.nanoTime()
        val baseline = old?.track(scene.w, scene.h, luma)
        val refined = new?.track(scene.w, scene.h, luma)
        val elapsed = System.nanoTime() - start
        if (searching) metrics.latency += elapsed / 1000.0
        if (!recordAccuracy) continue
        if (frame.visible) metrics.visible++ else metrics.occluded++
        val x = (baseline?.x ?: refined?.x)?.toDouble()?.times(scene.w)
        val y = (baseline?.y ?: refined?.y)?.toDouble()?.times(scene.h)
        if (x == null || y == null) {
            if (frame.visible) metrics.missing++
            continue
        }
        val error = hypot(frame.x - x, frame.y - y)
        if (!frame.visible || error > 2) metrics.falseMatches++
        if (!frame.visible) continue
        metrics.error += error
        if (i > 1 && scene.name in setOf("exact-hold", "stationary", "fractional-hold") && lastX.isFinite())
            metrics.jitter += hypot(x - lastX, y - lastY)
        if (i > 0 && frame.reseed && lastX.isFinite()) {
            metrics.reacquisition += hypot(x - lastX, y - lastY)
            metrics.reacquisitionResidual += hypot((x - lastX) - (frame.x - truthX), (y - lastY) - (frame.y - truthY))
        }
        lastX = x; lastY = y; truthX = frame.x; truthY = frame.y
    }
}

private fun Double.format() = if (isFinite()) String.format(Locale.ROOT, "%.4f", this) else "-"
private fun List<Double>.p95() = if (isEmpty()) Double.NaN else sorted()[ceil(size * .95).toInt() - 1]
private fun emit(name: String, candidate: Boolean, m: Metrics) {
    val jitter = if (m.jitter.isEmpty()) Double.NaN else sqrt(m.jitter.sumOf { it * it } / m.jitter.size)
    println(listOf(name, if (candidate) "refined" else "integer", m.visible, m.occluded, m.missing, m.falseMatches,
        jitter.format(), m.error.average().format(), m.error.p95().format(), m.reacquisition.average().format(),
        m.reacquisitionResidual.average().format(), m.latency.size, m.latency.average().format(), m.latency.p95().format()).joinToString(","))
}

fun main() {
    val names = listOf("exact-hold", "stationary", "fractional-hold", "slow-aim", "fine-aim", "reversals", "edge", "partial-hand", "occlusion", "camera-size")
    val total = listOf(Metrics(), Metrics())
    // Warm both compiled implementations before any measured passes.
    val warm = scene("slow-aim", 19)
    repeat(20) { replay(warm, it % 2 == 1, Metrics(), false) }
    println("scenario,tracker,visible,occluded,dropouts,false_matches,jitter_rms_step_px,mean_err_px,p95_err_px,reacq_jump_px,reacq_residual_px,timed_calls,mean_us,p95_us")
    for (name in names) {
        val metrics = listOf(Metrics(), Metrics())
        for (seed in 1L..6L) {
            val scene = scene(name, seed)
            repeat(6) { pass ->
                // Alternate traversal order to balance JIT, GC and system drift.
                for (slot in 0..1) {
                    val index = ((seed + pass + slot) % 2).toInt()
                    replay(scene, index == 1, metrics[index], pass == 0)
                }
            }
        }
        for (i in 0..1) {
            val m = metrics[i]
            val t = total[i]
            t.visible += m.visible; t.occluded += m.occluded; t.missing += m.missing; t.falseMatches += m.falseMatches
            t.error += m.error; t.latency += m.latency; t.jitter += m.jitter
            t.reacquisition += m.reacquisition; t.reacquisitionResidual += m.reacquisitionResidual
            emit(name, i == 1, m)
        }
    }
    for (i in 0..1) emit("all", i == 1, total[i])
}
