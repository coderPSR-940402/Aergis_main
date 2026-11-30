package com.airgesture.control.gaze

import com.airgesture.control.filtering.Point3D
import kotlin.math.abs
import kotlin.math.hypot

/** Image-space quality checks for a single upright face, before personalization. */
internal object GazeFaceGeometry {
    private enum class EyeIssue { UNAVAILABLE, CLOSED }
    private data class Eye(val x: Double, val y: Double, val span: Double)
    private data class EyeCheck(val eye: Eye? = null, val issue: EyeIssue? = null)

    fun observe(points: List<Point3D>?, aspectRatio: Float, capturedAt: Long): GazeLab.Observation {
        fun reject(message: String) = GazeLab.Observation(null, capturedAt, message)
        if (points == null || points.size < 478 || !aspectRatio.isFinite() || aspectRatio <= 0f)
            return reject("Keep your face in view and use even lighting.")
        val horizontal = maxOf(1f, aspectRatio).toDouble()
        val vertical = maxOf(1f, 1f / aspectRatio).toDouble()
        val needed = listOf(1, 10, 33, 133, 145, 152, 159, 263, 362, 374, 386, 468, 473)
        if (needed.any { index ->
                val point = points[index]
                !point.x.isFinite() || !point.y.isFinite() || point.x !in 0f..1f || point.y !in 0f..1f
            }) return reject("Keep your whole face in view.")
        val first = points[33]
        val last = points[263]
        val nose = points[1]
        val dx = (last.x - first.x) * horizontal
        val dy = (last.y - first.y) * vertical
        val scale = hypot(dx, dy)
        if (scale !in .14..1.0) return reject("Move to a comfortable distance with your whole face in view.")
        val yaw = ((nose.x - first.x) * horizontal * dx + (nose.y - first.y) * vertical * dy) /
            (scale * scale) - .5
        val roll = dy / scale
        val forehead = points[10]
        val chin = points[152]
        val faceX = (chin.x - forehead.x) * horizontal
        val faceY = (chin.y - forehead.y) * vertical
        val faceSpan = hypot(faceX, faceY)
        if (faceSpan < .14) return reject("Keep your forehead and chin in view.")
        val pitch = ((nose.x - forehead.x) * horizontal * faceX + (nose.y - forehead.y) * vertical * faceY) /
            (faceSpan * faceSpan)
        if (abs(yaw) > .22 || abs(roll) > .24 || pitch !in 0.28..0.79)
            return reject("Face the camera and keep your head level.")
        val left = eye(points, horizontal, vertical, 33, 133, 468, 159, 145)
        val right = eye(points, horizontal, vertical, 362, 263, 473, 386, 374)
        if (left.issue == EyeIssue.CLOSED || right.issue == EyeIssue.CLOSED)
            return reject("Keep both eyes open and look steadily at the target.")
        val a = left.eye ?: return reject("Keep both eyes visible and reduce glare.")
        val b = right.eye ?: return reject("Keep both eyes visible and reduce glare.")
        if (minOf(a.span, b.span) / maxOf(a.span, b.span) < .5 || abs(a.x - b.x) > .23 || abs(a.y - b.y) > .14)
            return reject("Both eyes need a clear view. Face the camera and reduce glare.")
        val features = doubleArrayOf((a.x + b.x) / 2, (a.y + b.y) / 2, nose.x.toDouble(), nose.y.toDouble())
        return GazeLab.Observation(features, capturedAt, "Eyes detected", GazeCalibration.Posture(scale, yaw, pitch, roll))
    }

    private fun eye(points: List<Point3D>, horizontal: Double, vertical: Double,
        cornerA: Int, cornerB: Int, iris: Int, top: Int, bottom: Int): EyeCheck {
        val p = points[cornerA]
        val q = points[cornerB]
        val dx = (q.x - p.x) * horizontal
        val dy = (q.y - p.y) * vertical
        val span = hypot(dx, dy)
        if (span < .025) return EyeCheck(issue = EyeIssue.UNAVAILABLE)
        val open = hypot((points[top].x - points[bottom].x) * horizontal,
            (points[top].y - points[bottom].y) * vertical) / span
        if (open < .10) return EyeCheck(issue = EyeIssue.CLOSED)
        val ex = (points[iris].x - p.x) * horizontal
        val ey = (points[iris].y - p.y) * vertical
        val x = (ex * dx + ey * dy) / (span * span)
        val y = (-ex * dy + ey * dx) / (span * span)
        if (open > .8 || x !in -.1..1.1 || abs(y) > .35) return EyeCheck(issue = EyeIssue.UNAVAILABLE)
        return EyeCheck(Eye(x, y, span))
    }
}
