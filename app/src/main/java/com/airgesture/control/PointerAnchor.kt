package com.airgesture.control

import com.airgesture.control.filtering.KinematicValidator.Companion.INDEX_TIP
import com.airgesture.control.filtering.KinematicValidator.Companion.MIDDLE_MCP
import com.airgesture.control.filtering.KinematicValidator.Companion.THUMB_TIP
import com.airgesture.control.filtering.Point3D

/** Cursor position is independent of the fingertip contacts that authorize actions. */
enum class PointerAnchor {
    INDEX_FINGERTIP, PALM, PALM_CENTER;

    internal val contactTip: Int get() = if (this == PALM_CENTER) INDEX_TIP else THUMB_TIP

    // Adjacent fingertips have distinct centers at contact. Map a 0.23-palm
    // approach to the detector's 0.18 threshold without relaxing its depth veto.
    internal fun contactSignal(projected: Float): Float =
        if (this == PALM_CENTER) projected * (0.18f / 0.23f) else projected

    // Halfway from the wrist to the centroid of the four MCP joints.
    // Never substitute a fingertip or switch weights when a joint disappears.
    private fun center(points: List<Point3D>): Point3D? {
        fun joint(i: Int) = points.getOrNull(i)?.takeIf {
            it.x in 0f..1f && it.y in 0f..1f && it.z.isFinite()
        }
        val wrist = joint(0) ?: return null
        val index = joint(5) ?: return null
        val middle = joint(9) ?: return null
        val ring = joint(13) ?: return null
        val little = joint(17) ?: return null
        return Point3D(
            wrist.x * .5f + (index.x + middle.x + ring.x + little.x) * .125f,
            wrist.y * .5f + (index.y + middle.y + ring.y + little.y) * .125f,
            wrist.z * .5f + (index.z + middle.z + ring.z + little.z) * .125f
        )
    }

    internal fun position(landmarks: List<Point3D>): Point3D? = when (this) {
        PALM_CENTER -> center(landmarks)
        INDEX_FINGERTIP -> landmarks.getOrNull(INDEX_TIP)
        PALM -> landmarks.getOrNull(MIDDLE_MCP)?.takeIf {
            it.x in 0f..1f && it.y in 0f..1f && it.z.isFinite()
        }
    }
}
