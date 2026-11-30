package com.airgesture.control.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airgesture.control.AirRuntime
import com.airgesture.control.R
import com.airgesture.control.practice.PracticeFeedback
import com.airgesture.control.practice.PracticeRuntime
import com.airgesture.control.practice.PracticeState
import com.airgesture.control.practice.PracticeSwitch
import com.airgesture.control.practice.PracticeTeachingState
import com.airgesture.control.practice.PracticeTrial
import com.airgesture.control.practice.TeachingPrompt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun PracticeExperiments() {
    val packageName = LocalContext.current.packageName
    val activityFocused = LocalWindowInfo.current.isWindowFocused
    val readiness = remember(packageName) {
        AirRuntime.state.map { PracticeRuntime.canStart(it, packageName) }.distinctUntilChanged()
    }
    val ready by readiness.collectAsStateWithLifecycle(
        initialValue = false)
    val active by PracticeRuntime.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { PracticeRuntime.stop() }
    }
    LaunchedEffect(activityFocused, ready) {
        if (!activityFocused || !ready) PracticeRuntime.stop()
    }
    LaunchedEffect(active?.trial) {
        while (active != null) {
            PracticeRuntime.tick(SystemClock.uptimeMillis())
            delay(100)
        }
    }

    ProductSectionTitle(R.string.practice_camera_heading)
    val running = active
    if (running == null) {
        Text(stringResource(if (ready) R.string.practice_choose_exercise else R.string.practice_camera_required),
            color = AergisColors.Muted, style = MaterialTheme.typography.bodyMedium)
        Surface(Modifier.fillMaxWidth(), shape = AergisShapes.Card, color = AergisColors.Surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, AergisColors.Outline)) {
            Column {
                PracticeTrial.entries.forEachIndexed { index, trial ->
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = AergisColors.Outline)
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clickable(enabled = ready && activityFocused, role = Role.Button,
                            onClick = { PracticeRuntime.start(trial, packageName) })
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(stringResource(practiceLabel(trial)), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(practiceHelp(trial)), style = MaterialTheme.typography.bodySmall,
                                color = AergisColors.Muted)
                        }
                        AergisIcon(AergisGlyph.ARROW, Modifier.size(18.dp), AergisColors.Muted)
                    }
                }
            }
        }
    } else {
        AergisPanel {
            ActivePractice(running)
            AergisButton(onClick = PracticeRuntime::stop, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.practice_trial_stop))
            }
        }
    }
    PracticeSwitchPanel(activityFocused)
}

@Composable
private fun ActivePractice(state: PracticeState) {
    AergisSection(stringResource(practiceLabel(state.trial)), stringResource(practiceHelp(state.trial)))
    if (state.trial == PracticeTrial.ISOLATED_TIP) TipPracticeTarget(state)
    Surface(color = AergisColors.Raised, shape = AergisShapes.Control) {
        Text(stringResource(practiceFeedback(state.feedback)), color = AergisColors.Yellow,
            modifier = Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleSmall)
    }
    val teaching = state.teaching
    if (teaching != null) {
        TeachMovement(teaching)
    } else {
        Text(stringResource(R.string.practice_attempts, state.attempts), color = AergisColors.Muted)
        state.lastAttempt?.takeIf { it != state.feedback }?.let {
            Text(stringResource(R.string.practice_last_attempt, stringResource(practiceFeedback(it))),
                color = AergisColors.Muted)
        }
    }
}

@Composable
private fun TipPracticeTarget(state: PracticeState) {
    val targetDescription = stringResource(R.string.practice_tip_target)
    val highlight = AergisColors.Yellow
    val outline = AergisColors.Outline
    val pointer = AergisColors.Text
    val quiet = AergisColors.Deep
    Canvas(Modifier.fillMaxWidth().height(180.dp)
        .background(quiet, RoundedCornerShape(12.dp))
        .semantics { contentDescription = targetDescription }) {
        val scale = size.minDimension
        fun position(x: Float, y: Float) =
            Offset((size.width - scale) / 2f + x * scale, (size.height - scale) / 2f + y * scale)
        drawCircle(if (state.anchor != null) highlight else outline, radius = scale * .15f,
            center = position(.5f, .5f), style = Stroke(2.dp.toPx()))
        state.anchor?.let {
            drawCircle(highlight, radius = 10.dp.toPx(), center = position(it.x, it.y), style = Stroke(2.dp.toPx()))
        }
        state.tip?.let { drawCircle(pointer, radius = 4.dp.toPx(), center = position(it.x, it.y)) }
    }
}

@Composable
private fun TeachMovement(teaching: PracticeTeachingState) {
    val prompt = when (teaching.prompt) {
        TeachingPrompt.POSITIVE_EXAMPLE -> R.string.practice_teach_positive
        TeachingPrompt.NEGATIVE_EXAMPLE -> R.string.practice_teach_negative
        TeachingPrompt.TRY_MOVEMENT -> R.string.practice_teach_try_movement
        TeachingPrompt.TRY_ORDINARY -> R.string.practice_teach_try_ordinary
    }
    Text(stringResource(prompt))
    Text(stringResource(R.string.practice_teach_examples, teaching.positiveExamples, teaching.negativeExamples),
        color = AergisColors.Muted)
    if (teaching.negativeExamples == 3) {
        Text(stringResource(R.string.practice_teach_rehearsal, teaching.hits, teaching.misses,
            teaching.falseMatches, teaching.correctRejections), color = AergisColors.Muted)
    }
    AergisButton(onClick = { PracticeRuntime.record(SystemClock.uptimeMillis()) },
        modifier = Modifier.fillMaxWidth(), enabled = teaching.phase == null, primary = true) {
        Text(stringResource(R.string.practice_teach_record))
    }
}

private val practiceSwitchItems = listOf(R.string.practice_switch_circle, R.string.practice_switch_square,
    R.string.practice_switch_triangle, R.string.practice_switch_star)

@Composable
private fun PracticeSwitchPanel(activityFocused: Boolean) {
    val pilot = remember { PracticeSwitch() }
    val switchFocus = remember { FocusRequester() }
    var highlight by remember { mutableStateOf<Int?>(null) }
    var selection by remember { mutableStateOf<Int?>(null) }
    var preview by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    fun cancel() {
        pilot.stop()
        scanning = false
        highlight = null
        preview = false
    }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { cancel() }
    }
    LaunchedEffect(activityFocused) {
        if (!activityFocused) cancel()
    }
    LaunchedEffect(scanning) {
        if (!scanning) return@LaunchedEffect
        switchFocus.requestFocus()
        while (scanning) {
            highlight = pilot.targetAt(SystemClock.uptimeMillis())
            if (highlight == null) {
                ended = true
                cancel()
            }
            delay(50)
        }
    }

    AergisPanel {
        AergisSection(stringResource(R.string.practice_switch_title), stringResource(R.string.practice_switch_help))
        practiceSwitchItems.chunked(2).forEachIndexed { row, items ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEachIndexed { column, label ->
                    val index = row * 2 + column
                    val chosen = index == highlight || index == selection
                    Text(stringResource(label), color = if (chosen) AergisColors.Deep else AergisColors.Text,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).background(
                            if (chosen) AergisColors.Yellow else AergisColors.Raised, RoundedCornerShape(10.dp))
                            .padding(12.dp))
                }
            }
        }
        val highlighted = highlight
        val selected = selection
        val message = when {
            selected != null -> stringResource(R.string.practice_switch_selected, stringResource(practiceSwitchItems[selected]))
            highlighted != null -> stringResource(
                if (preview) R.string.practice_switch_preview else R.string.practice_switch_highlight,
                stringResource(practiceSwitchItems[highlighted]))
            ended -> stringResource(R.string.practice_switch_expired)
            else -> null
        }
        if (message != null) Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (scanning) {
            AergisButton(onClick = {
                val now = SystemClock.uptimeMillis()
                selection = pilot.press(now)
                if (selection != null) {
                    cancel()
                } else {
                    preview = pilot.previewing
                    highlight = pilot.targetAt(now)
                }
            }, modifier = Modifier.fillMaxWidth().focusRequester(switchFocus), primary = true) {
                Text(stringResource(R.string.practice_switch_send))
            }
            AergisButton(onClick = { cancel() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.practice_switch_cancel))
            }
        } else {
            AergisButton(onClick = {
                selection = null
                ended = false
                val now = SystemClock.uptimeMillis()
                pilot.start(now)
                highlight = pilot.targetAt(now)
                scanning = true
            }, modifier = Modifier.fillMaxWidth(), enabled = activityFocused) {
                Text(stringResource(R.string.practice_switch_scan))
            }
        }
    }
}

private fun practiceLabel(trial: PracticeTrial) = when (trial) {
    PracticeTrial.THUMB_INDEX -> R.string.practice_trial_thumb_index
    PracticeTrial.PALM_TILTS -> R.string.practice_trial_tilts
    PracticeTrial.PERSONAL_MOVEMENT -> R.string.practice_trial_teach
    PracticeTrial.ISOLATED_TIP -> R.string.practice_trial_tip
}

private fun practiceHelp(trial: PracticeTrial) = when (trial) {
    PracticeTrial.THUMB_INDEX -> R.string.practice_trial_thumb_index_help
    PracticeTrial.PALM_TILTS -> R.string.practice_trial_tilts_help
    PracticeTrial.PERSONAL_MOVEMENT -> R.string.practice_trial_teach_help
    PracticeTrial.ISOLATED_TIP -> R.string.practice_trial_tip_help
}

private fun practiceFeedback(feedback: PracticeFeedback) = when (feedback) {
    PracticeFeedback.SHOW_HAND -> R.string.practice_feedback_show_hand
    PracticeFeedback.AMBIGUOUS -> R.string.practice_feedback_ambiguous
    PracticeFeedback.STALE -> R.string.practice_feedback_stale
    PracticeFeedback.OPEN -> R.string.practice_feedback_open
    PracticeFeedback.CONTACT -> R.string.practice_feedback_contact
    PracticeFeedback.RELEASE -> R.string.practice_feedback_release
    PracticeFeedback.THUMB_INDEX -> R.string.practice_feedback_thumb_index
    PracticeFeedback.NEUTRAL -> R.string.practice_feedback_neutral
    PracticeFeedback.TILT -> R.string.practice_feedback_tilt
    PracticeFeedback.LEFT -> R.string.practice_feedback_left
    PracticeFeedback.RIGHT -> R.string.practice_feedback_right
    PracticeFeedback.ACQUIRE_TIP -> R.string.practice_feedback_acquire_tip
    PracticeFeedback.ISOLATE_TIP -> R.string.practice_feedback_isolate_tip
    PracticeFeedback.AIM_TIP -> R.string.practice_feedback_aim_tip
    PracticeFeedback.PREVIEW -> R.string.practice_feedback_preview
    PracticeFeedback.SELECTED -> R.string.practice_feedback_selected
    PracticeFeedback.TEACH_READY -> R.string.practice_feedback_teach_ready
    PracticeFeedback.COUNTDOWN -> R.string.practice_feedback_countdown
    PracticeFeedback.RECORDING -> R.string.practice_feedback_recording
    PracticeFeedback.EXAMPLE_SAVED -> R.string.practice_feedback_example_saved
    PracticeFeedback.RECORDING_REJECTED -> R.string.practice_feedback_recording_rejected
    PracticeFeedback.MATCH -> R.string.practice_feedback_match
    PracticeFeedback.NO_MATCH -> R.string.practice_feedback_no_match
}
