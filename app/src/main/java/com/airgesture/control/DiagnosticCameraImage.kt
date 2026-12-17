package com.airgesture.control

import android.graphics.Bitmap
import android.graphics.RectF
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/** Decode only a small image, respecting CameraX's RGBA plane padding. */
internal object DiagnosticCameraImage {
    // Bitmap.createBitmap copies its colors. Only staging arrays stay on the worker.
    // Bound retention to one 960px diagnostic tile and a packed 4K source row.
    private class Scratch {
        var colors = IntArray(0)
        var row = ByteArray(0)
    }
    private val scratch = ThreadLocal<Scratch>()

    fun decodeRgba(buffer: ByteBuffer, width: Int, height: Int, rowStride: Int,
        pixelStride: Int, rotation: Int, maxEdge: Int): Bitmap {
        require(width > 0 && height > 0 && maxEdge > 0 && pixelStride >= 4)
        require(rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270)
        // CameraX planes start at zero. Other readers may have advanced their cursor.
        val data = buffer.duplicate().apply { rewind() }
        require(rowStride.toLong() >= width.toLong() * pixelStride) { "Incomplete RGBA row" }
        require((height - 1L) * rowStride + (width - 1L) * pixelStride + 4 <= data.limit()) {
            "Incomplete RGBA camera plane"
        }
        val scale = min(1f, maxEdge.toFloat() / max(width, height))
        val w = max(1, (width * scale).toInt())
        val h = max(1, (height * scale).toInt())
        val outW = if (rotation % 180 == 0) w else h
        val outH = if (rotation % 180 == 0) h else w
        val staging = scratch.get() ?: Scratch().also { scratch.set(it) }
        val size = Math.multiplyExact(outW, outH)
        val pixels = if (staging.colors.size >= size) staging.colors else IntArray(size).also {
            if (size <= 960 * 960) staging.colors = it
        }
        // Hoisted bounds check: the largest sampled index was validated against the plane above.
        val limit = data.limit()
        val columnOffset = IntArray(w) { (it.toLong() * width / w).toInt() * pixelStride }
        require((((h - 1L) * height / h) * rowStride) + columnOffset[w - 1] + 3 < limit) {
            "Incomplete RGBA camera plane"
        }
        // One bulk direct-buffer transfer per sampled row. Per-channel direct reads
        // can cross the native boundary hundreds of thousands of times on Android,
        // blocking the next inference whenever the live mirror is visible.
        val rowBytes = columnOffset[w - 1] + 4
        val rowPixels = if (staging.row.size >= rowBytes) staging.row else ByteArray(rowBytes).also {
            if (rowBytes <= 4096 * 4) staging.row = it
        }
        // Rotate and mirror by walking a signed output stride per source row.
        val step = when (rotation) { 0 -> -1; 90 -> h; 180 -> 1; else -> -h }
        for (y in 0 until h) {
            val rowBase = (y.toLong() * height / h).toInt() * rowStride
            data.position(rowBase)
            data.get(rowPixels, 0, rowBytes)
            var dest = when (rotation) {
                0 -> (y + 1) * w - 1
                90 -> y
                180 -> (h - 1 - y) * w
                else -> size - 1 - y
            }
            for (x in 0 until w) {
                val index = columnOffset[x]
                val color = ((rowPixels[index + 3].toInt() and 255) shl 24) or
                    ((rowPixels[index].toInt() and 255) shl 16) or
                    ((rowPixels[index + 1].toInt() and 255) shl 8) or
                    (rowPixels[index + 2].toInt() and 255)
                pixels[dest] = color
                dest += step
            }
        }
        return Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
    }
}

internal object MirrorGeometry {
    fun calibrationRect(image: RectF, profile: PointerCalibrationProfile?): RectF {
        // The default mapper uses a 2% inset; profile.DEFAULT is a different, opt-in mapping.
        val p = profile?.takeIf { it.isValid() }
        val left = p?.left ?: .02f
        val right = p?.right ?: .98f
        val mirrorLeft = if (p?.mirrorX == false) 1f - right else left
        val mirrorRight = if (p?.mirrorX == false) 1f - left else right
        return RectF(image.left + mirrorLeft * image.width(), image.top + (p?.top ?: .02f) * image.height(),
            image.left + mirrorRight * image.width(), image.top + (p?.bottom ?: .98f) * image.height())
    }
    fun windowRect(x: Int, y: Int, width: Int, height: Int, screenWidth: Int, screenHeight: Int): android.graphics.Rect {
        val w = width.coerceIn(1, screenWidth.coerceAtLeast(1))
        val h = height.coerceIn(1, screenHeight.coerceAtLeast(1))
        val left = x.coerceIn(0, (screenWidth - w).coerceAtLeast(0))
        val top = y.coerceIn(0, (screenHeight - h).coerceAtLeast(0))
        return android.graphics.Rect(left, top, left + w, top + h)
    }
    fun imageRect(width: Int, height: Int, imageWidth: Int, imageHeight: Int): RectF {
        if (width <= 0 || height <= 0 || imageWidth <= 0 || imageHeight <= 0) return RectF()
        val scale = min(width.toFloat() / imageWidth, height.toFloat() / imageHeight)
        val w = imageWidth * scale
        val h = imageHeight * scale
        return RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
    }
}
