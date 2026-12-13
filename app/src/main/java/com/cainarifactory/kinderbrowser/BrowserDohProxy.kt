package com.cainarifactory.kinderbrowser

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** App-process WebView proxy. It never decrypts TLS and never falls back to system DNS. */
internal object BrowserDohProxy {
    @Volatile
    var isReady: Boolean = false
        private set

    private val lock = Any()
    private var localProxy: LocalDohHttpProxy? = null
    private val mainExecutor = Executor { command -> Handler(Looper.getMainLooper()).post(command) }

    fun configure(context: Context, provider: DnsProvider, callback: (Boolean) -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            isReady = false
            callback(false)
            return
        }

        val proxy = try {
            synchronized(lock) {
                (localProxy ?: LocalDohHttpProxy().also { localProxy = it }).apply {
                    if (!isStarted) start()
                    updateProvider(provider)
                }
            }
        } catch (_: Exception) {
            isReady = false
            callback(false)
            return
        }

        isReady = false
        val config = try {
            ProxyConfig.Builder()
                .removeImplicitRules()
                .addProxyRule("http://127.0.0.1:${proxy.port}")
                .build()
        } catch (_: Exception) {
            isReady = false
            callback(false)
            return
        }

        try {
            ProxyController.getInstance().setProxyOverride(config, mainExecutor) {
                isReady = true
                callback(true)
            }
        } catch (_: Exception) {
            isReady = false
            callback(false)
        }
    }

    fun selectProvider(context: Context, provider: DnsProvider, callback: (Boolean) -> Unit) {
        val proxy = synchronized(lock) { localProxy }
        if (!isReady || proxy == null) {
            configure(context, provider, callback)
            return
        }
        try {
            proxy.updateProvider(provider)
            callback(true)
        } catch (_: Exception) {
            isReady = false
            callback(false)
        }
    }
}

private class LocalDohHttpProxy {
    private val running = AtomicBoolean(false)
    private val permits = Semaphore(48)
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    @Volatile private var provider: DnsProvider = DnsProvider.YANDEX_FAMILY
    @Volatile private var listener: ServerSocket? = null

    val isStarted: Boolean get() = running.get()
    val port: Int get() = listener?.localPort ?: 0

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            val server = ServerSocket(0, 32, loopback).apply { reuseAddress = false }
            listener = server
            thread(name = "Kinder-DNS-proxy-accept", isDaemon = true) {
                while (running.get()) {
                    try {
                        val client = server.accept()
                        if (!permits.tryAcquire()) {
                            client.close()
                            continue
                        }
                        activeSockets.add(client)
                        thread(name = "Kinder-DNS-proxy-client", isDaemon = true) {
                            try {
                                handle(client)
                            } finally {
                                activeSockets.remove(client)
                                runCatching { client.close() }
                                permits.release()
                            }
                        }
                    } catch (_: IOException) {
                        if (running.get()) continue else break
                    }
                }
            }
        } catch (e: Exception) {
            running.set(false)
            runCatching { listener?.close() }
            listener = null
            throw e
        }
    }

    fun updateProvider(newProvider: DnsProvider) {
        provider = newProvider
        DohDnsResolver.clearCache()
        // Terminate keep-alive tunnels so the next browser request resolves under the new provider.
        activeSockets.toList().forEach { runCatching { it.close() } }
    }

    private fun handle(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 15_000
            val clientIn = BufferedInputStream(client.getInputStream())
            val clientOut = BufferedOutputStream(client.getOutputStream())
            val rawHeader = readHeader(clientIn) ?: return
            val headerText = String(rawHeader, StandardCharsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(' ', limit = 3)
            if (parts.size != 3 || parts.any { it.contains('\r') || it.contains('\n') }) {
                writeError(clientOut, 400, "Bad Request")
                return
            }

            if (parts[0].equals("CONNECT", ignoreCase = true)) {
                val (host, port) = parseAuthority(parts[1], 443) ?: run {
                    writeError(clientOut, 400, "Bad CONNECT target")
                    return
                }
                upstream = connectTo(host, port)
                if (upstream == null) {
                    writeError(clientOut, 502, "Family DNS could not resolve this site")
                    return
                }
                activeSockets.add(upstream)
                client.soTimeout = 0
                upstream.soTimeout = 0
                clientOut.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: KinderBrowser\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                clientOut.flush()
                tunnel(client, upstream, clientIn, clientOut)
                return
            }

            val uri = runCatching { URI(parts[1]) }.getOrNull()
            val scheme = uri?.scheme?.lowercase()
            if (uri == null || (scheme != "http" && scheme != "ws") || uri.host.isNullOrBlank()) {
                writeError(clientOut, 400, "Only HTTP proxy requests are accepted")
                return
            }
            val host = uri.host
            val port = if (uri.port > 0) uri.port else 80
            upstream = connectTo(host, port)
            if (upstream == null) {
                writeError(clientOut, 502, "Family DNS could not resolve this site")
                return
            }
            activeSockets.add(upstream)
            upstream.soTimeout = 0
            val upstreamIn = BufferedInputStream(upstream.getInputStream())
            val upstreamOut = BufferedOutputStream(upstream.getOutputStream())
            val upgrade = lines.drop(1).any { it.equals("Upgrade: websocket", ignoreCase = true) } &&
                lines.drop(1).any { it.startsWith("Connection:", ignoreCase = true) && it.contains("upgrade", ignoreCase = true) }

            val path = buildString {
                append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
                if (!uri.rawQuery.isNullOrEmpty()) append('?').append(uri.rawQuery)
            }
            upstreamOut.write("${parts[0]} $path ${parts[2]}\r\n".toByteArray(StandardCharsets.ISO_8859_1))
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val name = line.substringBefore(':').trim()
                if (name.equals("Proxy-Connection", true) || name.equals("Proxy-Authorization", true) ||
                    name.equals("Connection", true) || name.equals("Keep-Alive", true) || name.equals("Expect", true)) continue
                upstreamOut.write(line.toByteArray(StandardCharsets.ISO_8859_1))
                upstreamOut.write("\r\n".toByteArray(StandardCharsets.ISO_8859_1))
            }
            upstreamOut.write(if (upgrade) "Connection: Upgrade\r\n".toByteArray() else "Connection: close\r\n".toByteArray())
            upstreamOut.write("\r\n".toByteArray())
            upstreamOut.flush()

            if (lines.drop(1).any { it.startsWith("Expect:", ignoreCase = true) }) {
                clientOut.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                clientOut.flush()
            }
            forwardRequestBody(clientIn, upstreamOut, lines)
            upstreamOut.flush()

            if (upgrade) {
                val responseHeader = readHeader(upstreamIn)
                if (responseHeader == null) return
                clientOut.write(responseHeader)
                clientOut.flush()
                if (String(responseHeader, StandardCharsets.ISO_8859_1).startsWith("HTTP/1.1 101")) {
                    client.soTimeout = 0
                    tunnel(client, upstream, clientIn, clientOut, upstreamIn, BufferedOutputStream(upstream.getOutputStream()))
                    return
                }
            }
            client.soTimeout = 0
            upstreamIn.copyTo(clientOut, DEFAULT_BUFFER_SIZE)
            clientOut.flush()
        } catch (_: Exception) {
            // Network failures are fail-closed: no request is retried with Android's system resolver.
            if (!client.isClosed) runCatching { writeError(BufferedOutputStream(client.getOutputStream()), 502, "Family DNS proxy error") }
        } finally {
            activeSockets.remove(client)
            upstream?.let {
                activeSockets.remove(it)
                runCatching { it.close() }
            }
        }
    }

    private fun connectTo(host: String, port: Int): Socket? {
        if (port !in 1..65535) return null
        val selectedProvider = provider
        if (!FamilyDnsFilter.isHostAllowed(host, selectedProvider, AgeProfile.CHILD)) return null
        val answer = DohDnsResolver.resolve(host, selectedProvider)
        if (answer.blocked || answer.addresses.isEmpty()) return null

        for (address in answer.addresses) {
            val candidate = Socket()
            try {
                candidate.connect(InetSocketAddress(address, port), 7_000)
                candidate.tcpNoDelay = true
                return candidate
            } catch (_: IOException) {
                runCatching { candidate.close() }
            }
        }
        return null
    }

    private fun tunnel(
        client: Socket,
        upstream: Socket,
        clientIn: BufferedInputStream,
        clientOut: BufferedOutputStream,
        upstreamIn: BufferedInputStream = BufferedInputStream(upstream.getInputStream()),
        upstreamOut: BufferedOutputStream = BufferedOutputStream(upstream.getOutputStream())
    ) {
        val reverse = thread(name = "Kinder-DNS-proxy-relay", isDaemon = true) {
            runCatching {
                relayStream(upstreamIn, clientOut)
            }
            runCatching { client.close() }
            runCatching { upstream.close() }
        }
        runCatching {
            relayStream(clientIn, upstreamOut)
        }
        runCatching { client.close() }
        runCatching { upstream.close() }
        runCatching { reverse.join(2_000) }
    }

    private fun relayStream(input: BufferedInputStream, output: BufferedOutputStream) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            output.write(buffer, 0, count)
            output.flush()
        }
    }

    private fun forwardRequestBody(input: BufferedInputStream, output: BufferedOutputStream, lines: List<String>) {
        val transferEncoding = lines.firstOrNull { it.startsWith("Transfer-Encoding:", true) }
            ?.substringAfter(':')?.lowercase().orEmpty()
        if (transferEncoding.contains("chunked")) {
            while (true) {
                val sizeLine = readLine(input) ?: throw IOException("Missing chunk size")
                output.write(sizeLine)
                val size = sizeLine.toString(StandardCharsets.ISO_8859_1).trim().substringBefore(';').toLongOrNull(16)
                    ?: throw IOException("Invalid chunk size")
                if (size == 0L) {
                    while (true) {
                        val trailer = readLine(input) ?: throw IOException("Missing chunk trailer")
                        output.write(trailer)
                        if (trailer.contentEquals(CRLF)) break
                    }
                    return
                }
                copyExactly(input, output, size)
                val crlf = ByteArray(2)
                readFully(input, crlf)
                output.write(crlf)
            }
        }
        val contentLength = lines.firstOrNull { it.startsWith("Content-Length:", true) }
            ?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0L
        if (contentLength > 0) copyExactly(input, output, contentLength)
    }

    private fun parseAuthority(value: String, defaultPort: Int): Pair<String, Int>? {
        val target = value.trim()
        if (target.startsWith("[")) {
            val end = target.indexOf(']')
            if (end <= 1) return null
            val host = target.substring(1, end)
            val port = if (target.length > end + 1 && target[end + 1] == ':') target.substring(end + 2).toIntOrNull() else defaultPort
            return host to (port ?: return null)
        }
        val colon = target.lastIndexOf(':')
        if (colon <= 0) return target to defaultPort
        val port = target.substring(colon + 1).toIntOrNull() ?: return null
        return target.substring(0, colon) to port
    }

    private fun readHeader(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else throw IOException("Incomplete HTTP header")
            out.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) return out.toByteArray()
        }
        throw IOException("HTTP header too large")
    }

    private fun readLine(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var previous = -1
        while (out.size() < MAX_HEADER_BYTES) {
            val value = input.read()
            if (value == -1) return if (out.size() == 0) null else throw IOException("Incomplete line")
            out.write(value)
            if (previous == '\r'.code && value == '\n'.code) return out.toByteArray()
            previous = value
        }
        throw IOException("HTTP line too large")
    }

    private fun copyExactly(input: BufferedInputStream, output: BufferedOutputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("Incomplete HTTP request body")
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun readFully(input: BufferedInputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count < 0) throw IOException("Incomplete HTTP chunk")
            offset += count
        }
    }

    private fun writeError(output: BufferedOutputStream, code: Int, reason: String) {
        val body = "$reason\n".toByteArray(StandardCharsets.UTF_8)
        output.write("HTTP/1.1 $code $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    companion object {
        private const val MAX_HEADER_BYTES = 32 * 1024
        private val CRLF = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte())
    }
}
