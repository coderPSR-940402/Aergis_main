package com.airgesture.control

import android.content.Context

/** Persists validated calibration independently for each pointer anchor, hand and display orientation. */
class PointerCalibrationStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private var cachedEncoded: String? = null
    private var cachedProfile: PointerCalibrationProfile? = null

    fun profile(hand: ControlHandPreference = ControlHandPreference.EITHER, landscape: Boolean = false, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): PointerCalibrationProfile =
        decodedProfile(hand, landscape, anchor) ?: PointerCalibrationProfile.DEFAULT

    fun hasValidProfile(hand: ControlHandPreference = ControlHandPreference.EITHER, landscape: Boolean = false, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): Boolean =
        decodedProfile(hand, landscape, anchor) != null

    fun enabled(hand: ControlHandPreference = ControlHandPreference.EITHER, landscape: Boolean = false, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): Boolean =
        preferences.getBoolean(enabledKey(hand, landscape, anchor), false) && hasValidProfile(hand, landscape, anchor)

    fun activeProfile(hand: ControlHandPreference, landscape: Boolean, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): PointerCalibrationProfile? =
        if (enabled(hand, landscape, anchor)) profile(hand, landscape, anchor) else null

    fun save(profile: PointerCalibrationProfile, hand: ControlHandPreference = ControlHandPreference.EITHER, landscape: Boolean = false, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): Boolean {
        if (!profile.isValid()) return false
        preferences.edit()
            .putString(profileKey(hand, landscape, anchor), PointerCalibrationProfileCodec.encode(profile))
            .putBoolean(enabledKey(hand, landscape, anchor), true)
            .apply()
        AirRuntime.invalidatePendingActions()
        return true
    }

    fun setEnabled(enabled: Boolean, hand: ControlHandPreference = ControlHandPreference.EITHER, landscape: Boolean = false, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): Boolean {
        if (enabled && !hasValidProfile(hand, landscape, anchor)) return false
        preferences.edit().putBoolean(enabledKey(hand, landscape, anchor), enabled).apply()
        AirRuntime.invalidatePendingActions()
        return true
    }

    fun reset(hand: ControlHandPreference = ControlHandPreference.EITHER, landscape: Boolean = false, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP) {
        preferences.edit()
            .remove(profileKey(hand, landscape, anchor))
            .remove(enabledKey(hand, landscape, anchor))
            .apply()
        AirRuntime.invalidatePendingActions()
    }

    private fun decodedProfile(hand: ControlHandPreference, landscape: Boolean, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): PointerCalibrationProfile? {
        val encoded = preferences.getString(profileKey(hand, landscape, anchor), null)
        if (encoded != cachedEncoded) {
            cachedProfile = PointerCalibrationProfileCodec.decode(encoded)
            cachedEncoded = encoded
        }
        return cachedProfile
    }

    // Keep fingertip keys stable. The old palm midpoint profile describes a different reach.
    private fun profileKey(hand: ControlHandPreference, landscape: Boolean, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): String =
        if (anchor == PointerAnchor.INDEX_FINGERTIP && hand == ControlHandPreference.EITHER && !landscape) "pointer_profile"
        else "pointer_profile_${if (anchor == PointerAnchor.PALM_CENTER) "palm_center_" else if (anchor == PointerAnchor.PALM) "palm_mcp9_" else ""}${hand.name.lowercase()}_${if (landscape) "landscape" else "portrait"}"

    private fun enabledKey(hand: ControlHandPreference, landscape: Boolean, anchor: PointerAnchor = PointerAnchor.INDEX_FINGERTIP): String =
        profileKey(hand, landscape, anchor) + "_enabled"

    private companion object {
        const val PREFERENCES_NAME = "aergis_calibration"
    }
}
