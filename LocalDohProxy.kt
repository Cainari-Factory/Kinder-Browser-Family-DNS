package com.cainarifactory.kinderbrowser

import android.net.Uri
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object LocalDohProxy {

    private const val MAX_HEADER_BYTES = 16 * 1024
    private const val CONNECT_TIMEOUT_MS = 6000

    @Volatile
    private var currentProvider: DnsProvider = DnsProvider.YANDEX_FAMILY

    @Volatile
    private var currentProfile: AgeProfile = AgeProfile.CHILD

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null

    @Volatile
    var port: Int = -1
        private set

    @Synchronized
    fun start(provider: DnsProvider, profile: AgeProfile): Int {
        currentProvider = provider
        currentProfile = profile
        if (running.get() && port > 0 && serverSocket?.isClosed == false) {
            return port
        }

        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val server = ServerSocket(0, 64, loopback)
        serverSocket = server
        port = server.localPort
        running.set(true)

        val pool = Executors.newCachedThreadPool()
        executor = pool

        pool.execute {
            while (running.get() && !server.isClosed) {
                try {
                    val client = server.accept()
                    pool.execute { handleClient(client) }
                } catch (_: IOException) {
                    if (!running.get()) break
                }
            }
        }
        return port
    }

    fun setProvider(provider: DnsProvider) {
        currentProvider = provider
    }

    @Synchronized
    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        port = -1
        try {
            executor?.shutdownNow()
        } catch (_: Exception) {
        }
        executor = null
    }

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 30000
            val clientIn = BufferedInputStream(client.getInputStream())
            val clientOut = client.getOutputStream()

            val headerBytes = readHttpHeader(clientIn) ?: run {
                client.close()
                return
            }
            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull()?.trim().orEmpty()
            val parts = requestLine.split(" ")
            if (parts.size < 3) {
                sendError(clientOut, 400, "Bad Request")
                return
            }

            val method = parts[0].uppercase()
            val target = parts[1]
            val version = parts[2]

            if (method == "CONNECT") {
                val (host, targetPort) = parseHostPort(target, 443)
                if (host.isBlank()) {
                    sendError(clientOut, 400, "Bad Request")
                    return
                }
                val address = resolveAllowedAddress(host) ?: run {
                    sendError(clientOut, 403, "Blocked by Kinder Browser DNS")
                    return
                }

                upstream = Socket()
                upstream.connect(InetSocketAddress(address, targetPort), CONNECT_TIMEOUT_MS)
                client.soTimeout = 0
                upstream.soTimeout = 0

                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                clientOut.flush()

                tunnelBidirectional(client, clientIn, clientOut, upstream)
            } else {
                val uri = Uri.parse(target)
                val hostHeader = lines.drop(1)
                    .firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim()
                val rawHostPort = uri.authority ?: hostHeader.orEmpty()
                val (host, targetPort) = parseHostPort(rawHostPort, 80)
                if (host.isBlank()) {
                    sendError(clientOut, 400, "Bad Request")
                    return
                }

                val address = resolveAllowedAddress(host) ?: run {
                    sendError(clientOut, 403, "Blocked by Kinder Browser DNS")
                    return
                }

                val pathAndQuery = buildString {
                    val path = uri.encodedPath
                    append(if (path.isNullOrEmpty()) "/" else path)
                    val query = uri.encodedQuery
                    if (!query.isNullOrEmpty()) {
                        append("?").append(query)
                    }
                }

                upstream = Socket()
                upstream.connect(InetSocketAddress(address, targetPort), CONNECT_TIMEOUT_MS)
                upstream.soTimeout = 30000

                val upstreamOut = upstream.getOutputStream()
                val rebuiltHeaders = buildString {
                    append("$method $pathAndQuery $version\r\n")
                    for (line in lines.drop(1)) {
                        if (line.isBlank()) continue
                        if (line.startsWith("Proxy-Connection:", ignoreCase = true)) continue
                        if (line.startsWith("Connection:", ignoreCase = true)) continue
                        append(line).append("\r\n")
                    }
                    append("Connection: close\r\n\r\n")
                }
                upstreamOut.write(rebuiltHeaders.toByteArray(Charsets.ISO_8859_1))
                upstreamOut.flush()

                tunnelBidirectional(client, clientIn, clientOut, upstream)
            }
        } catch (_: Exception) {
            try {
                upstream?.close()
            } catch (_: Exception) {
            }
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveAllowedAddress(host: String): InetAddress? {
        val result = FamilyDnsFilter.resolveHost(host, currentProvider, currentProfile)
        if (!result.allowed) return null
        val ipv4 = result.ips.firstOrNull { it is Inet4Address }
        if (ipv4 != null) return ipv4
        val anyIp = result.ips.firstOrNull()
        if (anyIp != null) return anyIp
        return try {
            InetAddress.getByName(host)
        } catch (_: Exception) {
            null
        }
    }

    private fun tunnelBidirectional(
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        upstream: Socket
    ) {
        val upstreamIn = upstream.getInputStream()
        val upstreamOut = upstream.getOutputStream()
        val pool = executor

        val future = pool?.submit {
            copyStream(clientIn, upstreamOut)
            try {
                upstream.shutdownOutput()
            } catch (_: Exception) {
            }
        }

        copyStream(upstreamIn, clientOut)
        try {
            client.shutdownOutput()
        } catch (_: Exception) {
        }

        try {
            future?.get()
        } catch (_: Exception) {
        }
        try {
            upstream.close()
        } catch (_: Exception) {
        }
        try {
            client.close()
        } catch (_: Exception) {
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                output.flush()
            }
        } catch (_: IOException) {
        }
    }

    private fun readHttpHeader(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) return out.toByteArray() else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        return null
    }

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = authority.trim()
        if (trimmed.isEmpty()) return "" to defaultPort
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx > 0) {
                val host = trimmed.substring(1, closeIdx)
                val rest = trimmed.substring(closeIdx + 1)
                val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: defaultPort else defaultPort
                return host to port
            }
        }
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0) {
            val host = trimmed.substring(0, colonIdx)
            val port = trimmed.substring(colonIdx + 1).toIntOrNull() ?: defaultPort
            host to port
        } else {
            trimmed to defaultPort
        }
    }

    private fun sendError(out: OutputStream, code: Int, message: String) {
        try {
            val body = message.toByteArray(Charsets.UTF_8)
            val resp = "HTTP/1.1 $code $message\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            out.write(resp.toByteArray(Charsets.ISO_8859_1))
            out.write(body)
            out.flush()
        } catch (_: Exception) {
        }
    }
}
