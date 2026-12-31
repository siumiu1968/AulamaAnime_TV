package com.jing.sakura

import android.app.Activity
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.repo.EnglishSource
import android.content.*
import android.os.*
import androidx.fragment.app.FragmentActivity
import com.jing.sakura.auth.GuestModeStorage
import com.jing.sakura.home.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** A single idle timer for the foreground TV window. A preview is never a user action. */
object TvSession {
    val awake = MutableStateFlow(false)
    val foreground = MutableStateFlow<Activity?>(null)
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var sleeping = false
    private var screenOff = false
    private var playing = false
    private var lastHost: Activity? = null
    private val idle = Runnable { sleeping = true; refresh() }
    private val expiry = Runnable { checkTrial() }
    var onChange: (Boolean) -> Unit = {}

    fun install(context: Context) {
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                screenOff = intent.action == Intent.ACTION_SCREEN_OFF
                sleeping = screenOff || foreground.value !is MainActivity
                if (screenOff) (foreground.value as? com.jing.sakura.player.PlaybackActivity)?.pauseForSleep()
                refresh()
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(receiver, filter)
        }
    }

    fun resume(activity: Activity) {
        foreground.value = activity
        screenOff = (activity.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == false
        // A launcher intent following wake can arrive before the first remote key.
        if (activity is MainActivity && !screenOff) sleeping = false
        if (activity !is MainActivity) MainActivity.markOpeningHandled()
        checkTrial()
        refresh()
    }

    fun pause(activity: Activity) {
        if (foreground.value !== activity) return
        foreground.value = null
        playing = false
        handler.removeCallbacks(expiry)
        refresh()
    }

    fun interact() {
        if (screenOff) return
        if (sleeping) {
            sleeping = false
            checkTrial()
        }
        refresh()
    }

    fun playback(active: Boolean) {
        playing = active
        refresh()
    }

    fun timeoutChanged() = refresh()

    internal fun checkTrial() {
        handler.removeCallbacks(expiry)
        val activity = foreground.value ?: return
        val store = GuestModeStorage(activity)
        if (!store.selected()) return
        val remaining = store.endsAt - System.currentTimeMillis()
        if (remaining > 0L) {
            handler.postDelayed(expiry, remaining)
        } else {
            store.setEnabled(false)
            activity.startActivity(Intent(activity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
    }

    private fun refresh() {
        handler.removeCallbacks(idle)
        val activity = foreground.value
        val active = activity != null && !screenOff && !sleeping
        if (active && !playing) handler.postDelayed(idle, TvOptions.idleMinutes * 60_000L)
        val host = if (active) activity else null
        val hostChanged = host !== lastHost
        if (awake.value == active && !hostChanged) return
        lastHost = host
        awake.value = active
        onChange(active)
    }

    suspend fun awaitActive() { if (!awake.value) awake.first { it } }
}

abstract class CinemaActivity : FragmentActivity() {
    // Keep player XML and system dialogs in the selected app language even on an English TV.
    override fun attachBaseContext(newBase: Context) {
        val language = com.jing.sakura.compose.common.TvLanguagePreferences.get(newBase).language.value
        val config = android.content.res.Configuration(newBase.resources.configuration)
        config.setLocale(java.util.Locale.forLanguageTag(language.storageValue))
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    // Activity calls this for both keys and touch. Playback also reports keys it intercepts.
    override fun onUserInteraction() {
        super.onUserInteraction()
        TvSession.interact()
    }

    @Suppress("DEPRECATION")
    override fun startActivity(intent: Intent) {
        super.startActivity(intent)
        if (intent.component?.packageName == packageName && !TvOptions.simpleMotion)
            overridePendingTransition(R.anim.tv_enter, R.anim.tv_hold)
    }

    override fun finish() {
        super.finish()
        applyFinishTransition()
    }

    @Suppress("DEPRECATION")
    protected open fun applyFinishTransition() {
        if (!TvOptions.simpleMotion) overridePendingTransition(R.anim.tv_hold, R.anim.tv_exit)
    }
}

object TvOptions {
    private val prefs by lazy { SakuraApplication.context.getSharedPreferences("cinema", Context.MODE_PRIVATE) }
    val constrained by lazy {
        Build.VERSION.SDK_INT <= 23 || runCatching {
            (SakuraApplication.context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice
        }.getOrNull() == true
    }
    private val simpleMotionState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean("motion", constrained)) }
    var simpleMotion: Boolean
        get() = simpleMotionState.value
        set(v) { simpleMotionState.value = v; prefs.edit().putBoolean("motion", v).apply() }
    var hidePictureNotice: Boolean
        get() = prefs.getBoolean("hide_picture_notice", false)
        set(value) { prefs.edit().putBoolean("hide_picture_notice", value).apply() }
    private val lineState by lazy {
        androidx.compose.runtime.mutableStateOf(PlaybackLinePreference.fromKey(prefs.getString("playback_line", null)))
    }
    internal var playbackLine: PlaybackLinePreference
        get() = lineState.value
        set(v) { lineState.value = v; prefs.edit().putString("playback_line", v.key).apply() }
    private val englishLineState by lazy {
        androidx.compose.runtime.mutableStateOf(PlaybackLinePreference.fromKey(prefs.getString("playback_line_en", null), english = true))
    }
    internal var englishPlaybackLine: PlaybackLinePreference
        get() = englishLineState.value
        set(v) { englishLineState.value = v; prefs.edit().putString("playback_line_en", v.key).apply() }

    private val englishSubtitleLangState by lazy {
        androidx.compose.runtime.mutableStateOf(
            com.jing.sakura.player.SubtitleLanguageCatalog.normalizePreferenceKey(prefs.getString("english_subtitle_lang", "en"))
        )
    }
    internal var englishSubtitleLanguage: String
        get() = englishSubtitleLangState.value
        set(v) {
            val normalized = com.jing.sakura.player.SubtitleLanguageCatalog.normalizePreferenceKey(v)
            englishSubtitleLangState.value = normalized
            prefs.edit().putString("english_subtitle_lang", normalized).apply()
        }

    internal fun playbackLineFor(sourceId: String) =
        if (sourceId == EnglishSource.ID) englishPlaybackLine else playbackLine

    private val introState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean("intro_prompt", true)) }
    var introPrompt: Boolean
        get() = introState.value
        set(v) { introState.value = v; prefs.edit().putBoolean("intro_prompt", v).apply() }
    private val outroState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean("outro_prompt", true)) }
    var outroPrompt: Boolean
        get() = outroState.value
        set(v) { outroState.value = v; prefs.edit().putBoolean("outro_prompt", v).apply() }
    private val mutedState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean("muted", false)) }
    var muted: Boolean
        get() = mutedState.value
        set(v) { mutedState.value = v; prefs.edit().putBoolean("muted", v).apply() }
    // Start 4.0 with sound on even if a previous build had effects disabled.
    // Only an explicit choice in this version or later overrides that default.
    private const val EFFECTS_KEY = "effects_v4"
    private val effectsState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean(EFFECTS_KEY, true)) }
    var effects: Boolean
        get() = effectsState.value
        set(v) {
            effectsState.value = v
            prefs.edit().putBoolean(EFFECTS_KEY, v).apply()
            TvAudio.refresh()
        }
    private val hideStarState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean("hideStarEntry", false)) }
    var hideStarEntry: Boolean
        get() = hideStarState.value
        set(v) { hideStarState.value = v; prefs.edit().putBoolean("hideStarEntry", v).apply() }
    private val idleState by lazy { androidx.compose.runtime.mutableIntStateOf(prefs.getInt("idle", 10).coerceIn(5, 60)) }
    var idleMinutes: Int
        get() = idleState.intValue
        set(v) {
            idleState.intValue = v.coerceIn(5, 60)
            prefs.edit().putInt("idle", idleState.intValue).apply()
            TvSession.timeoutChanged()
        }
    private val commentsState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean("comments", false)) }
    var comments: Boolean
        get() = commentsState.value
        set(v) { commentsState.value = v; prefs.edit().putBoolean("comments", v).apply() }
    // "comments" predates the English edition. It cannot be used as consent to download a model.
    private val englishCommentsState by lazy { androidx.compose.runtime.mutableStateOf(prefs.getBoolean("comments_en", false)) }
    internal fun commentsFor(english: Boolean) = if (english) englishCommentsState.value else comments
    internal fun setCommentsFor(english: Boolean, enabled: Boolean) {
        if (!english) comments = enabled else {
            englishCommentsState.value = enabled
            prefs.edit().putBoolean("comments_en", enabled).apply()
        }
    }
    private val opacityState by lazy { androidx.compose.runtime.mutableIntStateOf(prefs.getInt("opacity", 85).coerceIn(1, 100)) }
    var opacity: Int
        get() = opacityState.intValue
        set(v) { opacityState.intValue = v; prefs.edit().putInt("opacity", v).apply() }
    private val sizeState by lazy { androidx.compose.runtime.mutableIntStateOf(prefs.getInt("size", 18).coerceIn(14, 22)) }
    var size: Int
        get() = sizeState.intValue
        set(v) { sizeState.intValue = v; prefs.edit().putInt("size", v).apply() }
    private val lanesState by lazy { androidx.compose.runtime.mutableIntStateOf(prefs.getInt("lanes", if (constrained) 3 else 5).coerceIn(1, 8)) }
    var lanes: Int
        get() = lanesState.intValue
        set(v) { lanesState.intValue = v; prefs.edit().putInt("lanes", v).apply() }
}
