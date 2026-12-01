package com.airgesture.control

import com.airgesture.control.filtering.Point3D

/** Cursor position is independent of the fingertip contacts that authorize actions. */
enum class PointerAnchor {
    INDEX_FINGERTIP, PALM;

    internal fun position(landmarks: List<Point3D>): Point3D? {
        if (this == INDEX_FINGERTIP) return landmarks.getOrNull(8)
        val wrist = landmarks.getOrNull(0)?.takeIf(::visible) ?: return null
        val index = landmarks.getOrNull(5)?.takeIf(::visible) ?: return null
        val middle = landmarks.getOrNull(9)?.takeIf(::visible) ?: return null
        val ring = landmarks.getOrNull(13)?.takeIf(::visible) ?: return null
        val pinky = landmarks.getOrNull(17)?.takeIf(::visible) ?: return null
        // Midpoint between the wrist and the center of the four knuckles.
        return Point3D(
            wrist.x * .5f + (index.x + middle.x + ring.x + pinky.x) * .125f,
            wrist.y * .5f + (index.y + middle.y + ring.y + pinky.y) * .125f,
            wrist.z * .5f + (index.z + middle.z + ring.z + pinky.z) * .125f
        )
    }

    private fun visible(point: Point3D): Boolean =
        point.x in 0f..1f && point.y in 0f..1f && point.z.isFinite()
}
