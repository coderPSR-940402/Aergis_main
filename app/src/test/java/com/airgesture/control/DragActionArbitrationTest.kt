package com.airgesture.control

import org.junit.Assert.assertEquals
import org.junit.Test

class DragActionArbitrationTest {
    @Test fun freezeRequiresOngoingContactAndDoesNotAdmitAnotherHand() {
        fun freeze(active: Boolean = true, fresh: Boolean = true, hands: Int = 0,
            same: Boolean = false, missing: Boolean = true) =
            DragActionArbitration.freezePinch(active, fresh, hands, same, missing)
        assertEquals(true, freeze())
        assertEquals(true, freeze(hands = 1, same = true))
        assertEquals(false, freeze(hands = 1))
        assertEquals(false, freeze(hands = 2, same = true))
        assertEquals(false, freeze(fresh = false))
        assertEquals(false, freeze(active = false))
        assertEquals(false, freeze(hands = 1, same = true, missing = false))
    }

    @Test fun primaryNavigationEscapesActiveDrag() {
        for (action in listOf(AirAction.BACK, AirAction.HOME, AirAction.RECENTS,
            AirAction.NOTIFICATIONS, AirAction.QUICK_SETTINGS))
            assertEquals(DragActionArbitration.Decision.CANCEL_THEN_ALLOW,
                DragActionArbitration.decide(true, action))
    }

    @Test fun conflictingCoordinateInputIsRejectedDuringDrag() {
        for (action in listOf(AirAction.TAP, AirAction.DOUBLE_TAP, AirAction.SCROLL_UP,
            AirAction.SCROLL_DOWN, AirAction.SWIPE_LEFT, AirAction.SWIPE_RIGHT))
            assertEquals(DragActionArbitration.Decision.REJECT,
                DragActionArbitration.decide(true, action))
    }

    @Test fun dragToggleAndEmergencyPointerControlsStillWork() {
        for (action in listOf(AirAction.POINTER_DRAG, AirAction.TOGGLE_POINTER,
            AirAction.CALIBRATE_POINTER))
            assertEquals(DragActionArbitration.Decision.ALLOW,
                DragActionArbitration.decide(true, action))
    }

    @Test fun inactiveDragNeverBlocksNormalActions() {
        for (action in AirAction.entries)
            assertEquals(DragActionArbitration.Decision.ALLOW,
                DragActionArbitration.decide(false, action))
    }
}
