package com.example.focuslauncher

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * Adult content is filtered for every app at once with Android's Private DNS setting, pointed
 * at a filtering DNS service. This reads that setting (reading needs no permission) so the app
 * can show whether the filter is on, and warn if it gets turned off.
 */
object DnsGuard {

    /** Name to show, and the Private DNS hostname to type in Android Settings. */
    val OPTIONS = listOf(
        "Cloudflare Family (adult content and malware)" to "family.cloudflare-dns.com",
        "CleanBrowsing Adult filter" to "adult-filter-dns.cleanbrowsing.org",
        "CleanBrowsing Family filter" to "family-filter-dns.cleanbrowsing.org"
    )

    /** Private DNS exists from Android 9. */
    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    /** The hostname set in Private DNS, or null if Private DNS is off or automatic. */
    fun hostname(context: Context): String? {
        val resolver = context.contentResolver
        val mode = Settings.Global.getString(resolver, "private_dns_mode")
        if (mode != "hostname") return null
        return Settings.Global.getString(resolver, "private_dns_specifier")
    }

    fun isFiltered(context: Context): Boolean {
        val host = hostname(context)?.lowercase() ?: return false
        return OPTIONS.any { it.second == host }
    }
}
