package com.example.focuslauncher

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Backup blocker. The launcher already hides apps that are over their limit, but an app can
 * still be opened from Recents, a notification or another launcher, or can pass its limit
 * while it is open. This service checks the foreground app and sends the user Home when
 * the daily limit has been reached.
 */
class BlockerService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: LimitStore

    private val delayedCheck = Runnable { check() }

    private val ticker = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = LimitStore(this)
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // Usage events are written a moment after the window opens, so check shortly after.
        handler.removeCallbacks(delayedCheck)
        handler.postDelayed(delayedCheck, 600)
    }

    private fun check() {
        if (!UsageHelper.hasUsageAccess(this)) return
        val snapshot = UsageHelper.snapshot(this)
        val pkg = snapshot.foreground ?: return
        if (pkg == packageName) return

        val limitMinutes = store.getLimit(pkg)
        if (limitMinutes <= 0) return

        val usedMs = snapshot.totals[pkg] ?: 0L
        if (usedMs >= limitMinutes * 60_000L) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            Toast.makeText(this, "Daily limit reached", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(delayedCheck)
        super.onDestroy()
    }
}
