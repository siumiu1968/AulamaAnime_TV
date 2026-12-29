package com.jing.sakura.home

import android.content.Context
import com.jing.sakura.update.TvUpdateFiles

internal enum class SupportAudience { NewInstall, Upgrade }
internal enum class GuidePage { Playback, Mac, Links }

internal class FirstLaunchSupportStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("first_launch_support_notice", Context.MODE_PRIVATE)

    fun pending(): SupportAudience? {
        val info = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0) }
            .getOrNull() ?: return null
        val legacy = preferences.getBoolean("seen", false) || preferences.getBoolean("github_star_dismissed", false)
        if (!preferences.getBoolean(MIGRATED_410, false)) {
            val updated = info.firstInstallTime > 0 && info.lastUpdateTime > info.firstInstallTime
            val skip = updated && skipReturningSetup(
                TvUpdateFiles(appContext).previousBuild(info.lastUpdateTime),
                hasCurrentSetup = preferences.contains(WELCOME_FINISHED) || preferences.contains(GUIDE_PAGE) ||
                    preferences.contains(PLAYER_GUIDE_FINISHED) || preferences.contains(LEGACY_WELCOME_PAGE) || pastIntro,
                legacyNoticeSeen = legacy
            )
            // Only auto-dismiss on migration. A fresh 4.1 install can still resume an interrupted guide.
            preferences.edit().putBoolean(MIGRATED_410, true).apply {
                if (skip) putBoolean(WELCOME_FINISHED, true).putBoolean(PLAYER_GUIDE_FINISHED, true)
                    .remove(LEGACY_WELCOME_PAGE).remove(GUIDE_PAGE)
            }.apply()
        }
        return pendingSupportAudience(
            dismissed = preferences.getBoolean(WELCOME_FINISHED, false) || pastIntro,
            legacyNoticeSeen = legacy,
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = info.lastUpdateTime
        )
    }

    // Older previews placed the Mac and QR pages before sign-in. Don't repeat the intro
    // or use those pre-login positions to skip the new playback instructions.
    private val pastIntro get() = preferences.getBoolean("welcome_v4_finished", false) ||
        preferences.getBoolean("welcome_v4_links", false) ||
        preferences.getString(LEGACY_WELCOME_PAGE, null) in listOf("Mac", "Links")

    fun markSeen() {
        preferences.edit().putBoolean(WELCOME_FINISHED, true).remove(LEGACY_WELCOME_PAGE).apply()
    }

    // Independent of the welcome notice so existing installations also see the controls once.
    val playerGuidePending get() = !preferences.getBoolean(PLAYER_GUIDE_FINISHED, false)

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
        const val MIGRATED_410 = "setup_410_checked"
        // The first guide did not explain how to enable or adjust on-screen comments.
        const val PLAYER_GUIDE_FINISHED = "player_guide_v2_finished"
        const val GUIDE_PAGE = "player_guide_v2_page"
        const val WELCOME_FINISHED = "welcome_v5_finished"
        const val LEGACY_WELCOME_PAGE = "welcome_v5_page"
    }
}

// Android does not expose the previous version after a sideload. Prefer the updater's
// receipt. Without it, only offer highlights when the old support notice is the sole marker.
internal fun skipReturningSetup(previousBuild: Int?, hasCurrentSetup: Boolean, legacyNoticeSeen: Boolean) =
    if (previousBuild != null) previousBuild >= 1053 else hasCurrentSetup || !legacyNoticeSeen

internal fun pendingSupportAudience(
    dismissed: Boolean,
    legacyNoticeSeen: Boolean,
    firstInstallTime: Long,
    lastUpdateTime: Long
): SupportAudience? = when {
    dismissed -> null
    legacyNoticeSeen -> SupportAudience.Upgrade
    firstInstallTime <= 0L || lastUpdateTime < firstInstallTime -> null
    firstInstallTime == lastUpdateTime -> SupportAudience.NewInstall
    else -> SupportAudience.Upgrade
}
