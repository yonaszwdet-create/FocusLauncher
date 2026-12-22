package com.example.focuslauncher

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build

/** Decides which apps are social media or video apps. */
object DetoxApps {

    /** Apps that stay open during detox unless the user changes it (used for work). */
    val DEFAULT_EXEMPT = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.plus",
        "org.thunderdog.challegram",
        "com.whatsapp",
        "com.whatsapp.w4b"
    )

    /** Well-known apps, in case the phone has no category for them. */
    private val KNOWN = setOf(
        "com.facebook.katana", "com.facebook.lite", "com.facebook.orca", "com.facebook.mlite",
        "com.instagram.android", "com.instagram.barcelona",
        "com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go", "com.ss.android.ugc.trill",
        "com.ss.android.ugc.aweme", "com.snapchat.android", "com.twitter.android",
        "com.pinterest", "com.reddit.frontpage", "com.tumblr", "com.kwai.video",
        "com.google.android.youtube", "com.netflix.mediaclient", "tv.twitch.android.app"
    )

    fun isTarget(context: Context, pkg: String): Boolean {
        if (pkg == context.packageName) return false
        if (pkg in KNOWN) return true
        val info = try {
            context.packageManager.getApplicationInfo(pkg, 0)
        } catch (_: Exception) {
            return false
        }
        // Apps that came with the phone and were never updated are left alone.
        val untouchedSystem = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
            info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
        if (untouchedSystem) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return info.category == ApplicationInfo.CATEGORY_SOCIAL ||
                info.category == ApplicationInfo.CATEGORY_VIDEO
        }
        return false
    }
}
