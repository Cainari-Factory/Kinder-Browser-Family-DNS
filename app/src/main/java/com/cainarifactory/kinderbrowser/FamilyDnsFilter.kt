package com.cainarifactory.kinderbrowser

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

enum class DnsProvider(val id: String, val displayName: String, val dohUrl: String) {
    YANDEX_FAMILY(
        "yandex_family",
        "Яндекс.DNS (Семейный)",
        "https://family.adguard-dns.com/dns-query"
    ),
    ADGUARD_FAMILY(
        "adguard_family",
        "AdGuard Family DNS",
        "https://family.adguard-dns.com/dns-query"
    ),
    OPENDNS_FAMILY(
        "opendns_family",
        "OpenDNS FamilyShield",
        "https://doh.familyshield.opendns.com/dns-query"
    )
}

enum class AgeProfile(val id: String) {
    CHILD("child"),
    TEEN("teen")
}

object FamilyDnsFilter {

    private val cache = ConcurrentHashMap<String, Boolean>()

    private val blockedIps = setOf(
        "0.0.0.0",
        "127.0.0.1",
        "146.112.61.106",
        "146.112.61.107",
        "146.112.61.108",
        "146.112.61.110",
        "94.140.14.33",
        "94.140.14.35",
        "77.88.8.7",
        "77.88.8.3"
    )

    private val childExtraBlockedKeywords = listOf(
        "porn", "xxx", "sex", "adult", "casino", "betting", "gambling",
        "dating", "onlyfans", "chaturbate", "xvideos", "pornhub", "1xbet"
    )

    fun clearCache() {
        cache.clear()
    }

    fun isHostAllowed(host: String?, provider: DnsProvider, profile: AgeProfile): Boolean {
        if (host.isNullOrBlank()) return true
        val normalized = host.lowercase().trim()
        if (normalized == "localhost" || normalized == "127.0.0.1") return true

        if (profile == AgeProfile.CHILD) {
            if (childExtraBlockedKeywords.any { normalized.contains(it) }) {
                return false
            }
        }

        val cacheKey = "${provider.id}:${profile.id}:$normalized"
        cache[cacheKey]?.let { return it }

        val allowed = queryDohAllowed(normalized, provider.dohUrl)
        cache[cacheKey] = allowed
        return allowed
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

    private fun queryDohAllowed(domain: String, dohEndpoint: String): Boolean {
        return try {
            val packet = buildDnsQueryPacket(domain)
            val conn = (URL(dohEndpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2500
                readTimeout = 2500
                doOutput = true
                setRequestProperty("Content-Type", "application/dns-message")
                setRequestProperty("Accept", "application/dns-message")
            }
            conn.outputStream.use { it.write(packet) }

            if (conn.responseCode != 200) {
                conn.disconnect()
                return true
            }

            val resp = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            parseDnsResponseAllowed(resp)
        } catch (_: Exception) {
            true
        }
    }

    private fun buildDnsQueryPacket(domain: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x12); out.write(0x34)
        out.write(0x01); out.write(0x00)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)

        for (label in domain.split(".")) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size.coerceAtMost(63))
            out.write(bytes, 0, bytes.size.coerceAtMost(63))
        }
        out.write(0x00)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x01)
        return out.toByteArray()
    }

    private fun parseDnsResponseAllowed(resp: ByteArray): Boolean {
        if (resp.size < 12) return true
        val rcode = resp[3].toInt() and 0x0F
        if (rcode == 3 || rcode == 5) return false

        val anCount = ((resp[6].toInt() and 0xFF) shl 8) or (resp[7].toInt() and 0xFF)
        if (anCount == 0) return true

        var pos = 12
        while (pos < resp.size && resp[pos].toInt() != 0) {
            val len = resp[pos].toInt() and 0xFF
            pos += 1 + len
        }
        pos += 5

        for (i in 0 until anCount) {
            if (pos + 12 > resp.size) break
            if ((resp[pos].toInt() and 0xC0) == 0xC0) {
                pos += 2
            } else {
                while (pos < resp.size && resp[pos].toInt() != 0) {
                    pos += 1 + (resp[pos].toInt() and 0xFF)
                }
                pos += 1
            }
            if (pos + 10 > resp.size) break
            val type = ((resp[pos].toInt() and 0xFF) shl 8) or (resp[pos + 1].toInt() and 0xFF)
            val rdLength = ((resp[pos + 8].toInt() and 0xFF) shl 8) or (resp[pos + 9].toInt() and 0xFF)
            pos += 10
            if (type == 1 && rdLength == 4 && pos + 4 <= resp.size) {
                val ip = "${resp[pos].toInt() and 0xFF}.${resp[pos + 1].toInt() and 0xFF}.${resp[pos + 2].toInt() and 0xFF}.${resp[pos + 3].toInt() and 0xFF}"
                if (ip in blockedIps) return false
            }
            pos += rdLength
        }
        return true
    }
}
