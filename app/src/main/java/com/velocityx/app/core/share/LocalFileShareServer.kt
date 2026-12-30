package com.velocityx.app.core.share

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ActiveShareSession(
    val fileName: String,
    val shareUrl: String,
    val port: Int,
    val totalBytes: Long,
    val bytesServed: Long = 0L
)

/**
 * Embedded zero-dependency HTTP/1.1 LAN file server for Phone-to-Any-Device QR Sharing.
 * Supports HTTP Range (206 Partial Content) so browsers and downloaders on iPhone/PC/Android
 * can resume or stream straight from this phone over Wi-Fi/Hotspot with zero internet.
 */
class LocalFileShareServer {

    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private val bytesServed = AtomicLong(0L)

    @Volatile private var activeSession: ActiveShareSession? = null
    @Volatile private var expectedPathPrefix: String = ""
    @Volatile private var sharedFile: File? = null
    @Volatile private var sharedUri: Uri? = null
    @Volatile private var sharedContext: Context? = null
    @Volatile private var sharedMime: String = "application/octet-stream"
    @Volatile private var sharedSize: Long = 0L

    fun startSharing(
        context: Context,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        localFile: File? = null,
        contentUri: Uri? = null
    ): Result<ActiveShareSession> = runCatching {
        stop()

        val validFile = localFile?.takeIf { it.exists() && it.isFile }
        val resolvedSize = when {
            validFile != null -> validFile.length()
            totalBytes > 0L -> totalBytes
            contentUri != null -> queryUriSize(context, contentUri)
            else -> 0L
        }
        require(validFile != null || contentUri != null) { "File is not accessible on device storage" }

        val lanIp = findLanIpv4Address() ?: "127.0.0.1"
        val socket = ServerSocket(0)
        val port = socket.localPort
        val tokenBytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
        val token = tokenBytes.joinToString("") { "%02x".format(it) }
        val encodedName = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")

        expectedPathPrefix = "/$token/"
        sharedFile = validFile
        sharedUri = contentUri
        sharedContext = context.applicationContext
        sharedMime = mimeType.ifBlank { "application/octet-stream" }
        sharedSize = resolvedSize
        bytesServed.set(0L)

        val url = "http://$lanIp:$port/$token/$encodedName"
        val session = ActiveShareSession(
            fileName = fileName,
            shareUrl = url,
            port = port,
            totalBytes = resolvedSize
        )
        serverSocket = socket
        activeSession = session
        running.set(true)

        executor.execute {
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client) }
            }
        }
        session
    }

    fun currentSession(): ActiveShareSession? = activeSession?.copy(bytesServed = bytesServed.get())

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSession = null
        sharedFile = null
        sharedUri = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawPath = parts[1].substringBefore('?')

                var rangeHeader: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    }
                }

                val out = BufferedOutputStream(s.getOutputStream(), 256 * 1024)
                if (!rawPath.startsWith(expectedPathPrefix) || (method != "GET" && method != "HEAD")) {
                    val msg = "Not Found".toByteArray()
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: ${msg.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(msg)
                    out.flush()
                    return
                }

                val total = sharedSize
                val (start, end, isPartial) = parseRange(rangeHeader, total)
                val contentLen = if (total > 0L) (end - start + 1L) else -1L
                val safeName = activeSession?.fileName?.replace("\"", "_") ?: "download.bin"

                val headers = buildString {
                    append(if (isPartial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                    append("Content-Type: $sharedMime\r\n")
                    append("Content-Disposition: attachment; filename=\"$safeName\"\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    if (contentLen >= 0L) append("Content-Length: $contentLen\r\n")
                    if (isPartial && total > 0L) append("Content-Range: bytes $start-$end/$total\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.US_ASCII))
                if (method == "HEAD") {
                    out.flush()
                    return
                }

                val buf = ByteArray(256 * 1024)
                var remaining = if (contentLen >= 0L) contentLen else Long.MAX_VALUE
                openInputStream()?.use { input ->
                    if (start > 0L) {
                        var toSkip = start
                        while (toSkip > 0L) {
                            val skipped = input.skip(toSkip)
                            if (skipped <= 0L) break
                            toSkip -= skipped
                        }
                    }
                    while (running.get() && remaining > 0L) {
                        val toRead = minOf(buf.size.toLong(), remaining).toInt()
                        val read = input.read(buf, 0, toRead)
                        if (read == -1) break
                        out.write(buf, 0, read)
                        remaining -= read
                        bytesServed.addAndGet(read.toLong())
                    }
                }
                out.flush()
            }
        }
    }

    private fun openInputStream(): java.io.InputStream? {
        sharedFile?.let { f ->
            if (f.exists()) return FileInputStream(f)
        }
        val uri = sharedUri ?: return null
        val ctx = sharedContext ?: return null
        return ctx.contentResolver.openInputStream(uri)
    }

    private fun queryUriSize(context: Context, uri: Uri): Long {
        return runCatching {
            val pfd: ParcelFileDescriptor? = context.contentResolver.openFileDescriptor(uri, "r")
            pfd?.use { it.statSize } ?: 0L
        }.getOrDefault(0L)
    }

    private fun parseRange(header: String?, total: Long): Triple<Long, Long, Boolean> {
        if (header.isNullOrBlank() || total <= 0L || !header.startsWith("bytes=")) {
            return Triple(0L, (total - 1L).coerceAtLeast(0L), false)
        }
        val spec = header.removePrefix("bytes=").substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash == -1) return Triple(0L, total - 1L, false)
        val sStr = spec.substring(0, dash).trim()
        val eStr = spec.substring(dash + 1).trim()
        val start = sStr.toLongOrNull()?.coerceIn(0L, total - 1L) ?: 0L
        val end = eStr.toLongOrNull()?.coerceIn(start, total - 1L) ?: (total - 1L)
        return Triple(start, end, true)
    }

    companion object {
        fun findLanIpv4Address(): String? {
            return runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
                var fallback: String? = null
                for (iface in ifaces) {
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    for (addr in addrs) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (iface.name.contains("wlan", true) || iface.name.contains("ap", true)) {
                                return@runCatching ip
                            }
                            if (fallback == null) fallback = ip
                        }
                    }
                }
                fallback
            }.getOrNull()
        }
    }
}
