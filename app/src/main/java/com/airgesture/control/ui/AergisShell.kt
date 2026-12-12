package com.airgesture.control.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airgesture.control.AirRuntime
import com.airgesture.control.BuildConfig
import com.airgesture.control.ControlMode
import com.airgesture.control.ForegroundSafety
import com.airgesture.control.R
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun AergisShell(
    inputEnabled: Boolean = true,
    initialDestination: AergisDestination = AergisDestination.CONTROL,
    onEntering: (AergisDestination) -> Unit = {},
    requestedDestination: AergisDestination? = null,
    onDestinationHandled: () -> Unit = {},
    content: @Composable (AergisDestination, (AergisDestination) -> Unit) -> Unit
) {
    // Keep a String saveable, compatible with the previous shell's selectedName state.
    var routeNames by rememberSaveable { mutableStateOf(initialDestination.name) }
    val navigation = ProductNavigation(routeNames.split('|'))
    val selected = navigation.current
    LaunchedEffect(Unit) { onEntering(selected) }
    val navigate: (AergisDestination) -> Unit = { destination ->
        if (destination != selected) {
            onEntering(destination)
            routeNames = navigation.open(destination).routes.joinToString("|")
        }
    }
    LaunchedEffect(requestedDestination) {
        requestedDestination?.let { destination ->
            onEntering(destination)
            routeNames = navigation.open(destination).routes.joinToString("|")
            onDestinationHandled()
        }
    }
    val back: () -> Unit = {
        val previous = navigation.back()
        onEntering(previous.current)
        routeNames = previous.routes.joinToString("|")
    }
    val screenState = rememberSaveableStateHolder()
    BackHandler(enabled = navigation.canGoBack || !selected.root) { back() }
    val activeRoot = if (selected.root) selected.name else navigation.routes.firstOrNull()
    BoxWithConstraints(Modifier.fillMaxSize().background(AergisColors.Background).safeDrawingPadding()) {
        val showNavigation = selected != AergisDestination.WELCOME
        val useRail = showNavigation && maxWidth >= 600.dp
        Scaffold(
            containerColor = AergisColors.Background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = { if (showNavigation && !useRail) NavigationDock(activeRoot, navigate) }
        ) { insets ->
            Row(Modifier.fillMaxSize().padding(insets)) {
                if (useRail) AergisNavigationRail(activeRoot, navigate)
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (!selected.root && selected != AergisDestination.WELCOME) {
                                TextButton(onClick = back, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(R.string.product_back))
                                }
                                Text(stringResource(selected.label), Modifier.weight(1f),
                                    color = AergisColors.Text, style = MaterialTheme.typography.titleMedium)
                            } else {
                                Box(Modifier.size(32.dp).background(AergisColors.Stage, AergisShapes.Control),
                                    contentAlignment = Alignment.Center) {
                                    AergisMark(Modifier.size(21.dp), AergisColors.Yellow)
                                }
                                Text(stringResource(R.string.ui_brand), Modifier.weight(1f),
                                    style = AergisType.Brand, color = AergisColors.Text)
                                if (selected.root) Text(stringResource(R.string.product_build_short, BuildConfig.CI_NUMBER.takeUnless { it == "unavailable" } ?: BuildConfig.ORIGIN),
                                    modifier = Modifier.testTag("build-identity"),
                                    style = MaterialTheme.typography.labelMedium, color = AergisColors.Muted)
                            }
                        }
                        if (selected != AergisDestination.CONTROL) {
                            ActiveSessionLabel(inputEnabled, onControl = { navigate(AergisDestination.CONTROL) })
                        }
                        screenState.SaveableStateProvider(selected.name) {
                            Box(Modifier.weight(1f)) { content(selected, navigate) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationDock(activeRoot: String?, navigate: (AergisDestination) -> Unit) {
    NavigationBar(
        containerColor = AergisColors.Surface,
        windowInsets = WindowInsets(0, 0, 0, 0)
    ) {
        for (destination in AergisDestination.entries.filter { it.root }) {
            val selected = activeRoot == destination.name
            NavigationBarItem(
                selected = selected,
                onClick = { navigate(destination) },
                icon = { DestinationGlyph(destination, selected) },
                label = { Text(stringResource(destination.label), textAlign = TextAlign.Center) },
                modifier = Modifier.testTag("nav-" + destination.name),
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = AergisColors.Stage,
                    selectedTextColor = AergisColors.Yellow,
                    unselectedTextColor = AergisColors.Muted
                )
            )
        }
    }
}

@Composable
private fun AergisNavigationRail(activeRoot: String?, navigate: (AergisDestination) -> Unit) {
    NavigationRail(containerColor = AergisColors.Surface, windowInsets = WindowInsets(0, 0, 0, 0)) {
        for (destination in AergisDestination.entries.filter { it.root }) {
            val selected = activeRoot == destination.name
            NavigationRailItem(
                selected = selected,
                onClick = { navigate(destination) },
                icon = { DestinationGlyph(destination, selected) },
                label = { Text(stringResource(destination.label), textAlign = TextAlign.Center) },
                modifier = Modifier.testTag("nav-" + destination.name),
                colors = NavigationRailItemDefaults.colors(
                    indicatorColor = AergisColors.Stage,
                    selectedTextColor = AergisColors.Yellow,
                    unselectedTextColor = AergisColors.Muted
                )
            )
        }
    }
}

@Composable
private fun DestinationGlyph(destination: AergisDestination, selected: Boolean) {
    AergisIcon(destination.glyph, Modifier.size(23.dp),
        if (selected) AergisColors.Yellow else AergisColors.Muted)
}

@Composable
private fun ActiveSessionLabel(inputEnabled: Boolean, onControl: () -> Unit) {
    val flow = remember(inputEnabled) {
        AirRuntime.uiState.map { runtime ->
            when {
                !runtime.running -> null
                !inputEnabled -> R.string.product_action_disabled
                runtime.controlMode == ControlMode.PAUSED ||
                    (runtime.controlMode == ControlMode.ARMED &&
                        (runtime.foregroundSafety != ForegroundSafety.SAFE || !runtime.cameraReady ||
                            !runtime.visionReady || runtime.visionError != null)) -> R.string.product_action_paused
                runtime.controlMode == ControlMode.ARMED -> R.string.product_action_armed
                else -> R.string.product_action_disarmed
            }
        }.distinctUntilChanged()
    }
    val label by flow.collectAsStateWithLifecycle(initialValue = null)
    label?.let {
        TextButton(onControl, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.ui_session_summary, stringResource(R.string.ui_capture_on), stringResource(it)),
                color = if (it == R.string.product_action_armed) AergisColors.Success else AergisColors.Purple,
                style = MaterialTheme.typography.labelMedium)
        }
    }
}
