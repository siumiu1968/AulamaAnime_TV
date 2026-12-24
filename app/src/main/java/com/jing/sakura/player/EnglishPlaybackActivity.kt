package com.jing.sakura.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import com.jing.sakura.CinemaActivity

/** Opt-in external player. No account tokens, JS bridge, custom headers or direct video URLs. */
class EnglishPlaybackActivity : CinemaActivity() {
    private var player: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (!embed.matches(url)) return finish()
        val view = try {
            RemotePlayerView(this)
        } catch (_: RuntimeException) {
            return unavailable()
        }
        player = view
        view.setBackgroundColor(Color.BLACK)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.webViewClient = object : WebViewClient() {
            @Deprecated("For Android 5 and 6")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = true

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame || request.url.scheme != "https"

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame || request.url.toString() == url) unavailable()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (request.isForMainFrame || request.url.toString() == url) unavailable()
            }
        }
        setContentView(view)
        view.keepScreenOn = true
        view.requestFocus()
        view.loadDataWithBaseURL("https://appassets.androidplatform.net/", """
            <!doctype html><html lang="en"><head><meta name="viewport" content="width=device-width">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; frame-src https://megaplay.buzz">
            <style>body{background:black;margin:0}iframe{display:block;border:0;width:100vw;height:100vh}</style></head>
            <body><iframe title="English subtitles"
              allowfullscreen src="$url"></iframe></body></html>
        """.trimIndent(), "text/html", "UTF-8", null)
    }

    private fun unavailable() {
        release()
        setContentView(TextView(this).apply {
            setBackgroundColor(Color.BLACK)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 20f
            text = "English subtitles unavailable. Press Back to choose another source."
        })
    }

    private fun release() {
        val view = player ?: return
        player = null
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
        view.destroy()
    }

    override fun onPause() {
        player?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        player?.onResume()
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "embed"
        private val embed = Regex("""https://megaplay\.buzz/stream/(mal|ani)/[1-9][0-9]{0,8}/[1-9][0-9]{0,3}/sub""")
        internal fun intent(context: Context, url: String): Intent =
            Intent(context, EnglishPlaybackActivity::class.java).putExtra(EXTRA_URL, url)
    }
}

/** The provider uses touch controls. Let a TV remote reach the subtitle and skip buttons. */
private class RemotePlayerView(context: Context) : WebView(context) {
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private var xPos = 0.5f
    private var yPos = 0.5f
    private var visible = false
    private val hide = Runnable { visible = false; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!visible) return
        dot.color = Color.BLACK
        canvas.drawCircle(width * xPos, height * yPos, 8f * resources.displayMetrics.density, dot)
        dot.color = Color.WHITE
        canvas.drawCircle(width * xPos, height * yPos, 6f * resources.displayMetrics.density, dot)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val move = if (event.repeatCount > 4) .05f else .025f
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) xPos = (xPos - move).coerceAtLeast(.01f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) xPos = (xPos + move).coerceAtMost(.99f)
            KeyEvent.KEYCODE_DPAD_UP -> if (down) yPos = (yPos - move).coerceAtLeast(.01f)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) yPos = (yPos + move).coerceAtMost(.99f)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (down && event.repeatCount == 0) {
                    pointer(MotionEvent.ACTION_DOWN)
                    pointer(MotionEvent.ACTION_UP)
                }
                return true
            }
            else -> return super.dispatchKeyEvent(event)
        }
        if (down) {
            visible = true
            pointer(MotionEvent.ACTION_HOVER_MOVE)
            invalidate()
            removeCallbacks(hide)
            postDelayed(hide, 3500)
        }
        return true
    }

    private fun pointer(action: Int) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, width * xPos, height * yPos, 0)
        if (action == MotionEvent.ACTION_HOVER_MOVE) {
            event.source = InputDevice.SOURCE_MOUSE
            dispatchGenericMotionEvent(event)
        } else {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            dispatchTouchEvent(event)
        }
        event.recycle()
    }
}
