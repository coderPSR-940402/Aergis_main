package com.airgesture.control

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArmedMotionBindingTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)

    @Test fun missingBindingsRetainAllFourLegacyDirectionsWithoutChangingExistingGestures() {
        val store = ActionMappingStore(context)
        store.setMapping(AirAction.SWIPE_LEFT, AirAction.HOME)
        store.setMapping(RegisteredGesture.SHAKA, AirAction.ARM_MOTION)

        assertEquals(AirAction.SWIPE_LEFT, store.motionMapping(ArmedMotionDirection.LEFT))
        assertEquals(AirAction.SWIPE_RIGHT, store.motionMapping(ArmedMotionDirection.RIGHT))
        assertEquals(AirAction.SCROLL_UP, store.motionMapping(ArmedMotionDirection.UP))
        assertEquals(AirAction.SCROLL_DOWN, store.motionMapping(ArmedMotionDirection.DOWN))
        assertFalse(prefs.contains("motion_direction_left"))
        assertEquals(AirAction.HOME, store.mapping(AirAction.SWIPE_LEFT))
        assertEquals(AirAction.ARM_MOTION, store.mapping(RegisteredGesture.SHAKA))
    }

    @Test fun fourExplicitBindingsPersistIndependentlyAndDisabledSurvivesReopen() {
        val store = ActionMappingStore(context)
        val targets = mapOf(
            ArmedMotionDirection.LEFT to AirAction.BACK,
            ArmedMotionDirection.RIGHT to AirAction.HOME,
            ArmedMotionDirection.UP to AirAction.NONE,
            ArmedMotionDirection.DOWN to AirAction.VOLUME_DOWN
        )
        targets.forEach(store::setMotionMapping)

        val reopened = ActionMappingStore(context)
        targets.forEach { (direction, action) -> assertEquals(action, reopened.motionMapping(direction)) }
        assertEquals("NONE", prefs.getString("motion_direction_up", null))
    }

    @Test fun onlySupportedActionsCanBeSavedAndInvalidStoredValuesAreDisabled() {
        val store = ActionMappingStore(context)
        store.setMotionMapping(ArmedMotionDirection.LEFT, AirAction.BACK)
        val unsupported = listOf(AirAction.TAP, AirAction.POINTER_DRAG, AirAction.ARM_MOTION, AirAction.SELECT_ITEM)
        unsupported.forEach { action ->
            store.setMotionMapping(ArmedMotionDirection.LEFT, action)
            assertEquals(AirAction.BACK, store.motionMapping(ArmedMotionDirection.LEFT))
            prefs.edit().putString("motion_direction_right", action.name).commit()
            assertEquals(AirAction.NONE, store.motionMapping(ArmedMotionDirection.RIGHT))
        }
        prefs.edit().putInt("motion_direction_down", 123).commit()
        assertEquals(AirAction.NONE, store.motionMapping(ArmedMotionDirection.DOWN))
    }

    @Test fun changedBindingRevokesQueuedCommandsAndAnIdenticalSaveKeepsTheEpoch() {
        val store = ActionMappingStore(context)
        val before = AirRuntime.state.value
        store.setMotionMapping(ArmedMotionDirection.LEFT, AirAction.NONE)
        val saved = AirRuntime.state.value
        assertTrue(saved.actionEpoch > before.actionEpoch)
        assertTrue(saved.inputEpoch > before.inputEpoch)

        store.setMotionMapping(ArmedMotionDirection.LEFT, AirAction.NONE)
        assertEquals(saved.actionEpoch, AirRuntime.actionEpoch)
        assertEquals(saved.inputEpoch, AirRuntime.state.value.inputEpoch)
    }
}
