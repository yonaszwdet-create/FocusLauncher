package com.example.focuslauncher

import android.content.Context

object SmartLimits {

    /**
     * Sets a limit for each app with a bad habit. An app that has a limit the user set by hand
     * is left alone. An automatic limit is recalculated, so it goes down when use stays high
     * and goes up again when the habit improves.
     */
    fun apply(insights: List<HabitAnalyzer.Insight>, store: LimitStore) {
        for (insight in insights) {
            val manual = store.getLimit(insight.pkg) > 0 && !store.isAuto(insight.pkg)
            if (!manual) store.setAutoLimit(insight.pkg, insight.suggestedLimit)
        }
    }

    /** Runs the analysis once per day. Call from a background thread. */
    fun runIfDue(context: Context, store: LimitStore) {
        val today = UsageHelper.startOfToday()
        if (!store.smartOn || store.lastRun == today) return
        apply(HabitAnalyzer.analyze(context), store)
        store.lastRun = today
    }
}
