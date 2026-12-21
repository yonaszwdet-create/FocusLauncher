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

    /** When on, apps that have a limit are locked from 23:00 to 05:00. */
    var bedtimeOn: Boolean
        get() = meta.getBoolean("bedtime", false)
        set(value) = meta.edit().putBoolean("bedtime", value).apply()

    /** Start of the day (millis) on which smart mode last ran. */
    var lastRun: Long
        get() = meta.getLong("lastRun", 0L)
        set(value) = meta.edit().putLong("lastRun", value).apply()
}
