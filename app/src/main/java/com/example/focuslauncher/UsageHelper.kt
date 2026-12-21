package com.example.focuslauncher

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.util.Calendar

object UsageHelper {

    /** Foreground time per package since local midnight, plus the app on screen right now. */
    data class Snapshot(val totals: Map<String, Long>, val foreground: String?)

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /**
     * Adds up how long each app was in the foreground today, from the usage event log.
     * Events are tracked per activity, so moving between screens inside one app is handled.
     */
    @Suppress("DEPRECATION")
    fun snapshot(context: Context): Snapshot {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(startOfToday(), now)
        val event = UsageEvents.Event()

        val totals = HashMap<String, Long>()
        val open = HashMap<String, Long>() // "package/activity" -> time it came to the foreground

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            val key = pkg + "/" + (event.className ?: "")
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> open[key] = event.timeStamp
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    val start = open.remove(key)
                    if (start != null) {
                        totals[pkg] = (totals[pkg] ?: 0L) + (event.timeStamp - start)
                    }
                }
            }
        }

        // Only the most recently opened activity is really on screen; older open entries
        // are stale (for example an app that was force-stopped), so they are ignored.
        var foreground: String? = null
        val latest = open.maxByOrNull { it.value }
        if (latest != null) {
            val pkg = latest.key.substringBefore('/')
            totals[pkg] = (totals[pkg] ?: 0L) + (now - latest.value)
            foreground = pkg
        }
        return Snapshot(totals, foreground)
    }
}
