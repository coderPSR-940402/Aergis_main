package com.airgesture.control

import com.airgesture.control.filtering.KinematicValidator
import com.airgesture.control.filtering.Point3D
import kotlin.math.abs
import kotlin.math.hypot

/** Same upright, mirror-aware geometry used by the Practice gesture previews. */
internal object SupplementalGestureGeometry {
    data class Contact(val index: Float, val middle: Float, val middleProjected: Float)
    private val pointerContact = KinematicValidator()

    fun point(hand: List<Point3D>, i: Int): Point3D? =
        hand.getOrNull(i)?.takeIf { it.x in 0f..1f && it.y in 0f..1f && it.z.isFinite() }

    fun palmWidth(hand: List<Point3D>, aspect: Float): Float? {
        val index = point(hand, 5) ?: return null
        val pinky = point(hand, 17) ?: return null
        return index.distance2DTo(pinky, aspect).takeIf { it.isFinite() && it >= .025f }
    }

    fun contact(hand: List<Point3D>, aspect: Float, depthScale: Float, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): Contact? {
        val width = palmWidth(hand, aspect) ?: return null
        val thumb = point(hand, 4) ?: return null
        val index = point(hand, 8) ?: return null
        val middle = point(hand, 12) ?: return null
        fun spatial(other: Point3D) = hypot(thumb.distance2DTo(other, aspect),
            (thumb.z - other.z) * depthScale) / width
        val sample = Contact(spatial(index), spatial(middle),
            anchor.contactSignal(pointerContact.calculateNormalizedFingerDistance(hand, aspect, anchor.contactTip)))
        return sample.takeIf { it.index.isFinite() && it.middle.isFinite() && it.middleProjected.isFinite() }
    }

    fun tilt(hand: List<Point3D>, aspect: Float): Float? {
        val wrist = point(hand, 0) ?: return null
        val middle = point(hand, 9) ?: return null
        val dx = (wrist.x - middle.x) * aspect
        val dy = wrist.y - middle.y
        val length = hypot(dx, dy)
        return (dx / length).takeIf { length >= .035f && dy >= .02f && it.isFinite() }
    }
}

/** Optional actions use an open/center, hold, release sequence tied to one frame owner. */
internal class SupplementalGestureDetector {
    data class Occurrence(val gesture: RegisteredGesture, val completed: Boolean = false, val started: Boolean = false)
    private data class Candidate(val gesture: RegisteredGesture, val startedAt: Long,
        var lastStrongAt: Long, var held: Boolean = false)

    private var owner: String? = null
    private var epoch = -1L
    private var lastAt = -1L
    private var pinchReady = false
    private var centered = false
    private var candidate: Candidate? = null

    fun update(
        timestamp: Long, ownerId: String?, actionEpoch: Long, contact: SupplementalGestureGeometry.Contact?,
        tilt: Float?, legacyCanFire: Boolean, enabled: (RegisteredGesture) -> Boolean
    ): Occurrence? {
        if (timestamp < 0L || (owner == ownerId && epoch == actionEpoch && timestamp <= lastAt)) {
            reset()
            return null
        }
        if (ownerId == null || contact == null || contact.middleProjected < MIDDLE_CLEAR) {
            reset()
            return null
        }
        if (owner != ownerId || epoch != actionEpoch || timestamp - lastAt > FRAME_GAP) {
            reset()
            owner = ownerId
            epoch = actionEpoch
        }
        lastAt = timestamp
        val pending = candidate
        if (pending != null) {
            val contactGesture = pending.gesture == RegisteredGesture.THUMB_INDEX_CONTACT
            val matchingTilt = if (pending.gesture == RegisteredGesture.PALM_TILT_LEFT) -1f else 1f
            if (!enabled(pending.gesture) || timestamp - pending.startedAt > MAX_OCCURRENCE ||
                (!contactGesture && (tilt == null || tilt * matchingTilt < -TILT_ENGAGE || contact.index < INDEX_OPEN))) {
                clearGesture()
                return null
            }
            val released = if (contactGesture) contact.index >= INDEX_OPEN else tilt != null && abs(tilt) <= TILT_NEUTRAL
            val held = if (contactGesture) contact.index <= INDEX_CONTACT else tilt != null && tilt * matchingTilt >= TILT_ENGAGE
            if (released) {
                val result = Occurrence(pending.gesture, pending.held && timestamp - pending.lastStrongAt <= FRAME_GAP)
                clearGesture()
                // This clear release can open the same channel for a distinct new occurrence.
                pinchReady = contact.index >= INDEX_OPEN
                centered = tilt != null && abs(tilt) <= TILT_NEUTRAL && !legacyCanFire
                return result
            }
            if (held) {
                if (timestamp - pending.lastStrongAt > FRAME_GAP) pending.held = false
                else if (timestamp - pending.startedAt >= MIN_HOLD) pending.held = true
                pending.lastStrongAt = timestamp
            } else if ((!pending.held) || timestamp - pending.lastStrongAt > FRAME_GAP) {
                clearGesture()
                return null
            }
            return Occurrence(pending.gesture)
        }

        if (contact.index >= INDEX_OPEN) pinchReady = true
        if (pinchReady && contact.index <= INDEX_CONTACT && enabled(RegisteredGesture.THUMB_INDEX_CONTACT) && !legacyCanFire)
            return begin(RegisteredGesture.THUMB_INDEX_CONTACT, timestamp)
        if (contact.index < INDEX_OPEN || tilt == null) {
            centered = false
            return null
        }
        if (abs(tilt) <= TILT_NEUTRAL) centered = !legacyCanFire
        if (!centered || abs(tilt) < TILT_ENGAGE) return null
        val direction = if (tilt < 0f) RegisteredGesture.PALM_TILT_LEFT else RegisteredGesture.PALM_TILT_RIGHT
        return if (enabled(direction)) begin(direction, timestamp) else null
    }

    private fun begin(gesture: RegisteredGesture, timestamp: Long): Occurrence {
        candidate = Candidate(gesture, timestamp, timestamp)
        return Occurrence(gesture, started = true)
    }

    fun reset() {
        owner = null
        epoch = -1L
        lastAt = -1L
        clearGesture()
    }

    private fun clearGesture() {
        candidate = null
        pinchReady = false
        centered = false
    }

    private companion object {
        const val MIDDLE_CLEAR = .39f
        const val INDEX_OPEN = .39f
        const val INDEX_CONTACT = .22f
        const val TILT_NEUTRAL = .16f
        const val TILT_ENGAGE = .40f
        const val MIN_HOLD = 120L
        const val MAX_OCCURRENCE = 1_100L
        const val FRAME_GAP = 250L
    }
}
