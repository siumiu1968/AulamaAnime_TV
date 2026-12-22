package com.jing.sakura.home

import android.content.Context

internal enum class SupportAudience { NewInstall, Upgrade }
internal enum class WelcomePage { Intro, Mac, Links }

internal class FirstLaunchSupportStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("first_launch_support_notice", Context.MODE_PRIVATE)

    fun pending(): SupportAudience? {
        val info = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0) }
            .getOrNull() ?: return null
        return pendingSupportAudience(
            dismissed = preferences.getBoolean(WELCOME_FINISHED, false),
            legacyNoticeSeen = previousWelcome || preferences.getBoolean("seen", false) ||
                preferences.getBoolean("github_star_dismissed", false),
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = info.lastUpdateTime
        )
    }

    private val previousWelcome get() = preferences.getBoolean("welcome_v4_finished", false) ||
        preferences.getBoolean("welcome_v4_links", false)

    // People who already reached the old download page only need the new introduction.
    val pendingPage get() = when (preferences.getString(PENDING_PAGE, null)) {
        WelcomePage.Links.name -> WelcomePage.Links
        WelcomePage.Mac.name -> WelcomePage.Mac
        WelcomePage.Intro.name -> WelcomePage.Intro
        else -> if (previousWelcome) WelcomePage.Mac else WelcomePage.Intro
    }

    fun rememberPage(page: WelcomePage) {
        preferences.edit().putString(PENDING_PAGE, page.name).apply()
    }

    fun markSeen() {
        preferences.edit().putBoolean(WELCOME_FINISHED, true).remove(PENDING_PAGE).apply()
    }

    // Independent of the welcome notice so existing installations also see the controls once.
    val playerGuidePending get() = !preferences.getBoolean(PLAYER_GUIDE_FINISHED, false)

    fun finishPlayerGuide() {
        preferences.edit().putBoolean(PLAYER_GUIDE_FINISHED, true).apply()
    }

    private companion object {
        // The first guide did not explain how to enable or adjust on-screen comments.
        const val PLAYER_GUIDE_FINISHED = "player_guide_v2_finished"
        const val WELCOME_FINISHED = "welcome_v5_finished"
        const val PENDING_PAGE = "welcome_v5_page"
    }
}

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
