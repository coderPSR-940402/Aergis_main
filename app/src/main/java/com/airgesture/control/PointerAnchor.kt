package com.airgesture.control

import com.airgesture.control.filtering.KinematicValidator.Companion.INDEX_TIP
import com.airgesture.control.filtering.KinematicValidator.Companion.MIDDLE_MCP
import com.airgesture.control.filtering.Point3D

/** Cursor position is independent of the fingertip contacts that authorize actions. */
enum class PointerAnchor {
    INDEX_FINGERTIP, PALM;

    internal fun position(landmarks: List<Point3D>): Point3D? = when (this) {
        INDEX_FINGERTIP -> landmarks.getOrNull(INDEX_TIP)
        PALM -> landmarks.getOrNull(MIDDLE_MCP)?.takeIf {
            it.x in 0f..1f && it.y in 0f..1f && it.z.isFinite()
        }
    }
}
