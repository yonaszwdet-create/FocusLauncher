package com.example.focuslauncher

import android.content.Context

object SmartLimits {

    /**
     * Once a day, re-checks each app that has smart limit turned on. The apps are analyzed one
     * at a time, each from its own last 7 days. Call from a background thread.
     */
    fun runIfDue(context: Context, store: LimitStore) {
        val today = UsageHelper.startOfToday()
        val apps = store.smartApps()
        if (apps.isEmpty() || store.lastRun == today) return
        for (pkg in apps.toList()) {
            val insight = HabitAnalyzer.analyze(context, pkg).firstOrNull() ?: continue
            if (insight.suggestedLimit > 0 && store.isAuto(pkg)) {
                store.setAutoLimit(pkg, insight.suggestedLimit)
            }
        }
        store.lastRun = today
    }
}
