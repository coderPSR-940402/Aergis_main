package com.airgesture.control

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.Uri
import android.provider.Settings
import android.view.Surface
import android.view.WindowManager

internal data class RotationSettingsSnapshot(val autoRotation: Int, val userRotation: Int)

internal object RotationTogglePolicy {
    fun targetRotation(landscape: Boolean, naturalLandscape: Boolean): Int =
        if (landscape == naturalLandscape) Surface.ROTATION_90 else Surface.ROTATION_0
}

internal class RotationOverrideStore(private val preferences: SharedPreferences) {
    fun active(): RotationSettingsSnapshot? {
        if (!preferences.getBoolean(ACTIVE_KEY, false)) return null
        return RotationSettingsSnapshot(
            preferences.getInt(AUTO_KEY, 0),
            preferences.getInt(USER_KEY, Surface.ROTATION_0)
        )
    }

    fun begin(snapshot: RotationSettingsSnapshot): Boolean =
        preferences.edit()
            .putBoolean(ACTIVE_KEY, true)
            .putInt(AUTO_KEY, snapshot.autoRotation)
            .putInt(USER_KEY, snapshot.userRotation)
            .commit()

    fun clear() {
        preferences.edit()
            .remove(AUTO_KEY)
            .remove(USER_KEY)
            .remove(ACTIVE_KEY)
            .apply()
    }

    companion object {
        private const val PREFERENCES_NAME = "aergis_rotation_override"
        private const val ACTIVE_KEY = "active"
        private const val AUTO_KEY = "auto_rotation"
        private const val USER_KEY = "user_rotation"

        fun forContext(context: Context): RotationOverrideStore =
            RotationOverrideStore(context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE))
    }
}

/** Public Android capabilities only; submission is not proof of visible completion. */
internal class PlatformActions(private val context: Context,
    private val record: (ActionDispatchOutcome) -> Unit = AirRuntime::recordActionDispatchOutcome) {
    fun execute(action: AirAction) {
        val outcome = try {
            val submitted = when (action) {
                AirAction.APP_SEARCH -> launch(Intent(context, AppSearchActivity::class.java))
                AirAction.CALIBRATE_POINTER -> {
                    AirRuntime.controlMode = ControlMode.READY
                    launch(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CALIBRATION)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                AirAction.WEB_SEARCH -> launch(Intent(Intent.ACTION_WEB_SEARCH))
                AirAction.WIFI_CONTROLS -> launch(Intent(Settings.ACTION_WIFI_SETTINGS))
                AirAction.BLUETOOTH_SETTINGS -> launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                AirAction.ROTATION_TOGGLE -> rotate()
                else -> false
            }
            if (submitted) ActionDispatchOutcome.SUBMITTED else ActionDispatchOutcome.PLATFORM_REJECTED
        } catch (_: android.content.ActivityNotFoundException) {
            ActionDispatchOutcome.PLATFORM_UNAVAILABLE
        } catch (_: SecurityException) {
            ActionDispatchOutcome.PLATFORM_REJECTED
        } catch (_: RuntimeException) {
            ActionDispatchOutcome.EXECUTION_FAILED
        }
        record(outcome)
    }
    private fun launch(intent: Intent): Boolean {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
    @Suppress("DEPRECATION")
    private fun rotate(): Boolean {
        if (!Settings.System.canWrite(context)) {
            launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
            return false // Permission screen opening is not a rotation.
        }
        val display = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        val current = display.rotation
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val naturalLandscape = landscape.xor(current == Surface.ROTATION_90 || current == Surface.ROTATION_270)
        val resolver = context.contentResolver
        val store = RotationOverrideStore.forContext(context)
        val active = store.active()
        val targetSnapshot = if (active != null) active else RotationSettingsSnapshot(
            Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0),
            Settings.System.getInt(resolver, Settings.System.USER_ROTATION, current)
        )
        try {
            if (active != null) {
                check(Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, targetSnapshot.autoRotation))
                check(Settings.System.putInt(resolver, Settings.System.USER_ROTATION, targetSnapshot.userRotation))
                store.clear()
            } else {
                check(store.begin(targetSnapshot)) { "Could not save the original rotation settings" }
                check(Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0))
                val target = RotationTogglePolicy.targetRotation(landscape, naturalLandscape)
                check(Settings.System.putInt(resolver, Settings.System.USER_ROTATION, target))
            }
        } catch (failure: RuntimeException) {
            runCatching { Settings.System.putInt(resolver, Settings.System.USER_ROTATION, targetSnapshot.userRotation) }
            runCatching { Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, targetSnapshot.autoRotation) }
            if (active == null) store.clear()
            throw failure
        }
        // Apps with a fixed orientation can override USER_ROTATION.
        return true
    }
}
