package com.example.focuslauncher

import android.content.Context

/**
 * Stores the daily limit (in minutes) for each app. No entry = no limit.
 * Limits set by smart mode are remembered separately, so they never override a limit
 * the user typed in by hand.
 */
class LimitStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("limits", Context.MODE_PRIVATE)
    private val meta =
        context.applicationContext.getSharedPreferences("meta", Context.MODE_PRIVATE)

    fun getLimit(pkg: String): Int = prefs.getInt(pkg, 0)

    /** A limit typed by the user. It replaces any automatic limit. */
    fun setLimit(pkg: String, minutes: Int) {
        prefs.edit().apply {
            if (minutes <= 0) remove(pkg) else putInt(pkg, minutes)
        }.apply()
        setAuto(pkg, false)
        setSmart(pkg, false)
    }

    /** A limit chosen by smart mode. */
    fun setAutoLimit(pkg: String, minutes: Int) {
        prefs.edit().putInt(pkg, minutes).apply()
        setAuto(pkg, true)
    }

    fun all(): Map<String, Int> =
        prefs.all.mapNotNull { (key, value) -> (value as? Int)?.let { key to it } }.toMap()

    fun isAuto(pkg: String): Boolean =
        (meta.getStringSet("auto", emptySet()) ?: emptySet()).contains(pkg)

    private fun setAuto(pkg: String, auto: Boolean) {
        val set = HashSet(meta.getStringSet("auto", emptySet()) ?: emptySet())
        if (auto) set.add(pkg) else set.remove(pkg)
        meta.edit().putStringSet("auto", set).apply()
    }

    /** Apps whose limit is re-calculated every day from their own usage. */
    fun smartApps(): Set<String> = meta.getStringSet("smartApps", emptySet()) ?: emptySet()

    fun isSmart(pkg: String): Boolean = smartApps().contains(pkg)

    fun setSmart(pkg: String, on: Boolean) {
        val set = HashSet(smartApps())
        if (on) set.add(pkg) else set.remove(pkg)
        meta.edit().putStringSet("smartApps", set).apply()
    }

    // ---- Detox mode: social media and video apps fully locked for a number of days ----

    fun detoxEnd(): Long = meta.getLong("detoxEnd", 0L)

    fun detoxActive(): Boolean = System.currentTimeMillis() < detoxEnd()

    fun detoxDays(): Int = meta.getInt("detoxDays", 0)

    /** Starts today and lasts [days] full calendar days, ending at midnight. */
    fun startDetox(days: Int) {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(java.util.Calendar.DAY_OF_YEAR, days)
        meta.edit()
            .putLong("detoxStart", start)
            .putLong("detoxEnd", cal.timeInMillis)
            .putInt("detoxDays", days)
            .putInt("attTotal", 0)
            .apply()
    }

    fun detoxStart(): Long = meta.getLong("detoxStart", 0L)

    /** Minutes a day spent on the locked apps before the detox started. */
    var detoxBaselineMin: Int
        get() = meta.getInt("detoxBaseline", 0)
        set(value) = meta.edit().putInt("detoxBaseline", value).apply()

    /** Counts a try to open a locked app. */
    fun addDetoxAttempt() {
        val key = "att_" + UsageHelper.startOfToday()
        meta.edit()
            .putInt(key, meta.getInt(key, 0) + 1)
            .putInt("attTotal", meta.getInt("attTotal", 0) + 1)
            .apply()
    }

    fun detoxAttemptsToday(): Int = meta.getInt("att_" + UsageHelper.startOfToday(), 0)

    fun detoxAttemptsTotal(): Int = meta.getInt("attTotal", 0)

    fun stopDetox() {
        meta.edit().putLong("detoxEnd", 0L).apply()
    }

    /** Which day of the detox it is today (1 for the first day). */
    fun detoxDay(): Int {
        val start = meta.getLong("detoxStart", 0L)
        val day = ((System.currentTimeMillis() - start) / (24L * 60 * 60 * 1000)).toInt() + 1
        return day.coerceIn(1, maxOf(1, detoxDays()))
    }

    /** Days left, counting today. */
    fun detoxDaysLeft(): Int = (detoxDays() - detoxDay() + 1).coerceAtLeast(1)

    /** Apps that stay open during detox. Telegram and WhatsApp are allowed by default. */
    private fun exemptSet(): Set<String> {
        if (!meta.getBoolean("exemptInit", false)) {
            meta.edit()
                .putStringSet("exempt", DetoxApps.DEFAULT_EXEMPT)
                .putBoolean("exemptInit", true)
                .apply()
        }
        return meta.getStringSet("exempt", emptySet()) ?: emptySet()
    }

    fun isDetoxExempt(pkg: String): Boolean = exemptSet().contains(pkg)

    fun setDetoxExempt(pkg: String, on: Boolean) {
        val set = HashSet(exemptSet())
        if (on) set.add(pkg) else set.remove(pkg)
        meta.edit().putStringSet("exempt", set).apply()
    }

    // ---- Video-only blocker ----

    var videoBlockOn: Boolean
        get() = meta.getBoolean("videoBlock", false)
        set(value) = meta.edit().putBoolean("videoBlock", value).apply()

    /** key is "fb" (Facebook), "ig" (Instagram) or "yt" (YouTube Shorts). All on by default. */
    fun videoAppOn(key: String): Boolean = meta.getBoolean("video_$key", true)

    fun setVideoApp(key: String, on: Boolean) {
        meta.edit().putBoolean("video_$key", on).apply()
    }

    /** Minutes of video allowed per day across the blocked apps. 0 = no video at all. */
    var videoAllowMin: Int
        get() = meta.getInt("videoAllowMin", 0)
        set(value) = meta.edit().putInt("videoAllowMin", value).apply()

    fun videoUsedMs(): Long = meta.getLong("vu_" + UsageHelper.startOfToday(), 0L)

    fun addVideoUsedMs(ms: Long) {
        val k = "vu_" + UsageHelper.startOfToday()
        meta.edit().putLong(k, meta.getLong(k, 0L) + ms).apply()
    }

    // Facebook test log: the last few screen snapshots, so detection can be tuned.
    var fbDebug: Boolean
        get() = meta.getBoolean("fbDebug", false)
        set(value) = meta.edit().putBoolean("fbDebug", value).apply()

    private fun fbEntries(): List<String> =
        (meta.getString("fbLog", "") ?: "").split('\u0001').filter { it.isNotBlank() }

    fun appendFbLog(entry: String) {
        val list = (fbEntries() + entry).takeLast(5)
        meta.edit().putString("fbLog", list.joinToString("\u0001")).apply()
    }

    fun fbLog(): String = fbEntries().joinToString("\n")

    fun fbLogCount(): Int = fbEntries().size

    fun clearFbLog() {
        meta.edit().remove("fbLog").apply()
    }

    fun addVideoBlock() {
        val k = "vb_" + UsageHelper.startOfToday()
        meta.edit().putInt(k, meta.getInt(k, 0) + 1).apply()
    }

    fun videoBlocksToday(): Int = meta.getInt("vb_" + UsageHelper.startOfToday(), 0)

    /** When on, apps that have a limit are locked from 23:00 to 05:00. */
    var bedtimeOn: Boolean
        get() = meta.getBoolean("bedtime", false)
        set(value) = meta.edit().putBoolean("bedtime", value).apply()

    /** Start of the day (millis) on which smart mode last ran. */
    var lastRun: Long
        get() = meta.getLong("lastRun", 0L)
        set(value) = meta.edit().putLong("lastRun", value).apply()
}
