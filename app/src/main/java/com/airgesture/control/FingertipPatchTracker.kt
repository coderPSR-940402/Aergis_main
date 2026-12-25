package com.airgesture.control

import kotlin.math.sqrt

/** Immutable fingertip appearance: motion-only fallback, no template drift or age expiry. */
internal class FingertipPatchTracker {
    data class Point(val x: Float, val y: Float)
    private val patch = FloatArray(81)
    private var referenceEnergy = 0f
    private var template: FloatArray? = null
    private var x = 0
    private var y = 0
    private var width = 0
    private var height = 0
    private var reportedX = Float.NaN
    private var reportedY = Float.NaN
    private var tipOffsetX = 0
    private var tipOffsetY = 0
    val hasReference: Boolean get() = template != null
    private val scores = FloatArray((2 * MAX_SEARCH_RADIUS + 1) * (2 * MAX_SEARCH_RADIUS + 1))
    private val searchPixels = FloatArray((2 * MAX_SEARCH_RADIUS + 17) * (2 * MAX_SEARCH_RADIUS + 17))

    /** Seed from model image coordinates before any rotation or screen mapping. */
    fun seedNormalized(w: Int, h: Int, nx: Float, ny: Float, luminance: (Int, Int) -> Float) {
        reset()
        if (nx !in 0f..1f || ny !in 0f..1f) return
        // The normalized image includes 1.0; pixel indices stop at size - 1.
        // Clamp only that endpoint after rejecting genuinely off-image input.
        seed(w, h, (nx * w).toInt().coerceAtMost(w - 1),
            (ny * h).toInt().coerceAtMost(h - 1), luminance)
    }

    fun seed(w: Int, h: Int, px: Int, py: Int, luminance: (Int, Int) -> Float) {
        reset()
        if (w < 17 || h < 17 || px !in 0 until w || py !in 0 until h) return
        // Keep the entire appearance patch in the image while retaining the exact
        // fingertip offset. Do not clamp the reported fingertip to the patch center.
        val cx = px.coerceIn(8, w - 9)
        val cy = py.coerceIn(8, h - 9)
        sample(cx, cy, luminance)
        referenceEnergy = patch.sumOf { (it * it).toDouble() }.toFloat()
        if (!referenceEnergy.isFinite() || referenceEnergy < 1000f) return
        tipOffsetX = px - cx; tipOffsetY = py - cy
        template = patch; x = cx; y = cy; width = w; height = h
    }
    fun track(w: Int, h: Int, luminance: (Int, Int) -> Float): Point? {
        val reference = template ?: return null
        if (w != width || h != height) { reset(); return null }
        var best = -1f; var bx = x; var by = y
        var count = 0
        // Keep the small-image contract while permitting normal fingertip travel
        // between slower inference results on the actual camera stream.
        val radius = maxOf(24, minOf(MAX_SEARCH_RADIUS, w / 10, h / 10))
        val minX = maxOf(8,x-radius); val maxX = minOf(w-9,x+radius)
        val minY = maxOf(8,y-radius); val maxY = minOf(h-9,y+radius)
        val tileWidth = maxX-minX+17
        var pixel = 0
        // Overlapping candidate patches share pixels. Read RGBA/luminance once per
        // tile pixel, rather than once for every sample of every candidate.
        for (py in minY-8..maxY+8) for (px in minX-8..maxX+8)
            searchPixels[pixel++] = luminance(px,py)
        // Sampling the template every second pixel does not make candidate motion
        // even-valued. Search every center, also when clipping changes edge parity.
        for (cy in minY..maxY)
            for (cx in minX..maxX) {
                var sum = 0f; var square = 0f; var dot = 0f; var i = 0
                for (dy in -8..8 step 2) for (dx in -8..8 step 2) {
                    val value = searchPixels[(cy-minY+dy+8)*tileWidth+cx-minX+dx+8]
                    sum += value; square += value*value; dot += reference[i++]*value
                }
                val denominator = sqrt(referenceEnergy * (square-sum*sum/81f).coerceAtLeast(0f))
                val score = if (denominator > 1f) dot / denominator else -1f
                scores[count++] = score
                if (score > best) { best = score; bx = cx; by = cy }
            }
        var second = -1f
        var index = 0
        for (cy in minY..maxY) {
            val dy = cy - by
            for (cx in minX..maxX) {
                val dx = cx - bx
                if (dx * dx + dy * dy >= 64) second = maxOf(second, scores[index])
                index++
            }
        }
        if (best < .92f || best - second < .08f) { reset(); return null }
        val tipX = bx + tipOffsetX
        val tipY = by + tipOffsetY
        if (tipX !in 0 until w || tipY !in 0 until h) { reset(); return null }
        // Keep the integer search center so interpolation cannot accumulate drift.
        x = bx; y = by
        if (best < EXACT_MATCH && bx > minX && bx < maxX && by > minY && by < maxY) {
            val stride = maxX - minX + 1
            val peak = (by - minY) * stride + bx - minX
            val dx = peakOffset(scores[peak - 1], best, scores[peak + 1])
            val dy = peakOffset(scores[peak - stride], best, scores[peak + stride])
            val refinedX = tipX + dx
            val refinedY = tipY + dy
            if (refinedX in 0f..(w - 1).toFloat() && refinedY in 0f..(h - 1).toFloat()) {
                // Reference the last reported position so sustained fine motion accumulates.
                val moveX = refinedX - reportedX
                val moveY = refinedY - reportedY
                if (moveX * moveX + moveY * moveY <= HOLD_RADIUS_PX * HOLD_RADIUS_PX)
                    return Point(reportedX / w, reportedY / h)
                reportedX = refinedX
                reportedY = refinedY
                return Point(refinedX / w, refinedY / h)
            }
        }
        reportedX = tipX.toFloat()
        reportedY = tipY.toFloat()
        return Point(reportedX / w, reportedY / h)
    }

    /** Vertex of the parabola through three adjacent normalized correlation scores. */
    private fun peakOffset(left: Float, center: Float, right: Float): Float {
        // -1 is the undefined-correlation sentinel for a flat neighboring patch.
        if (left <= -1f || right <= -1f || left >= center || right >= center) return Float.NaN
        val curvature = (center - left) + (center - right)
        if (curvature < MIN_CURVATURE) return Float.NaN
        val offset = (right - left) / (2f * curvature)
        return if (offset in -0.5f..0.5f) offset else Float.NaN
    }

    private fun sample(x: Int, y: Int, lum: (Int, Int) -> Float) {
        var i = 0
        for (dy in -8..8 step 2) for (dx in -8..8 step 2) patch[i++] = lum(x + dx, y + dy)
        val mean = patch.average().toFloat()
        for (j in patch.indices) patch[j] -= mean
    }
    fun reset() {
        template = null
        reportedX = Float.NaN
        reportedY = Float.NaN
    }

    private companion object {
        const val MAX_SEARCH_RADIUS = 64
        // Interpolating an effectively perfect integer match amplifies noise at rest.
        const val EXACT_MATCH = .995f
        const val HOLD_RADIUS_PX = .08f
        const val MIN_CURVATURE = .001f
    }
}
