package com.airgesture.control

import com.airgesture.control.RegisteredGesture.*
import com.airgesture.control.SupplementalGestureGeometry.Contact
import com.airgesture.control.filtering.Point3D
import org.junit.Assert.*
import org.junit.Test

class SupplementalGestureDetectorTest {
    private val detector = SupplementalGestureDetector()
    private val open = Contact(.7f, .65f, .6f)
    private val closed = open.copy(index = .1f)

    private fun at(time: Long, contact: Contact? = open, tilt: Float = 0f, owner: String? = "owner",
        epoch: Long = 1L, occupied: Boolean = false, mapping: RegisteredGesture? = null) =
        detector.update(time, owner, epoch, contact, tilt, occupied) { mapping == null || it == mapping }

    @Test fun pinchRequiresOpenHeldThenReleasedAndDoesNotRepeat() {
        assertNull(at(1000, closed))
        assertNull(at(1100))
        assertEquals(SupplementalGestureDetector.Occurrence(THUMB_INDEX_CONTACT, started = true), at(1200, closed))
        assertEquals(SupplementalGestureDetector.Occurrence(THUMB_INDEX_CONTACT), at(1260, closed))
        assertFalse(at(1330, closed)!!.completed)
        assertEquals(SupplementalGestureDetector.Occurrence(THUMB_INDEX_CONTACT, true), at(1400))
        assertNull(at(1450))
        assertNull(at(1500))
    }

    @Test fun releaseAfterOwnerSwitchOrAuthorityChangeCannotComplete() {
        for (replaceOwner in listOf(true, false)) {
            detector.reset()
            at(1000)
            at(1070, closed)
            at(1200, closed)
            assertNull(at(1260, owner = if (replaceOwner) "other" else "owner", epoch = if (replaceOwner) 1 else 2))
        }
    }

    @Test fun pointerContactWinsEvenWhenProjectionDisagreesWithDepth() {
        at(1000)
        at(1070, closed)
        at(1200, closed)
        assertNull(at(1260, open.copy(middleProjected = .15f)))
        assertNull(at(1320))
    }

    @Test fun overlapCheckUsesOriginalPointerScaleWhenThePalmTurnsEdgeOn() {
        val hand = MutableList(21) { Point3D(.5f, .5f) }.apply {
            this[0] = Point3D(.5f, .86f)
            this[5] = Point3D(.45f, .43f)
            this[17] = Point3D(.55f, .43f)
            this[9] = Point3D(.5f, .41f)
            this[4] = Point3D(.5f, .5f)
            this[12] = Point3D(.58f, .5f)
        }
        val modeledContact = checkNotNull(SupplementalGestureGeometry.contact(hand, 1f, 1f))
        assertTrue("Transverse palm alone makes the middle finger look far away", modeledContact.middle > .7f)
        assertTrue("Primary contact uses the stronger longitudinal axis", modeledContact.middleProjected < .32f)
        at(1000)
        assertNull(at(1070, modeledContact))
    }

    @Test fun tiltNeedsAFreeCenteredPoseAndConsumesOneHeldDirection() {
        assertNull(at(1000, occupied = true))
        assertNull(at(1030, tilt = -.5f))
        assertNull(at(1070))
        assertEquals(PALM_TILT_LEFT, at(1100, tilt = -.5f)?.gesture)
        assertFalse(at(1230, tilt = -.55f)!!.completed)
        assertEquals(SupplementalGestureDetector.Occurrence(PALM_TILT_LEFT, true), at(1270))
        assertNull(at(1300, tilt = .5f, mapping = PALM_TILT_LEFT))
    }

    @Test fun gapsAndPrematureReleaseDoNotConfirm() {
        at(1000)
        at(1060, closed)
        assertFalse(at(1110)!!.completed)
        at(1170, closed)
        at(1310, closed)
        assertNull(at(1570))
    }

    @Test fun lingeringBetweenContactAndReleaseCannotConfirm() {
        at(1000)
        at(1060, closed)
        at(1210, closed)
        at(1380, open.copy(index = .3f))
        assertFalse(at(1480)!!.completed)
    }
}
