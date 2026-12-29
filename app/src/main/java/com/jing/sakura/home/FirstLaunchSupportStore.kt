package com.jing.sakura.home

import android.content.Context
import com.jing.sakura.update.TvUpdateFiles

internal enum class SupportAudience { NewInstall, Upgrade }
internal enum class GuidePage { Playback, Mac, Links }

internal enum class SetupOrigin(val audience: SupportAudience? = null) {
    NewInstall(SupportAudience.NewInstall), LegacyUpgrade(SupportAudience.Upgrade), Returning, UnknownUpgrade
}

// 1051 was the first 4.0 preview. The public beta and release used 1052 and 1053.
// An external APK update has no receipt. Some 3.x releases never wrote a notice flag.
internal fun setupOrigin(
    firstInstallTime: Long,
    lastUpdateTime: Long,
    previousBuild: Int?,
    hasFourSetup: Boolean,
    legacyNoticeSeen: Boolean
): SetupOrigin? = when {
    hasFourSetup || (previousBuild != null && previousBuild >= 1051) -> SetupOrigin.Returning
    legacyNoticeSeen || previousBuild != null -> SetupOrigin.LegacyUpgrade
    firstInstallTime <= 0L || lastUpdateTime < firstInstallTime -> null
    firstInstallTime == lastUpdateTime -> SetupOrigin.NewInstall
    else -> SetupOrigin.UnknownUpgrade
}

internal class FirstLaunchSupportStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("first_launch_support_notice", Context.MODE_PRIVATE)

    // Persist the original route before 4.1 itself writes any welcome or guide keys.
    // A cold start, including an APK replacement, can then resume an interrupted first run.
    private val origin by lazy {
        val saved = preferences.getString(ORIGIN, null)
        SetupOrigin.entries.firstOrNull { it.name == saved } ?: detectOrigin()?.also {
            preferences.edit().putString(ORIGIN, it.name).apply()
        }
    }

    private fun detectOrigin(): SetupOrigin? {
        val info = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0) }
            .getOrNull() ?: return null
        val updated = info.firstInstallTime > 0L && info.lastUpdateTime > info.firstInstallTime
        return setupOrigin(
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = info.lastUpdateTime,
            previousBuild = if (updated) TvUpdateFiles(appContext).previousBuild(info.lastUpdateTime) else null,
            hasFourSetup = FOUR_SETUP_KEYS.any(preferences::contains) || (updated && hasFourSettings()),
            legacyNoticeSeen = preferences.getBoolean("seen", false) || preferences.getBoolean("github_star_dismissed", false)
        )
    }

    // Language, account and guest settings also existed in 3.x and cannot identify 4.0.
    private fun hasFourSettings(): Boolean {
        val cinema = appContext.getSharedPreferences("cinema", Context.MODE_PRIVATE)
        return FOUR_CINEMA_KEYS.any(cinema::contains) ||
            appContext.getSharedPreferences("aulama_tv_preferences", Context.MODE_PRIVATE)
                .contains("preview_auto_enter_player")
    }

    private val seen get() = preferences.getBoolean(WELCOME_FINISHED, false)
    fun pending(): SupportAudience? = origin?.audience?.takeUnless { seen }
    val updateHintPending get() = origin == SetupOrigin.UnknownUpgrade && !seen

    fun markSeen(skipGuide: Boolean = false) {
        preferences.edit().putBoolean(WELCOME_FINISHED, true).apply {
            if (skipGuide) putBoolean(PLAYER_GUIDE_FINISHED, true).remove(GUIDE_PAGE)
        }.apply()
    }

    val playerGuidePending get() = origin?.audience != null && !preferences.getBoolean(PLAYER_GUIDE_FINISHED, false)

    val pendingGuidePage get() = when (preferences.getString(GUIDE_PAGE, null)) {
        GuidePage.Mac.name -> GuidePage.Mac
        GuidePage.Links.name -> GuidePage.Links
        else -> GuidePage.Playback
    }

    fun rememberGuidePage(page: GuidePage) {
        preferences.edit().putString(GUIDE_PAGE, page.name).apply()
    }

    fun finishPlayerGuide() {
        preferences.edit().putBoolean(PLAYER_GUIDE_FINISHED, true).remove(GUIDE_PAGE).apply()
    }

    private companion object {
        const val ORIGIN = "setup_410_origin"
        const val PLAYER_GUIDE_FINISHED = "player_guide_v2_finished"
        const val GUIDE_PAGE = "player_guide_v2_page"
        const val WELCOME_FINISHED = "welcome_v5_finished"
        val FOUR_SETUP_KEYS = listOf(WELCOME_FINISHED, GUIDE_PAGE, PLAYER_GUIDE_FINISHED, "welcome_v5_page",
            "welcome_v4_finished", "welcome_v4_links", "player_guide_v1_finished")
        val FOUR_CINEMA_KEYS = listOf("effects_v4", "hideStarEntry", "hide_picture_notice", "playback_line",
            "intro_prompt", "outro_prompt")
    }
}
