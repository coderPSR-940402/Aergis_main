package com.airgesture.control.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AergisComponentsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun settingRowExposesOneActionableSwitchAndTogglesFromItsSemanticNode() {
        val checked = mutableStateOf(false)
        val switch = SemanticsMatcher("switch role") { node ->
            node.config.contains(SemanticsProperties.Role) &&
                node.config[SemanticsProperties.Role] == Role.Switch
        }
        compose.setContent {
            AergisTheme {
                AergisSettingRow("Pointer", "Track fingertip", checked.value) { checked.value = it }
            }
        }

        compose.onNodeWithText("Pointer").assertIsDisplayed()
        compose.onAllNodes(switch, useUnmergedTree = true).assertCountEquals(1)
        compose.onNode(switch, useUnmergedTree = true).performClick()
        compose.runOnIdle { assertTrue(checked.value) }
    }
}
