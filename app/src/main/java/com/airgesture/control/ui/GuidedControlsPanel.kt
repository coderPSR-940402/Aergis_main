package com.airgesture.control.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airgesture.control.AirAction
import com.airgesture.control.AirRuntime
import com.airgesture.control.ControlMode
import com.airgesture.control.GuidedControlsPreset
import com.airgesture.control.R
import com.airgesture.control.RegisteredGesture
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun GuidedControlsPanel(
    bindings: Map<RegisteredGesture, AirAction>,
    pointerEnabled: Boolean,
    onApply: (Map<RegisteredGesture, AirAction>) -> Unit
) {
    var taskName by rememberSaveable { mutableStateOf(GuidedControlsPreset.Task.POINTER.name) }
    val task = GuidedControlsPreset.Task.valueOf(taskName)
    var requested by remember(task) { mutableStateOf(emptyMap<AirAction, RegisteredGesture>()) }
    var announce by rememberSaveable { mutableStateOf(false) }
    val choices = remember(task, bindings, pointerEnabled) { GuidedControlsPreset.preview(task, bindings, pointerEnabled) }
    val suggestion = remember(choices, requested) { GuidedControlsPreset.suggest(choices, requested) }
    val byAction = remember(suggestion) { suggestion.entries.associate { (gesture, action) -> action to gesture } }
    val signalFlow = remember {
        AirRuntime.uiState.map { state ->
            RegisteredGesture.fromSignal(state.lastGesture)?.takeIf {
                state.controlMode == ControlMode.READY && state.running && state.visionReady && state.handsDetected > 0
            }
        }.distinctUntilChanged()
    }
    val signal by signalFlow.collectAsStateWithLifecycle(initialValue = null)
    val taskLabels = listOf(R.string.guided_task_pointer, R.string.guided_task_browse, R.string.guided_task_media)
    AergisSection(stringResource(R.string.guided_choose_task), stringResource(R.string.guided_preview_help))
    GuideMenu(label = stringResource(taskLabels[task.ordinal])) { close ->
        GuidedControlsPreset.Task.entries.forEach { option ->
            DropdownMenuItem(text = { Text(stringResource(taskLabels[option.ordinal])) },
                onClick = { taskName = option.name; close() })
        }
    }
    if (task == GuidedControlsPreset.Task.POINTER && !pointerEnabled) {
        Text(stringResource(R.string.guided_pointer_hint), color = AergisColors.Muted)
    } else if (task == GuidedControlsPreset.Task.BROWSE && pointerEnabled) {
        Text(stringResource(R.string.guided_browse_hint), color = AergisColors.Muted)
    }
    for (choice in choices) {
        val picked = byAction[choice.action]
        val alternatives = choice.available.filter { it == picked || it !in suggestion }
        AergisPanel {
            Text(actionLabel(choice.action), style = MaterialTheme.typography.titleMedium)
            val existing = choice.existing
            when {
                existing != null -> Text(stringResource(R.string.guided_already_mapped, stringResource(gestureLabelRes(existing))))
                picked != null -> GuideMenu(stringResource(gestureLabelRes(picked))) { close ->
                    alternatives.forEach { pose ->
                        DropdownMenuItem(text = { Text(stringResource(gestureLabelRes(pose))) },
                            onClick = { requested = requested + (choice.action to pose); close() })
                    }
                }
                else -> Text(stringResource(R.string.guided_no_available_pose), color = AergisColors.Caution)
            }
        }
    }
    val rehearsedPose = signal
    val rehearsalAction = rehearsedPose?.let { gesture ->
        suggestion[gesture] ?: bindings[gesture]?.takeIf { it in task.actions }
    }
    AergisPanel {
        Text(stringResource(R.string.guided_rehearsal), style = MaterialTheme.typography.titleMedium)
        if (rehearsedPose != null && rehearsalAction != null) {
            Text(stringResource(R.string.guided_rehearsed_action, stringResource(gestureLabelRes(rehearsedPose)), actionLabel(rehearsalAction)),
                modifier = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                color = AergisColors.Success)
        } else Text(stringResource(R.string.guided_rehearse_help), color = AergisColors.Muted)
        AergisSettingRow(stringResource(R.string.guided_announce), stringResource(R.string.guided_announce_help),
            checked = announce, onCheckedChange = { announce = it })
    }
    AergisButton({ onApply(suggestion) }, Modifier.fillMaxWidth(), enabled = suggestion.isNotEmpty(), primary = true) {
        Text(stringResource(R.string.guided_apply))
    }
}

@Composable
private fun GuideMenu(label: String, content: @Composable (dismiss: () -> Unit) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        AergisButton({ expanded = true }, Modifier.fillMaxWidth()) { Text(label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}
