package com.cainarifactory.kinderbrowser

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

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
        "https://doh.familyshield.opendns.com/dns-query"
    )
}

enum class AgeProfile(val id: String) {
    CHILD("child"),
    TEEN("teen")
}

data class DnsResolutionResult(
    val allowed: Boolean,
    val ips: List<InetAddress> = emptyList(),
    val expiresAtMs: Long = 0L
)

object FamilyDnsFilter {

    private val cache = ConcurrentHashMap<String, DnsResolutionResult>()

    private val blockedIps = setOf(
        "0.0.0.0",
        "127.0.0.1",
        "::",
        "::1",
        "0:0:0:0:0:0:0:0",
        "0:0:0:0:0:0:0:1",
        "146.112.61.104",
        "146.112.61.105",
        "146.112.61.106",
        "146.112.61.107",
        "146.112.61.108",
        "146.112.61.110",
        "93.158.134.250",
        "213.180.193.250",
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
        return resolveHost(host, provider, profile).allowed
    }

    fun resolveHost(host: String?, provider: DnsProvider, profile: AgeProfile): DnsResolutionResult {
        if (host.isNullOrBlank()) return DnsResolutionResult(allowed = true)
        val normalized = host.lowercase().trim().trimEnd('.')
        if (normalized.isEmpty() || normalized == "localhost" || normalized == "127.0.0.1" || normalized == "::1") {
            return try {
                DnsResolutionResult(allowed = true, ips = listOf(InetAddress.getByName(normalized)))
            } catch (_: Exception) {
                DnsResolutionResult(allowed = true)
            }
        }

        if (isIpLiteral(normalized)) {
            if (isBlockedIp(normalized)) {
                return DnsResolutionResult(allowed = false)
            }
            return try {
                DnsResolutionResult(allowed = true, ips = listOf(InetAddress.getByName(normalized)))
            } catch (_: Exception) {
                DnsResolutionResult(allowed = true)
            }
        }

        if (profile == AgeProfile.CHILD && childExtraBlockedKeywords.any { normalized.contains(it) }) {
            return DnsResolutionResult(allowed = false)
        }

        val now = System.currentTimeMillis()
        val cacheKey = "${provider.id}:${profile.id}:$normalized"
        cache[cacheKey]?.let { cached ->
            if (cached.expiresAtMs > now) {
                return cached
            }
        }

        val result = queryDoh(normalized, provider.dohUrl)
        if (result.expiresAtMs > now) {
            cache[cacheKey] = result
        }
        return result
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

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(":")) return true
        val parts = host.split(".")
        if (parts.size != 4) return false
        return parts.all { part ->
            val num = part.toIntOrNull() ?: return@all false
            num in 0..255
        }
    }

    private fun isBlockedIp(ip: String): Boolean {
        return ip in blockedIps || ip.startsWith("146.112.61.")
    }

    private fun queryDoh(domain: String, dohEndpoint: String): DnsResolutionResult {
        val now = System.currentTimeMillis()
        return try {
            val packet = buildDnsQueryPacket(domain)
            val conn = (URL(dohEndpoint).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 3000
                readTimeout = 3000
                doOutput = true
                setRequestProperty("Content-Type", "application/dns-message")
                setRequestProperty("Accept", "application/dns-message")
            }
            conn.outputStream.use { it.write(packet) }

            if (conn.responseCode != 200) {
                conn.disconnect()
                return DnsResolutionResult(allowed = true, expiresAtMs = 0L)
            }

            val resp = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            parseDnsResponse(resp, now)
        } catch (_: Exception) {
            DnsResolutionResult(allowed = true, expiresAtMs = 0L)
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

    private fun parseDnsResponse(resp: ByteArray, now: Long): DnsResolutionResult {
        if (resp.size < 12) return DnsResolutionResult(allowed = true, expiresAtMs = 0L)
        val rcode = resp[3].toInt() and 0x0F
        if (rcode == 3 || rcode == 5) {
            return DnsResolutionResult(allowed = false, expiresAtMs = now + 60_000L)
        }

        val anCount = ((resp[6].toInt() and 0xFF) shl 8) or (resp[7].toInt() and 0xFF)
        if (anCount == 0) {
            return DnsResolutionResult(allowed = true, expiresAtMs = now + 60_000L)
        }

        var pos = 12
        while (pos < resp.size && resp[pos].toInt() != 0) {
            val len = resp[pos].toInt() and 0xFF
            pos += 1 + len
        }
        pos += 5

        val resolvedIps = mutableListOf<InetAddress>()
        var minTtlSeconds = 300L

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
            val ttl = ((resp[pos + 4].toLong() and 0xFF) shl 24) or
                ((resp[pos + 5].toLong() and 0xFF) shl 16) or
                ((resp[pos + 6].toLong() and 0xFF) shl 8) or
                (resp[pos + 7].toLong() and 0xFF)
            if (ttl in 10 until minTtlSeconds) {
                minTtlSeconds = ttl
            }
            val rdLength = ((resp[pos + 8].toInt() and 0xFF) shl 8) or (resp[pos + 9].toInt() and 0xFF)
            pos += 10

            if (type == 1 && rdLength == 4 && pos + 4 <= resp.size) {
                val raw = byteArrayOf(resp[pos], resp[pos + 1], resp[pos + 2], resp[pos + 3])
                val ip = "${raw[0].toInt() and 0xFF}.${raw[1].toInt() and 0xFF}.${raw[2].toInt() and 0xFF}.${raw[3].toInt() and 0xFF}"
                if (isBlockedIp(ip)) {
                    return DnsResolutionResult(allowed = false, expiresAtMs = now + 60_000L)
                }
                try {
                    resolvedIps.add(InetAddress.getByAddress(raw))
                } catch (_: Exception) {
                }
            } else if (type == 28 && rdLength == 16 && pos + 16 <= resp.size) {
                val raw = resp.copyOfRange(pos, pos + 16)
                val isAllZero = raw.all { it.toInt() == 0 }
                val isLoopback = (0 until 15).all { raw[it].toInt() == 0 } && raw[15].toInt() == 1
                if (isAllZero || isLoopback) {
                    return DnsResolutionResult(allowed = false, expiresAtMs = now + 60_000L)
                }
                try {
                    resolvedIps.add(InetAddress.getByAddress(raw))
                } catch (_: Exception) {
                }
            }
            pos += rdLength
        }

        val ttlMs = (minTtlSeconds.coerceIn(60L, 300L)) * 1000L
        return DnsResolutionResult(allowed = true, ips = resolvedIps, expiresAtMs = now + ttlMs)
    }
}
