package com.example.focuslauncher

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * Blocks video screens only, inside apps that also have text and photos:
 *  - YouTube: Shorts are blocked, normal (long) videos are not.
 *  - Facebook: video players and Reels are blocked, text and photo posts are not.
 *  - Instagram: Reels are blocked.
 *
 * It only receives events from those apps (see video_blocker_config.xml), looks for the screen
 * elements a video screen has, and goes back. It does not store or send anything.
 *
 * The detection is based on the names and descriptions of screen elements. Those can change
 * when an app updates, so it may need adjusting after an update.
 */
class VideoBlockerService : AccessibilityService() {

    private lateinit var store: LimitStore
    private var lastCheck = 0L
    private var lastBlock = 0L
    private var recentBlocks = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = LimitStore(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::store.isInitialized || !store.videoBlockOn) return
        val pkg = event.packageName?.toString() ?: return
        val key = appKey(pkg) ?: return
        if (!store.videoAppOn(key)) return

        val now = SystemClock.uptimeMillis()
        if (now - lastCheck < 500) return
        lastCheck = now

        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != pkg) return
            val isVideo = when (key) {
                "yt" -> scan(root) { isShorts(it) }
                "ig" -> scan(root) { isReels(it) }
                else -> scan(root) { isFacebookVideo(it) }
            }
            if (isVideo) block()
        } catch (_: Exception) {
        }
    }

    private fun appKey(pkg: String): String? = when (pkg) {
        "com.google.android.youtube" -> "yt"
        "com.instagram.android" -> "ig"
        "com.facebook.katana", "com.facebook.lite" -> "fb"
        else -> null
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
        if (id.contains("video_player") || id.contains("videoplayer") || id.contains("reels_viewer")) {
            return true
        }
        val cls = node.className?.toString() ?: ""
        if (cls.contains("VideoView") || cls.contains("PlayerView")) return true
        val desc = descOf(node)
        // Tab buttons such as "Video, tab 3 of 6" are not video screens.
        if (desc.contains("tab")) return false
        return desc.contains("pause video") || desc.contains("play video") ||
            desc.contains("video player") || desc.contains("reels viewer")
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

    private fun block() {
        val now = SystemClock.uptimeMillis()
        if (now - lastBlock < 1_500) return // already handled, give the screen time to change
        recentBlocks = if (now - lastBlock < 4_000) recentBlocks + 1 else 1
        lastBlock = now

        store.addVideoBlock()
        Toast.makeText(this, "Video blocked", Toast.LENGTH_SHORT).show()
        // Back first. If the video screen keeps coming back, go to the home screen.
        performGlobalAction(if (recentBlocks >= 3) GLOBAL_ACTION_HOME else GLOBAL_ACTION_BACK)
    }

    override fun onInterrupt() {}
}
