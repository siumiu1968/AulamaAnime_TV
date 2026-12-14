package com.jing.sakura.auth

import android.content.Context
import java.util.Calendar
import java.util.TimeZone

internal fun trialEnd(install: Long): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).run {
    timeInMillis = install
    add(Calendar.MONTH, 1)
    timeInMillis
}

class GuestModeStorage(context: Context) {
    private val preferences = context.getSharedPreferences("aulama_guest_mode", Context.MODE_PRIVATE)
    private val installedAt: Long by lazy {
        val firstInstall = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
        }.getOrNull()?.takeIf { it > 0 } ?: System.currentTimeMillis()
        val start = minOf(preferences.getLong("installedAt", firstInstall), firstInstall)
        if (preferences.getLong("installedAt", 0) != start) preferences.edit().putLong("installedAt", start).apply()
        start
    }

    val endsAt: Long by lazy { trialEnd(installedAt) }
    private val installKey by lazy {
        preferences.getString("trialKey", null) ?: java.util.UUID.randomUUID().toString()
            .replace("-", "").also { preferences.edit().putString("trialKey", it).apply() }
    }
    internal fun trialHeader(): String? = if (isEnabled()) "v1.$installKey.$installedAt" else null

    fun eligible() = System.currentTimeMillis() < endsAt
    fun selected() = preferences.getBoolean("enabled", false)
    fun isEnabled(): Boolean = selected() && eligible()
    fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("enabled", enabled && eligible()).apply()
    }
}
