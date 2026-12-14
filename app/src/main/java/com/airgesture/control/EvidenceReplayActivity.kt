package com.airgesture.control

import android.app.Activity
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File

/** Only the bundled viewer and this session's read-only evidence are reachable. */
class EvidenceReplayActivity : Activity() {
    private var browser: WebView? = null

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("session") ?: return finish()
        if (!id.matches(Regex("[a-f0-9-]{36}"))) return finish()
        val dir = File(filesDir, "continuous/$id")
        val origin = "https://appassets.androidplatform.net/"
        browser = WebView(this).apply {
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val url = request.url
                    return runCatching {
                        require(url.toString().startsWith(origin))
                        when (url.path) {
                            "/replay.html" -> WebResourceResponse("text/html", "UTF-8", assets.open("replay.html"))
                            "/timeline" -> WebResourceResponse("text/plain", "UTF-8", File(dir, "timeline.jsonl").inputStream())
                            "/frame" -> {
                                val offset = url.getQueryParameter("o")!!.toLong()
                                val size = url.getQueryParameter("s")!!.toInt()
                                require(size in 1..8388608 && offset >= 0)
                                val bytes = ByteArray(size)
                                java.io.RandomAccessFile(File(dir, "camera.mkv"), "r").use {
                                    it.seek(offset)
                                    it.readFully(bytes)
                                }
                                WebResourceResponse("image/jpeg", null, bytes.inputStream())
                            }
                            else -> error("Unknown resource")
                        }
                    }.getOrElse { WebResourceResponse("text/plain", "UTF-8", null) }
                }
            }
            loadUrl(origin + "replay.html")
        }
        setContentView(browser)
    }

    override fun onDestroy() {
        browser?.destroy()
        super.onDestroy()
    }
}
