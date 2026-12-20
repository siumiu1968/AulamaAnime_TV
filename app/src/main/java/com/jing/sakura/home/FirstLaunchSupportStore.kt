package com.jing.sakura.home

import android.content.Context

internal enum class SupportAudience { NewInstall, Upgrade }

internal class FirstLaunchSupportStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("first_launch_support_notice", Context.MODE_PRIVATE)

    fun pending(): SupportAudience? {
        val info = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0) }
            .getOrNull() ?: return null
        return pendingSupportAudience(
            dismissed = preferences.getBoolean(WELCOME_FINISHED, false),
            legacyNoticeSeen = preferences.getBoolean("seen", false) || preferences.getBoolean("github_star_dismissed", false),
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = info.lastUpdateTime
        )
    }

    val pendingLinks get() = preferences.getBoolean(LINKS_PENDING, false)

    fun markLinksPending() {
        preferences.edit().putBoolean(LINKS_PENDING, true).apply()
    }

    fun markSeen() {
        preferences.edit().putBoolean(WELCOME_FINISHED, true).remove(LINKS_PENDING).apply()
    }

    // Independent of the welcome notice so existing installations also see the controls once.
    val playerGuidePending get() = !preferences.getBoolean(PLAYER_GUIDE_FINISHED, false)

    fun finishPlayerGuide() {
        preferences.edit().putBoolean(PLAYER_GUIDE_FINISHED, true).apply()
    }

    private companion object {
        const val PLAYER_GUIDE_FINISHED = "player_guide_v1_finished"
        const val WELCOME_FINISHED = "welcome_v4_finished"
        const val LINKS_PENDING = "welcome_v4_links"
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
