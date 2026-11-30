package com.airgesture.control.ui

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.airgesture.control.ActionMappingStore
import com.airgesture.control.AirAction
import com.airgesture.control.ArmedMotionDirection
import com.airgesture.control.R

@Composable
internal fun MotionDirectionBindings(store: ActionMappingStore, modifier: Modifier = Modifier) {
    var bindings by remember(store) { mutableStateOf(ArmedMotionDirection.entries.associateWith(store::motionMapping)) }
    var editingName by rememberSaveable { mutableStateOf<String?>(null) }
    AergisPanel(modifier) {
        AergisSection(stringResource(R.string.motion_bindings_title), stringResource(R.string.motion_bindings_help))
        for (direction in ArmedMotionDirection.entries) {
            val label = actionLabel(bindings.getValue(direction))
            AergisButton(
                onClick = { editingName = direction.name },
                modifier = Modifier.fillMaxWidth().semantics { stateDescription = label }
            ) {
                Text(stringResource(direction.labelRes), Modifier.weight(1f))
                Text(label, Modifier.weight(1f).clearAndSetSemantics {}, textAlign = TextAlign.End)
            }
        }
    }
    val editing = editingName?.let(ArmedMotionDirection::valueOf)
    if (editing != null) {
        MotionBindingPicker(editing, bindings.getValue(editing), onSave = { target ->
            store.setMotionMapping(editing, target)
            bindings = bindings + (editing to store.motionMapping(editing))
            editingName = null
        }, onDismiss = { editingName = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MotionBindingPicker(direction: ArmedMotionDirection, current: AirAction,
    onSave: (AirAction) -> Unit, onDismiss: () -> Unit) {
    var draftName by rememberSaveable(direction.name, current.name) { mutableStateOf(current.name) }
    val draft = AirAction.valueOf(draftName)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AergisColors.Surface
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.86f).padding(horizontal = 20.dp)) {
            AergisSection(stringResource(direction.labelRes))
            TextButton(onClick = { draftName = ActionMappingStore.defaultMotionMapping(direction).name }) {
                Text(stringResource(R.string.ui_mapping_restore_default))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().selectableGroup()) {
                items(ActionMappingStore.motionActions, key = AirAction::name) { action ->
                    val supported = Build.VERSION.SDK_INT >= action.minimumSdk
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(
                            selected = action == draft, enabled = supported, role = Role.RadioButton,
                            onClick = { draftName = action.name }
                        ), verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(action == draft, onClick = null, enabled = supported)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(actionLabel(action), style = MaterialTheme.typography.bodyLarge)
                            if (!supported) {
                                Text(stringResource(R.string.action_unavailable), color = AergisColors.Caution)
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = AergisColors.Outline)
            AergisButton(onClick = { onSave(draft) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                enabled = Build.VERSION.SDK_INT >= draft.minimumSdk, primary = true) {
                Text(stringResource(R.string.ui_mapping_save))
            }
            TextButton(onClick = onDismiss, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.ui_mapping_cancel))
            }
        }
    }
}

private val ArmedMotionDirection.labelRes: Int get() = when (this) {
    ArmedMotionDirection.LEFT -> R.string.motion_move_left
    ArmedMotionDirection.RIGHT -> R.string.motion_move_right
    ArmedMotionDirection.UP -> R.string.motion_move_up
    ArmedMotionDirection.DOWN -> R.string.motion_move_down
}
