package com.example.focuslauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Runs in the background (with a small notification) and checks every two seconds which app
 * is open. When an app has used up its daily limit, a full-screen "Time's up" screen is shown
 * over it and the user is sent to the home screen. Works with any launcher, including One UI.
 */
class MonitorService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: LimitStore
    private var overlay: View? = null
    private var blockedPkg: String? = null

    @Volatile
    private var analyzing = false
    private var lastAttemptMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            try {
                check()
                runSmartIfDue()
            } catch (_: Exception) {
            }
            handler.postDelayed(this, 2_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = LimitStore(this)
        startForeground(NOTIFICATION_ID, buildNotification())
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeOverlay()
        super.onDestroy()
    }

    private fun check() {
        val usage = UsageHelper.hasUsageAccess(this)
        setWarning(
            when {
                !usage -> "Usage access is off, so limits are not working. Turn it on again."
                !Settings.canDrawOverlays(this) ->
                    "Display over other apps is off, so blocking is not working. Turn it on again."
                store.dnsGuard && DnsGuard.supported() && !DnsGuard.isFiltered(this) ->
                    "The adult content filter (Private DNS) is off. Turn it on again."
                else -> null
            }
        )
        if (!usage) return
        val snapshot = UsageHelper.snapshot(this)
        val pkg = snapshot.foreground

        // Take the screen down as soon as the user is no longer in the blocked app.
        if (overlay != null && pkg != blockedPkg) {
            removeOverlay()
        }
        if (pkg == null || pkg == packageName) return

        val label = labelOf(pkg)

        // Detox mode: social media and video apps are fully locked, except the allowed ones.
        if (store.detoxBlockingNow() && DetoxApps.isTarget(this, pkg) && !store.isDetoxExempt(pkg)) {
            val day = store.detoxDay()
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastAttemptMs > 15_000) {
                store.addDetoxAttempt()
                lastAttemptMs = nowMs
            }
            if (overlay == null && Settings.canDrawOverlays(this)) {
                showOverlay(
                    pkg,
                    "Detox day $day of ${store.detoxDays()}",
                    "$label is locked during your detox.\nDays left, counting today: ${store.detoxDaysLeft()}.\nStay strong."
                )
            }
            goHome()
            return
        }

        val limitMin = store.getLimit(pkg)
        if (limitMin <= 0) return

        // Bedtime locks every app that has a limit, from 23:00 to 05:00.
        val bedtime = store.bedtimeOn && isBedtime()
        val usedMs = snapshot.totals[pkg] ?: 0L
        if (!bedtime && usedMs < limitMin * 60_000L) return

        // Limit reached: cover the app and send the user home.
        if (overlay == null && Settings.canDrawOverlays(this)) {
            if (bedtime) {
                showOverlay(pkg, "Bedtime", "$label is locked from 23:00 to 05:00.\nTime to sleep.")
            } else {
                showOverlay(
                    pkg,
                    "Time's up",
                    "You used $label for $limitMin min today.\nIt opens again tomorrow."
                )
            }
        }
        goHome()
    }

    private var warned = false

    /** Shows a loud notification while a permission the app needs has been switched off. */
    private fun setWarning(text: String?) {
        if ((text != null) == warned) return
        warned = text != null
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (text == null) {
            manager.cancel(WARNING_ID)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel("warning", "Warnings", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        manager.notify(
            WARNING_ID,
            Notification.Builder(this, "warning")
                .setContentTitle("Focus Limits is not working")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .build()
        )
    }

    private fun labelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    /** Once a day, re-reads the last 7 days of use and updates the automatic limits. */
    private fun runSmartIfDue() {
        if (analyzing || store.smartApps().isEmpty() || store.lastRun == UsageHelper.startOfToday()) return
        analyzing = true
        Thread {
            try {
                SmartLimits.runIfDue(applicationContext, store)
            } catch (_: Exception) {
            } finally {
                analyzing = false
            }
        }.start()
    }

    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(home)
    }

    private fun isBedtime(): Boolean {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return hour >= 23 || hour < 5
    }

    private fun showOverlay(pkg: String, title: String, message: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F2000000"))
            setPadding(64, 64, 64, 64)
        }
        root.addView(TextView(this).apply {
            text = title
            textSize = 32f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = message
            textSize = 16f
            setTextColor(Color.parseColor("#BBBBBB"))
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 48)
        })
        root.addView(Button(this).apply {
            text = "Go to home screen"
            setOnClickListener {
                goHome()
                removeOverlay()
            }
        })

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(root, params)
            overlay = root
            blockedPkg = pkg
        } catch (_: Exception) {
        }
    }

    private fun removeOverlay() {
        overlay?.let {
            try {
                (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it)
            } catch (_: Exception) {
            }
        }
        overlay = null
        blockedPkg = null
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Limits running", NotificationManager.IMPORTANCE_MIN)
            )
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Focus Limits is running")
            .setContentText("Watching your app time limits")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "monitor"
        private const val NOTIFICATION_ID = 1
        private const val WARNING_ID = 2

        fun start(context: Context) {
            context.startForegroundService(Intent(context, MonitorService::class.java))
        }
    }
}
