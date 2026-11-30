package com.airgesture.control

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager

internal interface ScreenTargetHighlight {
    val isVisible: Boolean
    fun drawnAt(revision: Long): Long?
    fun show(target: Rect, revision: Long = 0L): Boolean
    fun hide()
}

/** Output-only screen-space highlight, independent of the precision pointer. */
internal class TargetHighlightOverlay(context: Context) : ScreenTargetHighlight {
    private val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var attached = false
    private data class Draw(val revision: Long, val timeNs: Long, val visibleBounds: Rect)
    @Volatile private var drawn: Draw? = null
    private var bounds = Rect()
    private var revision = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 215, 64); style = Paint.Style.STROKE
        strokeWidth = 3f * context.resources.displayMetrics.density
    }
    private val view = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            val origin = IntArray(2); getLocationOnScreen(origin)
            val visible = Rect(bounds)
            if (!visible.intersect(Rect(origin[0], origin[1], origin[0] + width, origin[1] + height))) {
                drawn = null
                return
            }
            canvas.drawRect((visible.left-origin[0]).toFloat(), (visible.top-origin[1]).toFloat(),
                (visible.right-origin[0]).toFloat(), (visible.bottom-origin[1]).toFloat(), paint)
            val previous = drawn
            if (previous == null || previous.revision != revision || previous.visibleBounds != visible) {
                drawn = Draw(revision, SystemClock.elapsedRealtimeNanos(), visible)
            }
        }
        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (visibility != VISIBLE) drawn = null
        }
        override fun onDetachedFromWindow() {
            drawn = null
            super.onDetachedFromWindow()
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    override val isVisible: Boolean get() = drawn != null && attached && view.isAttachedToWindow && view.isShown
    override fun drawnAt(revision: Long): Long? = drawn?.takeIf { it.revision == revision }?.timeNs

    override fun show(target: Rect, revision: Long): Boolean {
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        manager.defaultDisplay.getRealMetrics(metrics)
        val clipped = Rect(target)
        if (!clipped.intersect(Rect(0,0,metrics.widthPixels,metrics.heightPixels))) { hide(); return false }
        if (attached && bounds == clipped && this.revision == revision) return true
        drawn = null
        bounds = clipped
        this.revision = revision
        if (!attached) {
            val params = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= 30) {
                    setFitInsetsTypes(0)
                    layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            try { manager.addView(view, params); attached = true } catch (_: RuntimeException) { return false }
        }
        view.invalidate(); return true
    }
    override fun hide() {
        drawn = null
        if (attached) { runCatching { manager.removeViewImmediate(view) }; attached = false }
    }
}
