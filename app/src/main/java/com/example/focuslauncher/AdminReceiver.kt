package com.example.focuslauncher

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * Having this app as a device administrator means Android will not let it be uninstalled until
 * the administrator is turned off first. It asks for no other powers.
 */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Turning this off lets you uninstall Focus Limits and remove your limits."
}
