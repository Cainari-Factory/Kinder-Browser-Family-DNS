package com.cainarifactory.kinderbrowser

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.IDN
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType

internal data class DohLookup(
    val addresses: List<InetAddress>,
    val blocked: Boolean,
    val ttlSeconds: Long
)

/** Resolves browser destinations only through the selected provider's DNS-over-HTTPS endpoint. */
internal object DohDnsResolver {
    private data class CacheEntry(val lookup: DohLookup, val expiresAtMillis: Long)
    private data class QueryResult(val addresses: List<InetAddress>, val blocked: Boolean, val ttlSeconds: Long)

    private val random = SecureRandom()
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val httpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val dnsMessageType = "application/dns-message".toMediaType()
    private val blockedOpenDnsV4 = setOf(
        "146.112.61.104", "146.112.61.105", "146.112.61.106",
        "146.112.61.107", "146.112.61.108", "146.112.61.110"
    )

    fun clearCache() = cache.clear()

    fun resolve(host: String, provider: DnsProvider): DohLookup {
        val normalized = normalizeHost(host) ?: return DohLookup(emptyList(), blocked = true, ttlSeconds = 30)
        if (isIpLiteral(normalized)) return DohLookup(emptyList(), blocked = true, ttlSeconds = 30)

        val key = "${provider.id}:$normalized"
        val now = System.currentTimeMillis()
        cache[key]?.let { if (it.expiresAtMillis > now) return it.lookup else cache.remove(key, it) }

        val result = try {
            val a = query(normalized, 1, provider)
            val aaaa = query(normalized, 28, provider)
            if (a.blocked || aaaa.blocked) {
                DohLookup(emptyList(), blocked = true, ttlSeconds = minOf(a.ttlSeconds, aaaa.ttlSeconds))
            } else {
                val addresses = (a.addresses + aaaa.addresses).distinct()
                val usable = addresses.filterNot(::isForbiddenAddress)
                val blocked = usable.isEmpty() || addresses.any { isProviderBlockAddress(it, provider) }
                DohLookup(if (blocked) emptyList() else usable, blocked, minOf(a.ttlSeconds, aaaa.ttlSeconds))
            }
        } catch (_: Exception) {
            // Never fall back to Android's resolver: that would silently leak browser hostnames.
            DohLookup(emptyList(), blocked = true, ttlSeconds = 15)
        }

        val ttl = result.ttlSeconds.coerceIn(15, 600)
        cache[key] = CacheEntry(result, now + ttl * 1000)
        return result
    }

    private fun query(host: String, type: Int, provider: DnsProvider): QueryResult {
        val packet = buildQuery(host, type)
        val request = Request.Builder()
            .url(provider.dohUrl)
            .header("Accept", "application/dns-message")
            .post(packet.toRequestBody(dnsMessageType))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (response.code != 200) throw IOException("DoH endpoint returned HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty DoH response")
            if (body.contentLength() > 65535) throw IOException("DoH response too large")
            val bytes = body.byteStream().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 65535) throw IOException("DoH response too large")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            return parseResponse(bytes, ByteBuffer.wrap(packet).short.toInt() and 0xffff, type)
        }
    }

    private fun buildQuery(host: String, type: Int): ByteArray {
        val id = random.nextInt(65536)
        val out = ByteArrayOutputStream()
        out.write((id ushr 8) and 0xff)
        out.write(id and 0xff)
        out.write(0x01); out.write(0x00) // recursion desired
        out.write(0x00); out.write(0x01) // QDCOUNT
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        for (label in host.split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            if (bytes.isEmpty() || bytes.size > 63) throw IOException("Invalid DNS label")
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        out.write((type ushr 8) and 0xff); out.write(type and 0xff)
        out.write(0x00); out.write(0x01) // IN
        return out.toByteArray()
    }

    private fun parseResponse(bytes: ByteArray, expectedId: Int, requestedType: Int): QueryResult {
        if (bytes.size < 12) throw IOException("Short DNS response")
        val id = u16(bytes, 0)
        val flags = u16(bytes, 2)
        if (id != expectedId || (flags and 0x8000) == 0 || (flags and 0x0200) != 0) {
            throw IOException("Invalid or truncated DNS response")
        }
        val rcode = flags and 0x0f
        if (rcode == 3 || rcode == 5) return QueryResult(emptyList(), blocked = true, ttlSeconds = 60)
        if (rcode != 0) throw IOException("DNS response error $rcode")

        val questionCount = u16(bytes, 4)
        val answerCount = u16(bytes, 6)
        var offset = 12
        repeat(questionCount) {
            offset = skipName(bytes, offset)
            if (offset + 4 > bytes.size) throw IOException("Malformed DNS question")
            offset += 4
        }

        val addresses = mutableListOf<InetAddress>()
        var minTtl = 600L
        repeat(answerCount) {
            offset = skipName(bytes, offset)
            if (offset + 10 > bytes.size) throw IOException("Malformed DNS answer")
            val type = u16(bytes, offset)
            val clazz = u16(bytes, offset + 2)
            val ttl = u32(bytes, offset + 4)
            val dataLength = u16(bytes, offset + 8)
            offset += 10
            if (offset + dataLength > bytes.size) throw IOException("Truncated DNS answer")
            if (clazz == 1 && type == requestedType) {
                val expectedLength = if (type == 1) 4 else 16
                if (dataLength == expectedLength) {
                    addresses.add(InetAddress.getByAddress(bytes.copyOfRange(offset, offset + dataLength)))
                    minTtl = minOf(minTtl, ttl)
                }
            }
            offset += dataLength
        }
        return QueryResult(addresses, blocked = false, ttlSeconds = minTtl)
    }

    private fun skipName(bytes: ByteArray, start: Int): Int {
        var pos = start
        while (pos < bytes.size) {
            val length = bytes[pos].toInt() and 0xff
            if (length == 0) return pos + 1
            if ((length and 0xc0) == 0xc0) {
                if (pos + 1 >= bytes.size) throw IOException("Truncated DNS name pointer")
                return pos + 2
            }
            if ((length and 0xc0) != 0 || pos + 1 + length > bytes.size) {
                throw IOException("Invalid DNS name")
            }
            pos += 1 + length
        }
        throw IOException("Truncated DNS name")
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun u32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)

    private fun normalizeHost(host: String): String? {
        return try {
            val value = host.trim().trimEnd('.').removePrefix("[").removeSuffix("]")
            if (value.isEmpty() || value.length > 253 || value.any { it.isWhitespace() || it == '/' || it == '\\' }) {
                null
            } else {
                IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase().takeIf { it.length <= 253 }
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') || host.matches(Regex("[0-9.]+"))

    private fun isProviderBlockAddress(address: InetAddress, provider: DnsProvider): Boolean {
        val bytes = address.address
        val printableAddress = address.hostAddress.orEmpty()
        if (bytes.size == 4) return printableAddress in blockedOpenDnsV4 ||
            printableAddress == "0.0.0.0" || address.isLoopbackAddress ||
            (provider == DnsProvider.YANDEX_FAMILY && printableAddress in setOf("77.88.8.7", "77.88.8.3"))
        if (bytes.size == 16 && bytes.take(10).all { it == 0.toByte() } &&
            bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()) {
            val mapped = InetAddress.getByAddress(bytes.copyOfRange(12, 16)).hostAddress.orEmpty()
            return mapped in blockedOpenDnsV4 ||
                (provider == DnsProvider.YANDEX_FAMILY && mapped in setOf("77.88.8.7", "77.88.8.3"))
        }
        return address.isAnyLocalAddress || address.isLoopbackAddress
    }

    private fun isForbiddenAddress(address: InetAddress): Boolean {
        val bytes = address.address
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return true
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 0xff
            val b = bytes[1].toInt() and 0xff
            val c = bytes[2].toInt() and 0xff
            return a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 100 && b in 64..127) ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && (b == 168 || (b == 0 && c <= 2))) ||
                (a == 198 && b in 18..19) ||
                (a == 198 && b == 51 && c == 100) ||
                (a == 203 && b == 0 && c == 113)
        }
        if (bytes.size == 16) {
            val first = bytes[0].toInt() and 0xff
            if ((first and 0xfe) == 0xfc || (first == 0xfe && (bytes[1].toInt() and 0xc0) == 0x80) || first == 0xff) return true
            if (bytes.take(10).all { it == 0.toByte() } &&
                bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()) {
                return isForbiddenAddress(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
        }
        return false
    }
}
