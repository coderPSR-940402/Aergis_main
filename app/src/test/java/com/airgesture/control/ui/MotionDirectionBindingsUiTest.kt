package com.airgesture.control.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.airgesture.control.ActionMappingStore
import com.airgesture.control.AirAction
import com.airgesture.control.ArmedMotionDirection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionDirectionBindingsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun armedMotionDirectionShowsAccessibleStateAndPersistsOnlyOnSave() {
        val store = ActionMappingStore(compose.activity)
        compose.setContent { AergisTheme { MotionDirectionBindings(store) } }
        val moveLeft = compose.onNode(hasText("Move left") and hasClickAction())
        val swipeLeft = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Swipe left")
        val disabled = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Disabled")

        moveLeft.assert(swipeLeft).performClick()
        compose.onNodeWithText("Disabled").performClick()
        compose.onNodeWithText("Cancel").performClick()
        moveLeft.assert(swipeLeft).performClick()
        compose.onNodeWithText("Disabled").performClick()
        compose.onNodeWithText("Save").performClick()
        moveLeft.assert(disabled).performClick()
        compose.runOnIdle { assertEquals(AirAction.NONE, store.motionMapping(ArmedMotionDirection.LEFT)) }

        compose.onNodeWithText("Use default action").performClick()
        compose.onNodeWithText("Save").performClick()
        moveLeft.assert(swipeLeft)
        compose.runOnIdle { assertEquals(AirAction.SWIPE_LEFT, store.motionMapping(ArmedMotionDirection.LEFT)) }
    }
}
