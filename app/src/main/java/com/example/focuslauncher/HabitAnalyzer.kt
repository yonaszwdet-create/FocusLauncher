package com.example.focuslauncher

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/**
 * Looks at the last 7 days of usage and finds bad habits, for one app (onlyPkg) or all apps. Everything runs on the phone,
 * with fixed rules, and no data leaves the device.
 *
 * Habits it looks for:
 *  - heavy use: more than 60 minutes a day on average
 *  - compulsive checking: 50 or more opens a day, with at least 20 minutes of use
 *  - night use: 10 or more minutes a day between 23:00 and 05:00
 */
object HabitAnalyzer {

    data class Insight(
        val pkg: String,
        val label: String,
        val avgMin: Int,
        val opensPerDay: Int,
        val nightMin: Int,
        val reasons: List<String>,
        val suggestedLimit: Int
    )

    private const val HOUR = 60L * 60 * 1000
    private const val DAY = 24 * HOUR

    private const val HEAVY_MIN = 60
    private const val COMPULSIVE_OPENS = 50
    private const val COMPULSIVE_MIN = 20
    private const val NIGHT_MIN = 10

    @Suppress("DEPRECATION")
    fun analyze(
        context: Context,
        onlyPkg: String? = null,
        filter: ((String) -> Boolean)? = null,
        includeAll: Boolean = false
    ): List<Insight> {
        if (!UsageHelper.hasUsageAccess(context)) return emptyList()

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val todayStart = UsageHelper.startOfToday()
        val from = todayStart - 6 * DAY

        val events = usm.queryEvents(from, now)
        val event = UsageEvents.Event()

        val total = HashMap<String, Long>()
        val night = HashMap<String, Long>()
        val opens = HashMap<String, Int>()
        val open = HashMap<String, Long>()
        var lastForeground: String? = null
        var firstEvent = now

        fun add(pkg: String, start: Long, end: Long) {
            if (end <= start) return
            total[pkg] = (total[pkg] ?: 0L) + (end - start)
            // Night windows run from 23:00 to 05:00 and touch every day in the period.
            for (k in 0..7) {
                val dayStart = from + k * DAY
                val w0 = dayStart - HOUR
                val w1 = dayStart + 5 * HOUR
                val overlap = minOf(end, w1) - maxOf(start, w0)
                if (overlap > 0) night[pkg] = (night[pkg] ?: 0L) + overlap
            }
        }

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            if (event.timeStamp < firstEvent) firstEvent = event.timeStamp
            val key = pkg + "/" + (event.className ?: "")
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    open[key] = event.timeStamp
                    if (pkg != lastForeground) opens[pkg] = (opens[pkg] ?: 0) + 1
                    lastForeground = pkg
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    val start = open.remove(key)
                    if (start != null) add(pkg, start, event.timeStamp)
                }
            }
        }
        open.maxByOrNull { it.value }?.let { add(it.key.substringBefore('/'), it.value, now) }

        // Number of days the phone has data for (1 to 7), so a new install is not averaged down.
        val days = (((now - maxOf(from, firstEvent)) + DAY - 1) / DAY).toInt().coerceIn(1, 7)

        val pm = context.packageManager
        val homePkg = pm.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName

        val result = ArrayList<Insight>()
        for ((pkg, totalMs) in total) {
            if (onlyPkg != null && pkg != onlyPkg) continue
            if (filter != null && !filter(pkg)) continue
            if (pkg == context.packageName || pkg == homePkg) continue
            if (pm.getLaunchIntentForPackage(pkg) == null) continue
            val info = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Exception) {
                continue
            }
            val isSystem = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
            if (isSystem && onlyPkg == null && filter == null) continue

            val avgMin = (totalMs / days / 60_000L).toInt()
            val opensPerDay = (opens[pkg] ?: 0) / days
            val nightMin = ((night[pkg] ?: 0L) / days / 60_000L).toInt()

            val reasons = ArrayList<String>()
            var limit = Int.MAX_VALUE
            if (avgMin >= HEAVY_MIN) {
                reasons.add("heavy use")
                limit = minOf(limit, avgMin * 70 / 100)
            }
            if (opensPerDay >= COMPULSIVE_OPENS && avgMin >= COMPULSIVE_MIN) {
                reasons.add("checks it $opensPerDay times a day")
                limit = minOf(limit, avgMin * 60 / 100)
            }
            if (nightMin >= NIGHT_MIN) {
                reasons.add("used at night")
                limit = minOf(limit, avgMin * 90 / 100)
            }
            val label = pm.getApplicationLabel(info).toString()
            if (reasons.isEmpty()) {
                // For a single app, still report the numbers, with no suggested limit.
                if (onlyPkg != null || includeAll) {
                    result.add(Insight(pkg, label, avgMin, opensPerDay, nightMin, reasons, 0))
                }
                continue
            }

            val rounded = (((limit + 2) / 5) * 5).coerceAtLeast(15)
            result.add(Insight(pkg, label, avgMin, opensPerDay, nightMin, reasons, rounded))
        }

        // The chosen app has no recorded use at all.
        if (onlyPkg != null && result.isEmpty()) {
            val label = try {
                pm.getApplicationLabel(pm.getApplicationInfo(onlyPkg, 0)).toString()
            } catch (_: Exception) {
                onlyPkg
            }
            result.add(Insight(onlyPkg, label, 0, 0, 0, emptyList(), 0))
        }
        return result.sortedByDescending { it.avgMin }
    }

    data class DetoxReport(
        val apps: List<Insight>,
        val totalMin: Int,
        val totalOpens: Int,
        val nightMin: Int,
        val habits: List<String>,
        val recommendedDays: Int
    )

    /**
     * Looks at every social media and video app that detox would lock, over the last 7 days,
     * and recommends 7, 14 or 30 days from how heavy the use is.
     */
    fun detoxReport(context: Context, store: LimitStore): DetoxReport {
        val apps = analyze(
            context,
            filter = { DetoxApps.isTarget(context, it) && !store.isDetoxExempt(it) },
            includeAll = true
        ).filter { it.avgMin > 0 }

        val totalMin = apps.sumOf { it.avgMin }
        val totalOpens = apps.sumOf { it.opensPerDay }
        val nightMin = apps.sumOf { it.nightMin }

        val habits = ArrayList<String>()
        if (totalMin >= 120) habits.add("heavy use")
        if (totalOpens >= 100) habits.add("opens apps very often")
        if (nightMin >= 20) habits.add("use at night")

        var level = when {
            totalMin >= 180 -> 2
            totalMin >= 60 -> 1
            else -> 0
        }
        if (totalOpens >= 100) level++
        if (nightMin >= 20) level++
        val days = listOf(7, 14, 30)[level.coerceIn(0, 2)]
        return DetoxReport(apps, totalMin, totalOpens, nightMin, habits, days)
    }
}
