package com.example.focuslauncher

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Blocks video screens only, inside apps that also have text and photos:
 *  - YouTube: Shorts are blocked, normal (long) videos are not.
 *  - Facebook: video players and Reels are blocked, text and photo posts are not.
 *  - Instagram: Reels are blocked.
 *
 * There can be a daily video allowance (minutes). The time spent on a video screen counts
 * against it, and when it is used up the video screens are blocked until tomorrow.
 *
 * It only receives events from those apps (see video_blocker_config.xml), looks for the screen
 * elements a video screen has, and goes back. It stores no screen content, except in the
 * Facebook test log, which the user turns on and copies by hand.
 *
 * Detection is based on the names and descriptions of screen elements. Those can change when
 * an app updates, so it may need adjusting after an update.
 */
class VideoBlockerService : AccessibilityService() {

    private lateinit var store: LimitStore
    private val handler = Handler(Looper.getMainLooper())
    private var ticking = false
    private var lastCheck = 0L
    private var lastBlock = 0L
    private var lastDump = 0L
    private var recentBlocks = 0

    /** While a video screen is open, adds one second to today's video time every second. */
    private val ticker = object : Runnable {
        override fun run() {
            if (!store.videoBlockOn || !store.scheduleActive("video") || !detectVideo(null)) {
                ticking = false
                return
            }
            store.addVideoUsedMs(1_000)
            if (store.videoUsedMs() >= store.videoAllowMin * 60_000L) {
                ticking = false
                block("Video time is up for today")
            } else {
                handler.postDelayed(this, 1_000)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = LimitStore(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::store.isInitialized) return
        val pkg = event.packageName?.toString() ?: return
        val key = appKey(pkg) ?: return
        val now = SystemClock.uptimeMillis()

        if (key == "fb" && store.fbDebug && now - lastDump > 2_000) {
            lastDump = now
            try {
                dump(event)
            } catch (_: Exception) {
            }
        }

        if (!store.videoBlockOn || now - lastCheck < 500) return
        if (!store.scheduleActive("video")) return
        lastCheck = now

        // The name of a newly opened screen is a strong hint (for example a fullscreen video).
        val windowClass = if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.className?.toString()
        } else {
            null
        }
        if (detectVideo(windowClass)) onVideo()
    }

    private fun onVideo() {
        val allow = store.videoAllowMin * 60_000L
        when {
            allow <= 0L -> block("Video blocked")
            store.videoUsedMs() >= allow -> block("Video time is up for today")
            !ticking -> {
                ticking = true
                handler.postDelayed(ticker, 1_000)
            }
        }
    }

    private fun appKey(pkg: String): String? = when (pkg) {
        "com.google.android.youtube" -> "yt"
        "com.instagram.android" -> "ig"
        "com.facebook.katana", "com.facebook.lite" -> "fb"
        else -> null
    }

    /** True if the app in front is one we watch, and it is showing a video screen. */
    private fun detectVideo(windowClass: String?): Boolean {
        val root = rootInActiveWindow ?: return false
        try {
            val pkg = root.packageName?.toString() ?: return false
            val key = appKey(pkg) ?: return false
            if (!store.videoAppOn(key)) return false
            if (key == "fb" && windowClass != null) {
                val c = windowClass.lowercase()
                if (c.contains("video") || c.contains("reel")) return true
            }
            return when (key) {
                "yt" -> scan(root) { isShorts(it) }
                "ig" -> scan(root) { isReels(it) }
                else -> scan(root) { isFacebookVideo(it) }
            }
        } catch (_: Exception) {
            return false
        }
    }

    private fun idOf(node: AccessibilityNodeInfo): String =
        node.viewIdResourceName?.lowercase() ?: ""

    private fun descOf(node: AccessibilityNodeInfo): String =
        ((node.contentDescription ?: "").toString() + " " + (node.text ?: "")).lowercase()

    /** The full-screen vertical Shorts player. The Shorts row on the home feed does not match. */
    private fun isShorts(node: AccessibilityNodeInfo): Boolean {
        val id = idOf(node)
        return id.endsWith(":id/reel_recycler") || id.endsWith(":id/reel_player_page_container")
    }

    private fun isReels(node: AccessibilityNodeInfo): Boolean = idOf(node).contains("clips_viewer")

    private fun isFacebookVideo(node: AccessibilityNodeInfo): Boolean {
        val id = idOf(node)
        if (id.contains("video") || id.contains("reel") || id.contains("player")) {
            // Tab and menu buttons are not video screens.
            if (!id.contains("tab") && !id.contains("menu")) return true
        }
        val cls = node.className?.toString() ?: ""
        if (cls.contains("VideoView") || cls.contains("PlayerView") || cls.contains("SeekBar")) {
            return true
        }
        val desc = descOf(node)
        if (desc.contains("tab") || desc.contains("menu")) return false
        return desc.contains("pause video") || desc.contains("play video") ||
            desc.contains("video player") || desc.contains("reels viewer") ||
            desc.contains("unmute") || desc.contains("mute video") ||
            desc.contains("seek bar") || desc.contains("video progress") ||
            desc.contains("full screen") || desc.contains("fullscreen")
    }

    /** Walks the visible part of the screen (at most 800 elements) and tests each element. */
    private fun scan(root: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): Boolean {
        val stack = ArrayList<AccessibilityNodeInfo>()
        stack.add(root)
        var count = 0
        while (stack.isNotEmpty() && count < 800) {
            val node = stack.removeAt(stack.size - 1)
            count++
            if (node.isVisibleToUser && test(node)) return true
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { stack.add(it) }
            }
        }
        return false
    }

    private fun block(message: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastBlock < 1_500) return // already handled, give the screen time to change
        recentBlocks = if (now - lastBlock < 4_000) recentBlocks + 1 else 1
        lastBlock = now

        store.addVideoBlock()
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        // Back first. If the video screen keeps coming back, go to the home screen.
        performGlobalAction(if (recentBlocks >= 3) GLOBAL_ACTION_HOME else GLOBAL_ACTION_BACK)
    }

    /**
     * Test log for Facebook: a short list of the visible screen elements (type, id, and the
     * first 40 characters of the description), so the detection can be tuned. Kept on the
     * phone until the user copies it by hand.
     */
    private fun dump(event: AccessibilityEvent) {
        val root = rootInActiveWindow ?: return
        val sb = StringBuilder()
        sb.append("--- ")
            .append(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()))
            .append(" window=")
            .append(event.className ?: "?")
            .append('\n')
        var lines = 0
        var count = 0
        val stack = ArrayList<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty() && count < 600 && lines < 40) {
            val n = stack.removeAt(stack.size - 1)
            count++
            if (n.isVisibleToUser) {
                val cls = (n.className ?: "").toString().substringAfterLast('.')
                val id = (n.viewIdResourceName ?: "").substringAfter(":id/")
                val d = (n.contentDescription ?: n.text ?: "").toString().take(40).replace('\n', ' ')
                if (id.isNotEmpty() || d.isNotEmpty() ||
                    cls.contains("Seek") || cls.contains("Video") || cls.contains("Player")
                ) {
                    sb.append(cls).append(" | ").append(id).append(" | ").append(d).append('\n')
                    lines++
                }
            }
            for (i in n.childCount - 1 downTo 0) {
                n.getChild(i)?.let { stack.add(it) }
            }
        }
        store.appendFbLog(sb.toString())
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
