package com.jing.sakura.compose.common

import android.content.Context
import com.jing.sakura.home.PreviewTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class TvPreviewPreferences private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )
    private val _previewEnabled = MutableStateFlow(
        preferences.getBoolean(KEY_PREVIEW_ENABLED, true)
    )
    val previewEnabled: StateFlow<Boolean> = _previewEnabled
    private val _autoEnterPlayer = MutableStateFlow(preferences.getBoolean(KEY_AUTO_ENTER_PLAYER, true))
    val autoEnterPlayer: StateFlow<Boolean> = _autoEnterPlayer
    private val timings = PreviewTimer.entries.associateWith { timer ->
        val saved = preferences.getLong(timer.key, timer.defaultMs)
        MutableStateFlow(if (saved in timer.values) saved else timer.defaultMs)
    }

    internal fun timing(timer: PreviewTimer): StateFlow<Long> = timings.getValue(timer)

    internal fun setTiming(timer: PreviewTimer, ms: Long) {
        val current = timings.getValue(timer)
        if (ms == current.value || ms !in timer.values) return
        preferences.edit().putLong(timer.key, ms).apply()
        current.value = ms
    }

    fun setPreviewEnabled(enabled: Boolean) {
        if (_previewEnabled.value == enabled) return
        preferences.edit().putBoolean(KEY_PREVIEW_ENABLED, enabled).apply()
        _previewEnabled.value = enabled
    }

    fun setAutoEnterPlayer(enabled: Boolean) {
        if (_autoEnterPlayer.value == enabled) return
        preferences.edit().putBoolean(KEY_AUTO_ENTER_PLAYER, enabled).apply()
        _autoEnterPlayer.value = enabled
    }

    companion object {
        private const val PREFERENCES_NAME = "aulama_tv_preferences"
        private const val KEY_PREVIEW_ENABLED = "preview_enabled"
        private const val KEY_AUTO_ENTER_PLAYER = "preview_auto_enter_player"

        @Volatile
        private var instance: TvPreviewPreferences? = null

        fun get(context: Context): TvPreviewPreferences = instance ?: synchronized(this) {
            instance ?: TvPreviewPreferences(context).also { instance = it }
        }
    }
}
