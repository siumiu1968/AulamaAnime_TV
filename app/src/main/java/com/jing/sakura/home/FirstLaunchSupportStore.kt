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
            dismissed = preferences.getBoolean(STAR_DISMISSED, false),
            legacyNoticeSeen = preferences.getBoolean("seen", false),
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = info.lastUpdateTime
        )
    }

    fun markSeen() {
        preferences.edit().putBoolean(STAR_DISMISSED, true).apply()
    }

    private companion object {
        // The old welcome notice used "seen". The Star request is shown once across upgrades.
        const val STAR_DISMISSED = "github_star_dismissed"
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
