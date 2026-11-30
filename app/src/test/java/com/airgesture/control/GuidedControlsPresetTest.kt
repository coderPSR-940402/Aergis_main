package com.airgesture.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidedControlsPresetTest {
    @Test fun previewReusesBindingsAndExcludesUnavailableOrUsedGestures() {
        val current = RegisteredGesture.entries.associateWith { it.defaultAction } +
            (RegisteredGesture.OK to AirAction.SELECT_ITEM) + (RegisteredGesture.THREE_FINGERS to AirAction.ARM_MOTION)
        val choices = GuidedControlsPreset.preview(GuidedControlsPreset.Task.BROWSE, current, pointerEnabled = false)
        assertEquals(RegisteredGesture.OK, choices.first { it.action == AirAction.SELECT_ITEM }.existing)
        assertEquals(RegisteredGesture.VICTORY, choices.first { it.action == AirAction.BACK }.existing)
        assertFalse(choices.any { RegisteredGesture.THREE_FINGERS in it.available })
        assertTrue(choices.first { it.action == AirAction.NEXT_ITEM }.available.isNotEmpty())
    }

    @Test fun choosingOnePoseForTwoActionsLeavesASeparateChoiceForTheSecond() {
        val choices = GuidedControlsPreset.preview(GuidedControlsPreset.Task.MEDIA, emptyMap(), pointerEnabled = true)
        val pose = choices.first().available.first()
        val proposed = GuidedControlsPreset.suggest(choices, choices.associate { it.action to pose })
        assertEquals(proposed.size, proposed.values.distinct().size)
        assertEquals(choices.size, proposed.size)
        assertEquals(choices.first().action, proposed[pose])
    }

    @Test fun exhaustedPoolsKeepUncoveredActionsVisible() {
        val occupied = RegisteredGesture.entries.associateWith { AirAction.HOME }
        val choices = GuidedControlsPreset.preview(GuidedControlsPreset.Task.BROWSE, occupied, pointerEnabled = false)
        assertTrue(choices.all { it.existing == null && it.available.isEmpty() })
        assertTrue(GuidedControlsPreset.suggest(choices).isEmpty())
    }
}
