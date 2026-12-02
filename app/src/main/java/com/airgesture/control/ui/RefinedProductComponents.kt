package com.airgesture.control.ui

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.airgesture.control.R
import com.airgesture.control.RegisteredGesture

/** Keeps input authority and camera shutdown on the same surface. */
@Composable
internal fun ControlCommandCenter(
    running: Boolean, actions: ProductActionState, statusLabel: Int, description: String,
    primaryLabel: Int, enabled: Boolean, onPrimary: () -> Unit, onStop: () -> Unit
) {
    val configuration = LocalConfiguration.current
    val compact = configuration.screenHeightDp < 650 || LocalDensity.current.fontScale >= 1.4f
    val showStop = running && primaryLabel != R.string.stop_capture
    val signal = when (actions) {
        ProductActionState.ARMED -> AergisColors.Success
        ProductActionState.PAUSED -> AergisColors.Caution
        else -> AergisColors.Yellow
    }
    val statusText = stringResource(statusLabel)
    val statusAnnouncement = "$statusText. $description"
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("control-cockpit"),
        color = AergisColors.Surface, shape = AergisShapes.Stage,
        border = BorderStroke(1.dp, AergisColors.Outline)
    ) {
        Column(Modifier.padding(if (compact) 16.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(44.dp).background(AergisColors.Stage, AergisShapes.Control), contentAlignment = Alignment.Center) {
                    AergisIcon(AergisGlyph.CONTROL, Modifier.size(22.dp), signal)
                }
                Text(statusText, Modifier.weight(1f).semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = statusAnnouncement
                },
                    style = MaterialTheme.typography.headlineSmall, color = AergisColors.Text)
            }
            Text(description, color = AergisColors.Muted, style = MaterialTheme.typography.bodyMedium)

            val sideBySide = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                LocalDensity.current.fontScale < 1.4f
            if (sideBySide && showStop) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CockpitPrimary(primaryLabel, enabled, onPrimary, Modifier.weight(1f))
                    CockpitStop(onStop, Modifier.weight(1f))
                }
            } else {
                CockpitPrimary(primaryLabel, enabled, onPrimary, Modifier.fillMaxWidth())
                if (showStop) CockpitStop(onStop, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CockpitPrimary(label: Int, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 56.dp),
        shape = AergisShapes.Brand,
        colors = ButtonDefaults.buttonColors(
            containerColor = AergisColors.Yellow, contentColor = AergisColors.Deep,
            disabledContainerColor = AergisColors.StageShadow, disabledContentColor = AergisColors.StageHint
        )
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun CockpitStop(onStop: () -> Unit, modifier: Modifier) {
    OutlinedButton(
        onClick = onStop, modifier = modifier.heightIn(min = 48.dp),
        shape = AergisShapes.Control,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = AergisColors.Silver),
        border = BorderStroke(1.dp, AergisColors.Silver.copy(alpha = .54f))
    ) {
        Text(stringResource(R.string.stop_capture))
    }
}

@Composable
internal fun ProductEyebrow(text: String, color: Color = AergisColors.Purple) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
internal fun ProductInputTiles(assignedCount: Int, onNavigate: (AergisDestination) -> Unit) {
    val scale = LocalDensity.current.fontScale
    val assignments = stringResource(R.string.product_assigned_count, assignedCount, RegisteredGesture.entries.size)
    val motion = stringResource(R.string.product_motion_tile)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (scale > 1.3f || maxWidth < 330.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InputTile(AergisDestination.GESTURES, assignments, Modifier.fillMaxWidth(), onNavigate)
                InputTile(AergisDestination.MOTION, motion, Modifier.fillMaxWidth(), onNavigate)
            }
        } else {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InputTile(AergisDestination.GESTURES, assignments, Modifier.weight(1f).fillMaxHeight(), onNavigate)
                InputTile(AergisDestination.MOTION, motion, Modifier.weight(1f).fillMaxHeight(), onNavigate)
            }
        }
    }
}

@Composable
private fun InputTile(
    destination: AergisDestination, caption: String, modifier: Modifier,
    onNavigate: (AergisDestination) -> Unit
) {
    Surface(
        onClick = { onNavigate(destination) }, modifier = modifier, shape = AergisShapes.Card,
        color = AergisColors.Surface,
        border = BorderStroke(1.dp, AergisColors.Outline)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AergisIcon(destination.glyph, Modifier.size(25.dp), AergisColors.Purple)
                Spacer(Modifier.weight(1f))
                AergisIcon(AergisGlyph.ARROW, Modifier.size(16.dp), AergisColors.Purple)
            }
            Text(stringResource(destination.label), style = MaterialTheme.typography.titleSmall)
            Text(caption, color = AergisColors.Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Entire row is one native, focusable button. */
@Composable
internal fun GestureMappingRow(
    gesture: RegisteredGesture, label: String, action: String,
    help: String, restriction: String?, onClick: () -> Unit
) {
    Surface(onClick = onClick, color = AergisColors.Surface, shape = AergisShapes.Card,
        modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, AergisColors.Outline)) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.size(54.dp).background(AergisColors.Raised, AergisShapes.Control), contentAlignment = Alignment.Center) {
                HandDiagram(gesture, Modifier.size(45.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(action, style = MaterialTheme.typography.bodyMedium,
                    color = if (action == stringResource(R.string.action_disabled)) AergisColors.Muted else AergisColors.Yellow)
                Text(help, style = MaterialTheme.typography.bodySmall, color = AergisColors.Muted,
                    maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                restriction?.let { Text(it, color = AergisColors.Caution, style = MaterialTheme.typography.bodySmall) }
            }
            AergisIcon(AergisGlyph.ARROW, Modifier.size(18.dp), AergisColors.Purple)
        }
    }
}
