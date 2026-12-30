package com.jing.sakura.compose.screen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.util.Calendar

internal fun scheduleClockKey(clock: Calendar = Calendar.getInstance()) =
    Triple(clock.timeZone.id, clock.get(Calendar.YEAR), clock.get(Calendar.DAY_OF_YEAR))

/** Refresh visible English shelves, including after changing time zone in system settings. */
@Composable
internal fun OnEnglishScheduleClockChange(active: Boolean, onChanged: () -> Unit) {
    val context = LocalContext.current
    val refresh by rememberUpdatedState(onChanged)
    var last by remember { mutableStateOf(scheduleClockKey()) }
    DisposableEffect(context, active) {
        if (!active) return@DisposableEffect onDispose {}
        fun checkClock() {
            val current = scheduleClockKey()
            if (current != last) {
                last = current
                refresh()
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = checkClock()
        }
        val filter = IntentFilter(Intent.ACTION_TIMEZONE_CHANGED).apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        checkClock()
        onDispose { context.unregisterReceiver(receiver) }
    }
}
