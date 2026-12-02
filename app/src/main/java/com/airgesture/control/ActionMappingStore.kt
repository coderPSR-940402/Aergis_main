package com.airgesture.control

import android.content.Context

class ActionMappingStore(context: Context) {
    private val prefs = context.getSharedPreferences("aergis_mappings", Context.MODE_PRIVATE)

    fun pointerEnabled(): Boolean = prefs.getBoolean(KEY_POINTER, true)
    fun setPointerEnabled(enabled: Boolean) = prefs.edit().putBoolean(KEY_POINTER, enabled).apply()

    fun pointerClickingEnabled(): Boolean = prefs.getBoolean("pointer_clicking_enabled", true)
    fun setPointerClickingEnabled(enabled: Boolean) = prefs.edit().putBoolean("pointer_clicking_enabled", enabled).apply()

    fun pointerDraggingEnabled(): Boolean = prefs.getBoolean("pointer_dragging_enabled", false)
    fun setPointerDraggingEnabled(enabled: Boolean) {
        if (pointerDraggingEnabled() == enabled) return
        prefs.edit().putBoolean("pointer_dragging_enabled", enabled).apply()
        AirRuntime.invalidatePendingActions()
    }

    fun gesturesEnabled(): Boolean = prefs.getBoolean(KEY_GESTURES, true)
    fun setGesturesEnabled(enabled: Boolean) = prefs.edit().putBoolean(KEY_GESTURES, enabled).apply()

    fun mapping(action: AirAction): AirAction = runCatching {
        AirAction.valueOf(prefs.getString("map_${action.name}", action.name) ?: action.name)
    }.getOrDefault(action)

    fun setMapping(source: AirAction, target: AirAction) {
        val changed = mapping(source) != target
        prefs.edit().putString("map_${source.name}", target.name).apply()
        if (changed) AirRuntime.invalidatePendingActions()
    }

    fun mapping(gesture: RegisteredGesture): AirAction {
        val fallback = normalizeTarget(gesture, gesture.legacySource?.let(::mapping) ?: gesture.defaultAction)
        val stored = runCatching {
            AirAction.valueOf(prefs.getString("gesture_${gesture.name}", fallback.name) ?: fallback.name)
        }.getOrDefault(fallback)
        return normalizeTarget(gesture, stored)
    }

    fun setMapping(gesture: RegisteredGesture, target: AirAction) {
        val safeTarget = normalizeTarget(gesture, target)
        val changed = mapping(gesture) != safeTarget
        prefs.edit().putString("gesture_${gesture.name}", safeTarget.name).apply()
        if (changed) AirRuntime.invalidatePendingActions()
    }

    internal fun motionMapping(direction: ArmedMotionDirection): AirAction {
        val stored = runCatching {
            prefs.getString(direction.preferenceKey, defaultMotionMapping(direction).name)?.let(AirAction::valueOf)
        }.getOrNull()
        return stored?.takeIf { it in motionActions } ?: AirAction.NONE
    }

    internal fun setMotionMapping(direction: ArmedMotionDirection, target: AirAction) {
        if (target !in motionActions) return
        val changed = motionMapping(direction) != target
        prefs.edit().putString(direction.preferenceKey, target.name).apply()
        if (changed) AirRuntime.invalidatePendingActions()
    }

    internal fun fillUnassigned(bindings: Map<RegisteredGesture, AirAction>) {
        val changes = bindings.filterKeys { mapping(it) == AirAction.NONE }
        if (changes.isEmpty()) return
        // One in-memory preference transaction: the inference thread and listeners
        // must not observe a partially installed navigation configuration.
        val editor = prefs.edit()
        for ((gesture, target) in changes)
            editor.putString("gesture_${gesture.name}", normalizeTarget(gesture, target).name)
        editor.apply()
        AirRuntime.invalidatePendingActions()
    }

    fun tuning(gesture: RegisteredGesture): GestureTuning {
        val key = "tune_${gesture.name}_"
        return runCatching { GestureTuning(
            prefs.getLong(key + "hold", 100L), prefs.getLong(key + "repeat", 700L),
            prefs.getInt(key + "confidence", 65), prefs.getInt(key + "volume", 1),
            prefs.getInt(key + "scroll", 50), prefs.getLong(key + "longPress", 650L)
        ).bounded() }.getOrDefault(GestureTuning())
    }

    fun saveBinding(gesture: RegisteredGesture, target: AirAction, tuning: GestureTuning) {
        val value = tuning.bounded()
        val safeTarget = normalizeTarget(gesture, target)
        val changed = mapping(gesture) != safeTarget || this.tuning(gesture) != value
        val key = "tune_${gesture.name}_"
        prefs.edit().putString("gesture_${gesture.name}", safeTarget.name)
            .putLong(key + "hold", value.holdMs).putLong(key + "repeat", value.repeatDelayMs)
            .putInt(key + "confidence", value.confidencePercent).putInt(key + "volume", value.volumeSteps)
            .putInt(key + "scroll", value.scrollPercent).putLong(key + "longPress", value.longPressMs).apply()
        if (changed) AirRuntime.invalidatePendingActions()
    }

    fun pointerAnchor(): PointerAnchor = runCatching {
        val value = prefs.getString("pointer_anchor", null)
        PointerAnchor.entries.firstOrNull { it.name == value } ?: PointerAnchor.INDEX_FINGERTIP
    }.getOrDefault(PointerAnchor.INDEX_FINGERTIP)

    fun setPointerAnchor(anchor: PointerAnchor) {
        prefs.edit().putString("pointer_anchor", anchor.name).apply()
        AirRuntime.pointerAnchor = anchor
    }

    fun handPreference(): ControlHandPreference = runCatching {
        ControlHandPreference.valueOf(prefs.getString(KEY_HAND_PREF, ControlHandPreference.EITHER.name) ?: ControlHandPreference.EITHER.name)
    }.getOrDefault(ControlHandPreference.EITHER)

    fun setHandPreference(preference: ControlHandPreference) =
        prefs.edit().putString(KEY_HAND_PREF, preference.name).apply()

    private fun normalizeTarget(gesture: RegisteredGesture, target: AirAction): AirAction =
        if (target.isUserMappable && GestureActionPolicy.supportsBinding(gesture, target)) target else gesture.defaultAction

    companion object {
        // These commands require neither a coordinate contact nor a selection confirmation.
        internal val motionActions = listOf(
            AirAction.NONE, AirAction.SCROLL_UP, AirAction.SCROLL_DOWN, AirAction.SWIPE_LEFT, AirAction.SWIPE_RIGHT,
            AirAction.BACK, AirAction.HOME, AirAction.RECENTS, AirAction.NEXT_ITEM, AirAction.PREVIOUS_ITEM,
            AirAction.NOTIFICATIONS, AirAction.QUICK_SETTINGS, AirAction.DISMISS_SHADE,
            AirAction.VOLUME_UP, AirAction.VOLUME_DOWN, AirAction.MEDIA_PLAY_PAUSE, AirAction.MEDIA_NEXT,
            AirAction.MEDIA_PREVIOUS, AirAction.PAUSE_CONTROL
        )

        internal fun defaultMotionMapping(direction: ArmedMotionDirection): AirAction = when (direction) {
            ArmedMotionDirection.LEFT -> AirAction.SWIPE_LEFT
            ArmedMotionDirection.RIGHT -> AirAction.SWIPE_RIGHT
            ArmedMotionDirection.UP -> AirAction.SCROLL_UP
            ArmedMotionDirection.DOWN -> AirAction.SCROLL_DOWN
        }

        private const val KEY_POINTER = "pointer_enabled"
        private const val KEY_GESTURES = "gestures_enabled"
        private const val KEY_HAND_PREF = "hand_preference"
    }
}
