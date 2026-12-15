package com.jing.sakura.player

import android.app.ActivityOptions
import android.graphics.Bitmap
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.KeyEvent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jing.sakura.R
import com.jing.sakura.home.TvDisplayDensityPolicy
import kotlin.math.roundToInt

/** Hosts the official Android TV Leanback playback surface and controls. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackActivity : com.jing.sakura.CinemaActivity() {
    private var previewTransfer: PreviewPlaybackTransfer? = null
    private var previewSnapshot: ImageView? = null
    private var previewBitmap: Bitmap? = null

    // Leanback and XML controls are inflated outside Compose. Scope the same TV
    // scale to this activity, without mutating global resources or the decoder size.
    override fun attachBaseContext(newBase: Context) {
        val metrics = newBase.resources.displayMetrics
        val density = TvDisplayDensityPolicy.effectiveDensity(
            metrics.density, metrics.widthPixels, metrics.heightPixels
        )
        val dpi = (density * DisplayMetrics.DENSITY_DEFAULT).roundToInt()
        val scale = newBase.resources.configuration.fontScale
        val override = Configuration().apply {
            if (dpi != metrics.densityDpi) densityDpi = dpi
            if (scale < 1f) fontScale = TvDisplayDensityPolicy.fontScale(scale)
        }
        super.attachBaseContext(
            if (dpi == metrics.densityDpi && scale >= 1f) newBase
            else newBase.createConfigurationContext(override)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContentView(R.layout.activity_playback)
        @Suppress("DEPRECATION")
        val arg = intent.getSerializableExtra("video") as? NavigateToPlayerArg
        if (arg != null) {
            previewTransfer = PreviewPlaybackHandoff.claim(arg)
            previewTransfer?.snapshot?.let { bitmap ->
                previewBitmap = bitmap
                previewSnapshot = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(bitmap)
                    isFocusable = false
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }.also {
                    findViewById<FrameLayout>(R.id.playback_root).addView(it, 1,
                        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            }
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(
                    R.id.playback_fragment_container,
                    AnimePlayerFragment(),
                    TAG_PLAYER
                )
                .commit()
        }
    }

    internal fun takePreviewPlayer(): PreviewPlaybackTransfer? = previewTransfer.also { previewTransfer = null }

    internal fun onPlaybackFirstFrame() {
        val image = previewSnapshot ?: return
        image.animate().alpha(0f).setDuration(160L).withEndAction { clearPreviewSnapshot() }.start()
    }

    internal fun clearPreviewSnapshot() {
        previewSnapshot?.let {
            it.animate().cancel()
            it.setImageDrawable(null)
            (it.parent as? ViewGroup)?.removeView(it)
        }
        previewSnapshot = null
        previewBitmap?.recycle()
        previewBitmap = null
    }

    override fun onDestroy() {
        previewTransfer?.player?.release()
        previewTransfer = null
        clearPreviewSnapshot()
        super.onDestroy()
    }

    fun pauseForSleep() {
        (supportFragmentManager.findFragmentByTag(TAG_PLAYER) as? AnimePlayerFragment)?.pauseForSleep()
    }

    // Override Activity's public hook to consume a held OK before Leanback. The core
    // ComponentActivity override carries a library restriction on its own declaration.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) com.jing.sakura.TvSession.interact()
        val playerFragment = supportFragmentManager.findFragmentByTag(TAG_PLAYER)
            as? AnimePlayerFragment
        if (playerFragment?.handlePlaybackKeyEvent(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private const val TAG_PLAYER = "leanback_player"

        fun startActivity(context: Context, arg: NavigateToPlayerArg) {
            val intent = createIntent(context, arg)
            if (arg.previewHandoffId == null) context.startActivity(intent)
            else context.startActivity(intent,
                ActivityOptions.makeCustomAnimation(context, 0, 0).toBundle())
        }

        fun discardPreviewContinuation(arg: NavigateToPlayerArg) {
            PreviewPlaybackHandoff.expire(arg.previewHandoffId)
        }

        private fun createIntent(context: Context, arg: NavigateToPlayerArg): Intent =
            Intent(context, PlaybackActivity::class.java).putExtra("video", arg)
    }
}
