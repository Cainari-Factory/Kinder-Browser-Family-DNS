package com.cainarifactory.kinderbrowser

import android.net.Uri

/** Family resolvers used for browser-only DNS-over-HTTPS. */
enum class DnsProvider(val id: String, val displayName: String, val dohUrl: String) {
    YANDEX_FAMILY(
        "yandex_family",
        "Яндекс.DNS (Семейный)",
        "https://family.dot.dns.yandex.net/dns-query"
    ),
    ADGUARD_FAMILY(
        "adguard_family",
        "AdGuard Family DNS",
        "https://family.adguard-dns.com/dns-query"
    ),
    OPENDNS_FAMILY(
        "opendns_family",
        "OpenDNS FamilyShield",
        "https://familyshield.opendns.com/dns-query"
    )
}

enum class AgeProfile(val id: String) {
    CHILD("child"),
    TEEN("teen")
}

object FamilyDnsFilter {
    private val childExtraBlockedKeywords = listOf(
        "porn", "xxx", "sex", "adult", "casino", "betting", "gambling",
        "dating", "onlyfans", "chaturbate", "xvideos", "pornhub", "1xbet"
    )

    fun clearCache() = DohDnsResolver.clearCache()

    /** Returns true only when the selected DoH resolver returns usable public DNS addresses. */
    fun isHostAllowed(host: String?, provider: DnsProvider, profile: AgeProfile): Boolean {
        if (host.isNullOrBlank()) return true
        val normalized = host.lowercase().trim().trimEnd('.')
        if (profile == AgeProfile.CHILD && childExtraBlockedKeywords.any { normalized.contains(it) }) {
            return false
        }
        return !DohDnsResolver.resolve(normalized, provider).blocked
    }

    fun enforceSafeSearch(url: String): String {
        return try {
            val uri = Uri.parse(url)
            val host = uri.host?.lowercase() ?: return url
            val builder = uri.buildUpon()
            var changed = false

            when {
                host.contains("google.") && uri.path?.startsWith("/search") == true -> {
                    if (uri.getQueryParameter("safe") != "active") {
                        builder.appendQueryParameter("safe", "active")
                        changed = true
                    }
                }
                host.contains("yandex.") && uri.path?.startsWith("/search") == true -> {
                    if (uri.getQueryParameter("fyandex") != "1") {
                        builder.appendQueryParameter("fyandex", "1")
                        changed = true
                    }
                }
                host.contains("duckduckgo.com") -> {
                    if (uri.getQueryParameter("kp") != "1") {
                        builder.appendQueryParameter("kp", "1")
                        changed = true
                    }
                }
                host.contains("bing.com") && uri.path?.startsWith("/search") == true -> {
                    if (uri.getQueryParameter("adlt") != "strict") {
                        builder.appendQueryParameter("adlt", "strict")
                        changed = true
                    }
                }
            }
            if (changed) builder.build().toString() else url
        } catch (_: Exception) {
            url
        }
    }

    fun isDangerousDownload(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase().substringBefore("?")
        return lower.endsWith(".apk") || lower.endsWith(".xapk") ||
            lower.endsWith(".exe") || lower.endsWith(".msi") ||
            lower.endsWith(".bat") || lower.endsWith(".sh")
    }
}
