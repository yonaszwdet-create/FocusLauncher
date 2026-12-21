package com.example.focuslauncher

import android.content.Context

/** Stores the daily limit (in minutes) for each app. No entry = no limit. */
class LimitStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("limits", Context.MODE_PRIVATE)

    fun getLimit(pkg: String): Int = prefs.getInt(pkg, 0)

    fun setLimit(pkg: String, minutes: Int) {
        prefs.edit().apply {
            if (minutes <= 0) remove(pkg) else putInt(pkg, minutes)
        }.apply()
    }

    fun all(): Map<String, Int> =
        prefs.all.mapNotNull { (key, value) -> (value as? Int)?.let { key to it } }.toMap()
}
