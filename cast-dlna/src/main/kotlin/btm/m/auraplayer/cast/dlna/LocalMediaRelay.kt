package btm.m.auraplayer.cast.dlna

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class RelayResource(
    val mimeType: String,
    val contentLength: Long,
    val displayName: String,
    val open: (start: Long, endExclusive: Long) -> InputStream,
)

data class RelayedMedia(val token: String, val url: String)

/**
 * Minimal read-only range-capable HTTP relay for local content URIs/files.
 * The DLNA renderer fetches from this server instead of relying on app-private content access.
 */
class LocalMediaRelay(
    private val bindAddress: String = "0.0.0.0",
    private val advertisedAddress: String? = null,
) : Closeable {
    private val resources = ConcurrentHashMap<String, RelayResource>()
    private val running = AtomicBoolean(false)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var worker: Thread? = null

    @Synchronized
    fun serve(resource: RelayResource): RelayedMedia {
        ensureStarted()
        val token = UUID.randomUUID().toString().replace("-", "")
        resources[token] = resource
        val host = advertisedAddress ?: localIpv4Address() ?: "127.0.0.1"
        val encodedName = URLEncoder.encode(resource.displayName.ifBlank { "audio" }, "UTF-8")
        return RelayedMedia(token, "http://$host:${server?.localPort}/media/$token/$encodedName")
    }

    @Synchronized
    fun remove(token: String) {
        resources.remove(token)
    }

    @Synchronized
    private fun ensureStarted() {
        if (running.get()) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(bindAddress, 0), 32)
        server = socket
        running.set(true)
        worker = thread(name = "aura-dlna-relay", isDaemon = true) {
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                thread(name = "aura-dlna-relay-client", isDaemon = true) {
                    client.use(::handle)
                }
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 10_000
        val input = BufferedInputStream(socket.getInputStream())
        val requestLine = readAsciiLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2 || parts[0] !in setOf("GET", "HEAD")) {
            writeResponse(socket, 405, "Method Not Allowed", emptyMap(), ByteArray(0), headOnly = true)
            return
        }
        var rangeHeader: String? = null
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0 && line.substring(0, separator).equals("Range", ignoreCase = true)) {
                rangeHeader = line.substring(separator + 1).trim()
            }
        }
        val path = parts[1].substringBefore('?')
        val token = path.substringAfter("/media/", "").substringBefore('/')
        val resource = resources[token]
        if (resource == null) {
            writeResponse(socket, 404, "Not Found", emptyMap(), ByteArray(0), headOnly = true)
            return
        }
        val requested = parseRange(rangeHeader, resource.contentLength)
        val start = requested?.first ?: 0L
        val endExclusive = requested?.second ?: resource.contentLength
        val length = if (resource.contentLength >= 0L) (endExclusive - start).coerceAtLeast(0L) else -1L
        val headers = linkedMapOf(
            "Content-Type" to resource.mimeType.ifBlank { "application/octet-stream" },
            "Accept-Ranges" to "bytes",
            "Cache-Control" to "no-store",
            "Connection" to "close",
        )
        if (length >= 0L) headers["Content-Length"] = length.toString()
        if (requested != null) headers["Content-Range"] = "bytes $start-${endExclusive - 1}/${resource.contentLength}"
        val status = if (requested != null) 206 to "Partial Content" else 200 to "OK"
        val output = socket.getOutputStream()
        val headerBytes = buildHeader(status.first, status.second, headers).toByteArray(Charsets.UTF_8)
        output.write(headerBytes)
        if (parts[0] == "GET") {
            val stream = runCatching { resource.open(start, endExclusive) }.getOrNull()
            if (stream != null) {
                stream.buffered().use { source ->
                    val buffer = ByteArray(64 * 1024)
                    var remaining = length
                    while (true) {
                        val max = if (remaining >= 0L) minOf(buffer.size.toLong(), remaining).toInt() else buffer.size
                        if (max <= 0) break
                        val count = source.read(buffer, 0, max)
                        if (count < 0) break
                        if (count == 0) continue
                        output.write(buffer, 0, count)
                        if (remaining > 0L) remaining -= count
                    }
                }
            }
        }
        output.flush()
    }

    private fun writeResponse(
        socket: Socket,
        code: Int,
        reason: String,
        headers: Map<String, String>,
        body: ByteArray,
        headOnly: Boolean,
    ) {
        val output = socket.getOutputStream()
        val all = headers + mapOf("Content-Length" to body.size.toString(), "Connection" to "close")
        output.write(buildHeader(code, reason, all).toByteArray(Charsets.UTF_8))
        if (!headOnly) output.write(body)
        output.flush()
    }

    private fun buildHeader(code: Int, reason: String, headers: Map<String, String>): String = buildString {
        append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        headers.forEach { (key, value) -> append(key).append(": ").append(value).append("\r\n") }
        append("\r\n")
    }

    private fun readAsciiLine(input: InputStream): String? {
        val bytes = ArrayList<Byte>(128)
        while (true) {
            val value = input.read()
            if (value < 0) return if (bytes.isEmpty()) null else bytes.toByteArray().toString(Charsets.US_ASCII)
            if (value == '\n'.code) break
            if (value != '\r'.code) bytes.add(value.toByte())
        }
        return bytes.toByteArray().toString(Charsets.US_ASCII)
    }

    private fun parseRange(header: String?, length: Long): Pair<Long, Long>? {
        if (header == null || length <= 0L || !header.startsWith("bytes=", ignoreCase = true)) return null
        val value = header.substringAfter('=').substringBefore(',').trim()
        if (value.isEmpty()) return null
        val startText = value.substringBefore('-').trim()
        val endText = value.substringAfter('-', "").trim()
        return runCatching {
            if (startText.isEmpty()) {
                val suffix = endText.toLong().coerceIn(1L, length)
                length - suffix to length
            } else {
                val start = startText.toLong().coerceIn(0L, length - 1)
                val end = if (endText.isBlank()) length - 1 else endText.toLong().coerceIn(start, length - 1)
                start to end + 1
            }
        }.getOrNull()
    }

    override fun close() {
        running.set(false)
        runCatching { server?.close() }
        server = null
        resources.clear()
    }

    companion object {
        fun byteArrayResource(
            bytes: ByteArray,
            mimeType: String = "audio/mpeg",
            displayName: String = "audio.mp3",
        ): RelayResource = RelayResource(mimeType, bytes.size.toLong(), displayName) { start, end ->
            ByteArrayInputStream(bytes, start.toInt(), (end - start).toInt())
        }

        fun localIpv4Address(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
