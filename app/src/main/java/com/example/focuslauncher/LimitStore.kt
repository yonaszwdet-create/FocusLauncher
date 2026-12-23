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

    /** True from the first moment of the start day until the end of the last day. */
    fun detoxActive(): Boolean {
        val now = System.currentTimeMillis()
        return now >= meta.getLong("detoxStart", 0L) && now < detoxEnd()
    }

    /** The start of a detox that was set up for a later date, or 0. */
    fun detoxScheduledStart(): Long {
        val start = meta.getLong("detoxStart", 0L)
        return if (start > System.currentTimeMillis() && detoxEnd() > start) start else 0L
    }

    /** Detox is on, and today's hours (if set) include this moment. */
    fun detoxBlockingNow(): Boolean = detoxActive() && scheduleActive("detox", checkDates = false)

    fun detoxDays(): Int = meta.getInt("detoxDays", 0)

    /** Starts today and lasts [days] full calendar days, ending at midnight. */
    fun startDetox(days: Int) {
        val today = UsageHelper.startOfToday()
        val last = java.util.Calendar.getInstance().apply {
            timeInMillis = today
            add(java.util.Calendar.DAY_OF_YEAR, days - 1)
        }.timeInMillis
        startDetoxRange(today, last)
    }

    /** Detox from the start of [startDay] to the end of [endDay] (both are start-of-day times). */
    fun startDetoxRange(startDay: Long, endDay: Long) {
        val end = java.util.Calendar.getInstance().apply {
            timeInMillis = maxOf(startDay, endDay)
            add(java.util.Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val days = Math.round((end - startDay) / (24.0 * 60 * 60 * 1000)).toInt().coerceAtLeast(1)
        meta.edit()
            .putLong("detoxStart", startDay)
            .putLong("detoxEnd", end)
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

    /** Warn when the adult content filter (Private DNS) is not on. */
    var dnsGuard: Boolean
        get() = meta.getBoolean("dnsGuard", false)
        set(value) = meta.edit().putBoolean("dnsGuard", value).apply()

    // ---- PIN lock ----

    fun hasPin(): Boolean = meta.contains("pinHash")

    private fun hashPin(salt: String, pin: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest((salt + pin).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun setPin(pin: String) {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        val salt = bytes.joinToString("") { "%02x".format(it) }
        meta.edit()
            .putString("pinSalt", salt)
            .putString("pinHash", hashPin(salt, pin))
            .putInt("pinFails", 0)
            .putLong("pinLockUntil", 0L)
            .apply()
    }

    fun checkPin(pin: String): Boolean {
        val salt = meta.getString("pinSalt", null) ?: return false
        val ok = hashPin(salt, pin) == meta.getString("pinHash", null)
        if (ok) meta.edit().putInt("pinFails", 0).apply()
        return ok
    }

    fun clearPin() {
        meta.edit().remove("pinHash").remove("pinSalt").putInt("pinFails", 0).apply()
    }

    fun pinLockedUntil(): Long = meta.getLong("pinLockUntil", 0L)

    /** After every 5 wrong tries, entering a PIN is paused for longer each time. */
    fun registerFailedPin() {
        val fails = meta.getInt("pinFails", 0) + 1
        val editor = meta.edit().putInt("pinFails", fails)
        if (fails % 5 == 0) {
            editor.putLong("pinLockUntil", System.currentTimeMillis() + 30_000L * (fails / 5))
        }
        editor.apply()
    }

    // ---- Schedules: hours of the day and dates ----

    data class Schedule(
        val hoursOn: Boolean,
        val fromMin: Int,
        val toMin: Int,
        val datesOn: Boolean,
        val startDay: Long,
        val endDay: Long
    )

    fun schedule(key: String): Schedule {
        val today = UsageHelper.startOfToday()
        return Schedule(
            meta.getBoolean("sch_${key}_hoursOn", false),
            meta.getInt("sch_${key}_from", 8 * 60),
            meta.getInt("sch_${key}_to", 17 * 60),
            meta.getBoolean("sch_${key}_datesOn", false),
            meta.getLong("sch_${key}_start", today),
            meta.getLong("sch_${key}_end", today + 6 * 24L * 60 * 60 * 1000)
        )
    }

    fun saveSchedule(key: String, s: Schedule) {
        meta.edit()
            .putBoolean("sch_${key}_hoursOn", s.hoursOn)
            .putInt("sch_${key}_from", s.fromMin)
            .putInt("sch_${key}_to", s.toMin)
            .putBoolean("sch_${key}_datesOn", s.datesOn)
            .putLong("sch_${key}_start", s.startDay)
            .putLong("sch_${key}_end", s.endDay)
            .apply()
    }

    /**
     * True if blocking should happen right now: today is inside the date range (when dates are
     * on) and the time of day is inside the hours (when hours are on). Hours can run past
     * midnight, for example 22:00 to 06:00.
     */
    fun scheduleActive(key: String, checkDates: Boolean = true): Boolean {
        val s = schedule(key)
        val halfDay = 12L * 60 * 60 * 1000
        if (checkDates && s.datesOn) {
            val today = UsageHelper.startOfToday()
            if (today < s.startDay - halfDay || today > s.endDay + halfDay) return false
        }
        if (s.hoursOn && s.fromMin != s.toMin) {
            val cal = java.util.Calendar.getInstance()
            val m = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
            val inside = if (s.fromMin < s.toMin) {
                m >= s.fromMin && m < s.toMin
            } else {
                m >= s.fromMin || m < s.toMin
            }
            if (!inside) return false
        }
        return true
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
