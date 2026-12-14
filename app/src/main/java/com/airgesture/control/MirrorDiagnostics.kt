package com.airgesture.control

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

@SuppressLint("SetTextI18n", "ClickableViewAccessibility")
internal class MirrorDiagnostics(private val service: AccessibilityService, scope: CoroutineScope) : LinearLayout(service) {
    private val recorder = ContinuousDiagnostics
    private val status = TextView(service).apply { textSize = 12f; gravity = Gravity.CENTER }
    private val toggle = button("Start Diagnostics") {
        if (recorder.active) recorder.stop("user") else recorder.start(service)
    }
    private val saved = LinearLayout(service)
    private val target = TextView(service).apply {
        text = "Tap · hold · drag here"
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(30, 85, 90))
    }

    private fun button(label: String, click: () -> Unit) = Button(service).apply {
        text = label
        isAllCaps = false
        setPadding(0, 0, 0, 0)
        setOnClickListener { click() }
    }

    private fun open(intent: Intent) {
        TestingTools.setMirror(false)
        runCatching { service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { android.widget.Toast.makeText(service, "Unable to open result", android.widget.Toast.LENGTH_LONG).show() }
    }

    init {
        orientation = VERTICAL
        val heightPx = (48 * resources.displayMetrics.density).toInt()
        addView(toggle, LayoutParams(-1, heightPx))
        addView(status, LayoutParams(-1, heightPx / 2))
        addView(target, LayoutParams(-1, heightPx))
        addView(saved, LayoutParams(-1, heightPx))
        saved.visibility = View.GONE
        target.visibility = View.INVISIBLE
        status.setOnClickListener {
            if (recorder.busy || recorder.sessions.isEmpty()) return@setOnClickListener
            val sessions = recorder.sessions
            android.widget.PopupMenu(service, status).apply {
                sessions.forEachIndexed { index, dir ->
                    menu.add(0, index, index, "#${sessions.size - index} · ${dir.name.take(8)}")
                }
                setOnMenuItemClickListener { recorder.select(sessions[it.itemId]); true }
                show()
            }
        }
        saved.addView(button("Replay") {
            recorder.saved?.let { open(Intent(service, EvidenceReplayActivity::class.java).putExtra("session", it.name)) }
        }, LayoutParams(0, -1, 1f))
        saved.addView(button("Export") {
            val file = File(recorder.saved ?: return@button, "bundle.zip")
            val uri = FileProvider.getUriForFile(service, "${service.packageName}.testing-files", file)
            open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Export local ZIP"))
        }, LayoutParams(0, -1, 1f))
        var downX = 0f
        var downY = 0f
        var dragged = false
        var held = false
        var taps = 0
        val slop = android.view.ViewConfiguration.get(service).scaledTouchSlop
        val hold = Runnable {
            held = true
            target.text = "Hold received"
            recorder.event("target", JSONObject().put("phase", "HOLD"))
        }
        target.setOnTouchListener { view, e ->
            val phase = when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    dragged = false
                    held = false
                    view.postDelayed(hold, 500)
                    target.text = "Pressed"
                    "DOWN"
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.hypot(e.x - downX, e.y - downY) > slop) dragged = true
                    if (dragged) {
                        view.removeCallbacks(hold)
                        target.text = "●"
                        target.setPadding((2 * e.x - view.width).toInt(), 0, 0, 0)
                    }
                    "MOVE"
                }
                else -> {
                    view.removeCallbacks(hold)
                    target.setPadding(0, 0, 0, 0)
                    val cancel = e.actionMasked != MotionEvent.ACTION_UP
                    target.text = when {
                        cancel -> "Cancelled"
                        dragged -> "Drag received"
                        held -> "Hold released"
                        else -> { view.performClick(); "Tap ${++taps}" }
                    }
                    if (cancel) "CANCEL" else "UP"
                }
            }
            recorder.event("target", JSONObject().put("phase", phase).put("ui", target.text.toString())
                .put("x", e.rawX).put("y", e.rawY).put("eventUptimeMs", e.eventTime))
            true
        }
        scope.launch {
            while (true) {
                if (!isAttachedToWindow) {
                    delay(200)
                    continue
                }
                val recording = recorder.active
                val seconds = recorder.elapsed / 1000
                toggle.text = if (recording) "● Stop Diagnostics  %d:%02d".format(seconds / 60, seconds % 60) else "Start Diagnostics"
                toggle.isEnabled = recording || !recorder.busy
                status.text = recorder.message.ifEmpty { "Private camera clip · no audio" } +
                    if (!recorder.busy && recorder.sessions.size > 1) " ▾" else ""
                status.setTextColor(if (recording) Color.rgb(255, 175, 120) else Color.WHITE)
                target.visibility = if (recording) View.VISIBLE else if (recorder.saved == null) View.INVISIBLE else View.GONE
                saved.visibility = if (!recording && recorder.saved != null) View.VISIBLE else View.GONE
                for (i in 0 until saved.childCount) saved.getChildAt(i).isEnabled = !recorder.busy
                delay(200)
            }
        }
    }
}
