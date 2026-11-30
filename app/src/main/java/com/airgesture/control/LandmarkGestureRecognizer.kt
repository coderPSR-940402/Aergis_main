package com.airgesture.control

import com.airgesture.control.filtering.Point3D
import kotlin.math.sqrt

/** Five additional poses from the owned hand. Ambiguous bends produce no custom evidence. */
internal object LandmarkGestureRecognizer {
    fun recognizeDirectional(points: List<Point3D>, aspect: Float,
        recognized: GestureSignal? = recognize(points, aspect)): GestureSignal? {
        val generic = recognized ?: return null
        if (generic.name != RegisteredGesture.THUMB_INDEX_MIDDLE.signalName) return null
        val dx = -((points[8].x - points[5].x) + (points[12].x - points[9].x)) * aspect
        val dy = (points[8].y - points[5].y) + (points[12].y - points[9].y)
        val major = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
        val minor = minOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
        if (major < .025f || major < minor * 1.8f) return GestureSignal("Double_Gun_Ambiguous", 0f)
        val pose = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
            if (dx < 0) RegisteredGesture.DOUBLE_GUN_LEFT else RegisteredGesture.DOUBLE_GUN_RIGHT
        } else if (dy < 0) RegisteredGesture.DOUBLE_GUN_UP else RegisteredGesture.DOUBLE_GUN_DOWN
        return GestureSignal(pose.signalName, generic.score)
    }

    fun recognize(points: List<Point3D>, aspect: Float): GestureSignal? {
        if (points.size != 21 || !aspect.isFinite() || aspect <= 0f) return null
        fun usable(i: Int) = points[i].let {
            it.x.isFinite() && it.y.isFinite() && it.z.isFinite() && it.x in 0f..1f && it.y in 0f..1f
        }
        fun distance(a: Int, b: Int) = if (usable(a) && usable(b))
            points[a].distance2DTo(points[b], aspect) else Float.NaN
        val scale = maxOf(distance(5, 17), distance(0, 9))
        if (!scale.isFinite() || scale < .025f) return null
        fun straight(a: Int, b: Int, c: Int): Float {
            if (!usable(a) || !usable(b) || !usable(c)) return Float.NaN
            val ux = (points[a].x - points[b].x) * aspect
            val uy = points[a].y - points[b].y
            val vx = (points[c].x - points[b].x) * aspect
            val vy = points[c].y - points[b].y
            val denominator = sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy))
            return if (denominator < .000001f) 1f else (ux * vx + uy * vy) / denominator
        }
        // Joint angles and wrist-relative extension are invariant to in-plane rotation.
        fun extended(mcp: Int) = straight(mcp, mcp + 1, mcp + 3) < -.8f &&
            distance(0, mcp + 3) > distance(0, mcp + 1) + scale * .15f
        fun folded(mcp: Int) = straight(mcp, mcp + 1, mcp + 3) > -.35f &&
            distance(0, mcp + 3) < distance(0, mcp + 1) + scale * .1f
        val fingers = listOf(5, 9, 13, 17)
        val up = fingers.map(::extended)
        val down = fingers.map(::folded)
        val thumbOut = straight(1, 2, 4) < -.75f && distance(4, 5) > scale * .65f
        val thumbIn = distance(4, 9) < scale * .55f
        // A tucked thumb can project near a folded middle tip. Do not confuse that
        // projection with contact here: the pointer's contact channel wins arbitration
        // before any mapped command, while pointer-disabled poses remain recognizable.
        fun matches(vararg extended: Boolean) = extended.indices.all { if (extended[it]) up[it] else down[it] }
        val candidates = buildList {
            if (thumbOut && matches(true, false, false, false)) add(RegisteredGesture.L_SHAPE)
            if (thumbOut && matches(true, true, false, false)) add(RegisteredGesture.THUMB_INDEX_MIDDLE)
            if (thumbIn && matches(true, false, false, true)) add(RegisteredGesture.HORNS)
            if (thumbOut && matches(true, true, true, false)) add(RegisteredGesture.FOUR_LITTLE_FOLDED)
            if (thumbIn && matches(false, true, true, true) && distance(4, 8) > scale * .3f)
                add(RegisteredGesture.THREE_OUTER_FINGERS)
            if (thumbOut && matches(false, true, true, true)) add(RegisteredGesture.FOUR_INDEX_FOLDED)
            if (distance(4, 8) < scale * .18f && down[0] && up.drop(1).all { it }) add(RegisteredGesture.OK)
            if (up == listOf(true, true, true, false) && down[3] && thumbIn)
                add(RegisteredGesture.THREE_FINGERS)
            if (up.all { it } && thumbIn) add(RegisteredGesture.FOUR_FINGERS)
            if (down.take(3).all { it } && up[3] && thumbOut) add(RegisteredGesture.SHAKA)
            if (down.take(3).all { it } && up[3] && thumbIn) add(RegisteredGesture.PINKY_ONLY)
        }
        // Never pick an arbitrary command when noisy landmarks satisfy two pose rules.
        val pose = candidates.singleOrNull()
        return pose?.takeIf { gesture -> GestureLandmarkRequirements.joints(gesture).all(::usable) }
            ?.let { GestureSignal(it.signalName, .85f) }
    }
}
