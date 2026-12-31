package com.jing.sakura.player

import android.app.Activity
import android.app.ActivityOptions
import androidx.activity.result.ActivityResultLauncher
import androidx.core.app.ActivityOptionsCompat
import android.graphics.Bitmap
import android.view.SurfaceView
import android.view.ViewGroup
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import android.widget.FrameLayout
import android.widget.ImageView
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.KeyEvent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import coil.imageLoader
import com.jing.sakura.compose.screen.PlayerReturnOverlay
import com.jing.sakura.compose.screen.showCastNotice
import com.jing.sakura.compose.screen.returnBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.posterImageRequest
import com.jing.sakura.home.TvDisplayDensityPolicy
import kotlin.math.roundToInt

internal enum class PlayerWindowMotion(val enter: Int, val openBehind: Int, val closeBehind: Int, val exit: Int) {
    Episode(R.anim.tv_player_enter, R.anim.tv_player_hold, R.anim.tv_player_hold, R.anim.tv_player_exit),
    Preview(0, 0, R.anim.tv_hold, R.anim.tv_player_fade),
    None(0, 0, 0, 0);

    companion object {
        fun select(previewHandoffId: String?, reduced: Boolean) = when {
            reduced -> None
            previewHandoffId != null -> Preview
            else -> Episode
        }

        fun forLaunch(context: Context, arg: NavigateToPlayerArg) = select(
            arg.previewHandoffId.takeUnless { arg.detailWarm },
            TvOptions.simpleMotion || TvOptions.constrained ||
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
                Settings.Global.getFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f
        )
    }
}

/** Hosts the official Android TV Leanback playback surface and controls. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackActivity : com.jing.sakura.CinemaActivity() {
    private var previewTransfer: PreviewPlaybackTransfer? = null
    private var previewSnapshot: ImageView? = null
    private var outgoingPreview: ImageView? = null
    internal var continuingPreview = false
        private set
    private var previewBitmap: Bitmap? = null
    private var revealingPreview = false
    private var windowMotion = PlayerWindowMotion.None
    private var returning = false
    private var exitSave: Job? = null
    private var closing = false
    private var detailBackdrop: Bitmap? = null
    private var launchCover: ImageView? = null
    private val coverTimeout = Runnable { fadeLaunchCover() }
    private val previewTimeout = Runnable { clearPreviewSnapshot() }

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
            windowMotion = PlayerWindowMotion.forLaunch(this, arg)
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, windowMotion.enter, windowMotion.openBehind)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, windowMotion.closeBehind, windowMotion.exit)
            }
            if (windowMotion == PlayerWindowMotion.Episode) {
                val cover = cachedCover(arg.coverUrl)
                if (savedInstanceState == null && cover != null) showCachedCover(cover)
                if (cover != null && intent.getBooleanExtra(RETURN_TO_DETAIL, false)) {
                    // The detail poster may leave the shared cache during a long episode.
                    lifecycleScope.launch {
                        detailBackdrop = withContext(Dispatchers.Default) { returnBackdrop(cover) }
                    }
                }
            }
            if (savedInstanceState == null && arg.castSender != null) {
                findViewById<FrameLayout>(R.id.playback_root).showCastNotice(
                    arg.castSender, arg.animeName, arg.playlist.getOrNull(arg.playIndex)?.episode.orEmpty()
                )
            }
            previewTransfer = PreviewPlaybackHandoff.claim(arg)
            continuingPreview = previewTransfer != null && !arg.detailWarm
            outgoingPreview = previewTransfer?.outgoingFrame
            if (arg.previewHandoffId != null && !arg.detailWarm && savedInstanceState == null &&
                previewTransfer?.snapshot == null) cachedCover(arg.coverUrl)?.let(::showCachedCover)
            previewTransfer?.snapshot?.let { bitmap ->
                previewBitmap = bitmap
                previewSnapshot = showPlayerImage(bitmap, ImageView.ScaleType.CENTER_CROP).also { frame ->
                    frame.setBackgroundColor(android.graphics.Color.BLACK)
                    frame.doOnPreDraw { frame.postOnAnimation { removeOutgoingPreview() } }
                    // A failed video renderer may never report a frame.
                    frame.postDelayed(previewTimeout, 6_000L)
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

    override fun finish() = finishPlayback(returnToCaller = true)

    // A new cast or a selection on the finale sheet already started another activity.
    internal fun finishForReplacement() = finishPlayback(returnToCaller = false)

    private fun finishPlayback(returnToCaller: Boolean) {
        if (returning || isFinishing || isDestroyed) return
        returning = true
        val player = supportFragmentManager.findFragmentByTag(TAG_PLAYER) as? AnimePlayerFragment
        exitSave = player?.saveBeforeExit()
        // All full-screen players return the same way, including a promoted shelf preview.
        if (!returnToCaller || windowMotion == PlayerWindowMotion.None || !hasWindowFocus() || isChangingConfigurations) {
            finishReturn()
            return
        }
        val root = findViewById<FrameLayout>(R.id.playback_root)
        PlayerReturn.capture(player?.surfaceView, root) { frame ->
            if (isDestroyed || isFinishing) return@capture
            if (!hasWindowFocus() || !root.isAttachedToWindow) {
                finishReturn()
                return@capture
            }
            // Releasing the decoder and resuming Detail can both block the UI thread.
            windowMotion = PlayerWindowMotion.None
            if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            root.addView(PlayerReturnOverlay(this, frame, detailBackdrop, ::finishReturn),
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
    }

    private fun finishReturn() {
        if (closing || isDestroyed || isFinishing) return
        closing = true
        lifecycleScope.launch {
            // Normally committed during the fold. With reduced motion, let Room finish before
            // the shelf resumes, without blocking the UI thread or waiting for the network.
            exitSave?.join()
            if (!isDestroyed && !isFinishing) {
                setResult(RESULT_OK)
                super.finish()
            }
        }
    }

    override fun onStop() {
        if (returning) finishReturn()
        super.onStop()
    }

    // On Android 14+ a legacy finish override would supersede the registered close animation.
    @Suppress("DEPRECATION")
    override fun applyFinishTransition() {
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(windowMotion.closeBehind, windowMotion.exit)
    }

    private fun showPlayerImage(bitmap: Bitmap, scale: ImageView.ScaleType): ImageView =
        ImageView(this).apply {
            scaleType = scale
            setImageBitmap(bitmap)
            isFocusable = false
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also {
            findViewById<FrameLayout>(R.id.playback_root).addView(it, 1,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

    private fun cachedCover(url: String): Bitmap? {
        if (url.isBlank()) return null
        val cache = imageLoader.memoryCache ?: return null
        // Match the detail art and rail keys. Never submit a second request or recycle Coil's bitmap.
        return posterImageRequest(this, url, 1100, 1580).memoryCacheKey?.let { cache[it]?.bitmap }
            ?: posterImageRequest(this, url).memoryCacheKey?.let { cache[it]?.bitmap }
    }

    private fun showCachedCover(bitmap: Bitmap) {
        launchCover = showPlayerImage(bitmap, ImageView.ScaleType.CENTER_CROP).apply {
            setColorFilter(0x8C000000.toInt())
            // Failed loads may never deliver a first frame. Keep the controls accessible.
            postDelayed(coverTimeout, 1400L)
        }
    }

    private fun fadeLaunchCover() {
        val image = launchCover ?: return
        image.removeCallbacks(coverTimeout)
        image.animate().alpha(0f).setDuration(130L).withEndAction { clearLaunchCover() }.start()
    }

    private fun clearLaunchCover() {
        val image = launchCover ?: return
        launchCover = null
        image.removeCallbacks(coverTimeout)
        image.animate().cancel()
        image.setImageDrawable(null)
        (image.parent as? ViewGroup)?.removeView(image)
    }

    internal fun takePreviewPlayer(): PreviewPlaybackTransfer? = previewTransfer.also { previewTransfer = null }

    internal fun onPlaybackFirstFrame(video: SurfaceView?, player: ExoPlayer?, fixedUhd: Boolean) {
        fadeLaunchCover()
        val image = previewSnapshot ?: return
        if (revealingPreview) return
        revealingPreview = true
        val gate = PreviewSurfaceGate(fixedUhd)
        val start = SystemClock.uptimeMillis()
        // A codec's first submission can precede the new surface's final layout.
        // Keep the preview opaque until the next frame on that same geometry.
        fun checkFrame() {
            if (previewSnapshot !== image) return
            val holder = video?.holder
            val bounds = holder?.surfaceFrame?.takeIf { holder.surface.isValid && !video.isLayoutRequested }
            val count = player?.videoDecoderCounters?.run { ensureUpdated(); renderedOutputBufferCount }
            if (!gate.ready(bounds?.width() ?: 0, bounds?.height() ?: 0, count, SystemClock.uptimeMillis() - start)) {
                image.postOnAnimation { checkFrame() }
                return
            }
            if (windowMotion == PlayerWindowMotion.None) clearPreviewSnapshot()
            else image.animate().alpha(0f).setDuration(100L).withEndAction { clearPreviewSnapshot() }.start()
        }
        checkFrame()
    }

    private fun removeOutgoingPreview() {
        outgoingPreview?.removePreviewFrame()
        outgoingPreview = null
    }

    internal fun clearPreviewSnapshot() {
        removeOutgoingPreview()
        previewSnapshot?.let {
            it.removeCallbacks(previewTimeout)
            it.animate().cancel()
            it.removePreviewFrame()
        }
        previewSnapshot = null
        revealingPreview = false
        previewBitmap?.recycle()
        previewBitmap = null
    }

    override fun onDestroy() {
        previewTransfer?.release()
        previewTransfer = null
        clearLaunchCover()
        clearPreviewSnapshot()
        super.onDestroy()
    }

    fun pauseForSleep() {
        (supportFragmentManager.findFragmentByTag(TAG_PLAYER) as? AnimePlayerFragment)?.pauseForSleep()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            (supportFragmentManager.findFragmentByTag(TAG_PLAYER) as? AnimePlayerFragment)?.cancelCenterKeyHold()
        }
    }

    // Override Activity's public hook to consume a held OK before Leanback. The core
    // ComponentActivity override carries a library restriction on its own declaration.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (returning) return true
        if (event.action == KeyEvent.ACTION_DOWN) com.jing.sakura.TvSession.interact()
        val playerFragment = supportFragmentManager.findFragmentByTag(TAG_PLAYER)
            as? AnimePlayerFragment
        if (playerFragment?.handlePlaybackKeyEvent(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private const val TAG_PLAYER = "leanback_player"
        private const val RETURN_TO_DETAIL = "return_to_detail"

        internal fun startFromDetail(context: Context, arg: NavigateToPlayerArg, launcher: ActivityResultLauncher<Intent>) {
            val motion = PlayerWindowMotion.forLaunch(context, arg)
            launcher.launch(createIntent(context, arg).putExtra(RETURN_TO_DETAIL, true),
                ActivityOptionsCompat.makeCustomAnimation(context, motion.enter, motion.openBehind))
        }

        fun startActivity(context: Context, arg: NavigateToPlayerArg) {
            val ticket = com.jing.sakura.compose.common.promotePlayingPreview(context, arg)
            val motion = PlayerWindowMotion.forLaunch(context, ticket)
            try {
                if (context is Activity && ticket.previewHandoffId != null) {
                    PreviewPlaybackHandoff.coverOutgoingWindow(context, ticket)
                }
                // The two-argument overload bypasses CinemaActivity's generic page slide.
                context.startActivity(createIntent(context, ticket),
                    ActivityOptions.makeCustomAnimation(context, motion.enter, motion.openBehind).toBundle())
            } catch (error: RuntimeException) {
                discardPreviewContinuation(ticket)
                throw error
            }
        }

        fun discardPreviewContinuation(arg: NavigateToPlayerArg) {
            PreviewPlaybackHandoff.expire(arg.previewHandoffId)
        }

        private fun createIntent(context: Context, arg: NavigateToPlayerArg): Intent =
            Intent(context, PlaybackActivity::class.java).putExtra("video", arg)
    }
}
