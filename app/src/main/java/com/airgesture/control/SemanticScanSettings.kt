package com.airgesture.control

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.airgesture.control.ui.AergisButton
import com.airgesture.control.ui.AergisPanel
import com.airgesture.control.ui.AergisSettingRow

internal enum class SemanticScanPace(val intervalMs: Long, val label: Int) {
    FAST(800, R.string.semantic_scan_fast),
    MEDIUM(1300, R.string.semantic_scan_medium),
    SLOW(2000, R.string.semantic_scan_slow)
}

internal data class SemanticScanConfig(val enabled: Boolean = false, val pace: SemanticScanPace = SemanticScanPace.MEDIUM)

internal class SemanticScanStore(context: Context) {
    private val prefs = context.getSharedPreferences("aergis_semantic_scan", Context.MODE_PRIVATE)

    fun read() = SemanticScanConfig(prefs.getBoolean("enabled", false),
        SemanticScanPace.entries.firstOrNull { it.name == prefs.getString("pace", null) } ?: SemanticScanPace.MEDIUM)

    fun write(config: SemanticScanConfig) {
        if (config == read()) return
        // Revoke old action, target, and exposure authority on either preference change.
        AirRuntime.invalidatePendingActions()
        prefs.edit().putBoolean("enabled", config.enabled).putString("pace", config.pace.name).apply()
    }

    fun register(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun unregister(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
}

@Composable
internal fun SemanticScanSettingsPanel() {
    val context = LocalContext.current
    val store = remember(context) { SemanticScanStore(context) }
    var config by remember(store) { mutableStateOf(store.read()) }
    fun change(updated: SemanticScanConfig) {
        store.write(updated)
        config = updated
    }
    AergisPanel {
        AergisSettingRow(stringResource(R.string.semantic_scan_title), stringResource(R.string.semantic_scan_help),
            config.enabled) { change(config.copy(enabled = it)) }
        if (config.enabled) {
            Text(stringResource(R.string.semantic_scan_pace))
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pace in SemanticScanPace.entries) {
                    val chosen = pace == config.pace
                    AergisButton({ change(config.copy(pace = pace)) },
                        Modifier.weight(1f).semantics { selected = chosen }, primary = chosen) {
                        Text(stringResource(pace.label))
                    }
                }
            }
            Text(stringResource(R.string.semantic_scan_compatibility))
        }
    }
}
