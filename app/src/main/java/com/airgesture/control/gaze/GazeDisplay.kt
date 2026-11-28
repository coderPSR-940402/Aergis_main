package com.airgesture.control.gaze

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import kotlin.math.hypot

/** Coordinate context shared by display-space calibration and the live pointer. */
internal data class GazeDisplay(val width: Int, val height: Int, val rotation: Int) {
    private val shortSide = minOf(width, height).toFloat()
    val horizontalScale = width / shortSide
    val verticalScale = height / shortSide

    fun distance(dx: Float, dy: Float): Float = hypot(dx * horizontalScale, dy * verticalScale)

    companion object {
        @Suppress("DEPRECATION")
        fun current(context: Context): GazeDisplay? {
            val display = context.getSystemService(DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val metrics = DisplayMetrics()
            display.getRealMetrics(metrics)
            if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return null
            return GazeDisplay(metrics.widthPixels, metrics.heightPixels, display.rotation)
        }
    }
}
