package com.airgesture.control.ui

import com.airgesture.control.R
import com.airgesture.control.RegisteredGesture
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GestureLabelsTest {
    @Test fun experimentalLandmarkGesturesHaveSpecificGuidance() {
        listOf(
            RegisteredGesture.HORNS,
            RegisteredGesture.FOUR_LITTLE_FOLDED,
            RegisteredGesture.THREE_OUTER_FINGERS,
            RegisteredGesture.FOUR_INDEX_FOLDED
        ).forEach { gesture ->
            assertNotEquals(gesture.name, R.string.pose_builtin_help, gestureHelpRes(gesture))
        }
    }
}
