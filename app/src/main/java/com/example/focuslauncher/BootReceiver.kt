package com.example.focuslauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

/** Restarts the monitor after the phone reboots, if the permissions are already granted. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (UsageHelper.hasUsageAccess(context) && Settings.canDrawOverlays(context)) {
            try {
                MonitorService.start(context)
            } catch (_: Exception) {
            }
        }
    }
}
