package com.jing.sakura.player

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
class PlaybackActivity : com.jing.sakura.CinemaActivity() {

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
            context.startActivity(createIntent(context, arg))
        }

        private fun createIntent(context: Context, arg: NavigateToPlayerArg): Intent =
            Intent(context, PlaybackActivity::class.java).putExtra("video", arg)
    }
}
