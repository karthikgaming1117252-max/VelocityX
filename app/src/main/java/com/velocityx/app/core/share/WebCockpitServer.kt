package com.velocityx.app.core.share

import android.content.Context
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.security.SecurityUtils
import com.velocityx.app.core.util.DeviceStorageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

interface WebCockpitCallbacks {
    fun getDownloads(): List<DownloadItem>
    fun onAddUrl(url: String): Boolean
    fun onPause(id: String)
    fun onResume(id: String)
    fun onFileDropped(fileName: String, savedPath: String)
}

/**
 * Embedded PC/Laptop Live Web Cockpit & Zero-Internet Live Sync Drop server.
 * Accessible only via its random token URL on the local Wi-Fi/hotspot LAN.
 */
class WebCockpitServer(private val context: Context) {

    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()

    @Volatile private var activeUrl: String? = null
    @Volatile private var tokenPrefix: String = ""
    @Volatile private var callbacks: WebCockpitCallbacks? = null

    fun isRunning(): Boolean = running.get()
    fun currentUrl(): String? = activeUrl

    fun start(cb: WebCockpitCallbacks): Result<String> = runCatching {
        stop()
        callbacks = cb
        val ip = LocalFileShareServer.findLanIpv4Address() ?: "127.0.0.1"
        val socket = ServerSocket(0)
        val port = socket.localPort
        val tokenBytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
        val token = tokenBytes.joinToString("") { "%02x".format(it) }
        tokenPrefix = "/$token"
        val url = "http://$ip:$port$tokenPrefix/"
        activeUrl = url
        serverSocket = socket
        running.set(true)

        executor.execute {
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client) }
            }
        }
        url
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeUrl = null
        callbacks = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 30_000
                val input = BufferedInputStream(s.getInputStream(), 64 * 1024)
                val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)

                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val fullTarget = parts[1]
                val path = fullTarget.substringBefore('?')
                val query = fullTarget.substringAfter('?', "")

                var contentLength = 0L
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                    }
                }

                if (!path.startsWith(tokenPrefix)) {
                    writeResponse(out, 403, "text/plain", "Forbidden".toByteArray())
                    return
                }
                val relPath = path.removePrefix(tokenPrefix).ifBlank { "/" }
                val cb = callbacks ?: return

                when {
                    method == "GET" && relPath == "/" -> {
                        writeResponse(out, 200, "text/html; charset=utf-8", buildDashboardHtml().toByteArray(Charsets.UTF_8))
                    }
                    method == "GET" && relPath == "/api/status" -> {
                        val list = cb.getDownloads()
                        val totalSpeed = list.sumOf { it.currentSpeedBps }
                        val activeConns = list.sumOf { it.activeConnections }
                        val arr = JSONArray()
                        list.take(30).forEach { d ->
                            arr.put(
                                JSONObject()
                                    .put("id", d.id)
                                    .put("fileName", d.fileName)
                                    .put("status", d.status.name)
                                    .put("progress", (d.progress * 100f).toInt())
                                    .put("speedBps", d.currentSpeedBps)
                                    .put("activeConnections", d.activeConnections)
                                    .put("downloadedBytes", d.downloadedBytes)
                                    .put("totalBytes", d.totalBytes)
                            )
                        }
                        val payload = JSONObject()
                            .put("totalSpeedBps", totalSpeed)
                            .put("activeConnections", activeConns)
                            .put("downloads", arr)
                            .toString()
                        writeResponse(out, 200, "application/json", payload.toByteArray(Charsets.UTF_8))
                    }
                    method == "POST" && relPath == "/api/add" -> {
                        val body = readFixedBytes(input, contentLength.coerceAtMost(16_384L).toInt()).toString(Charsets.UTF_8)
                        val url = runCatching { JSONObject(body).optString("url") }.getOrDefault("").trim()
                        val ok = url.isNotEmpty() && cb.onAddUrl(url)
                        writeResponse(out, if (ok) 200 else 400, "application/json", """{"ok":$ok}""".toByteArray())
                    }
                    method == "POST" && relPath == "/api/pause" -> {
                        val body = readFixedBytes(input, contentLength.coerceAtMost(4_096L).toInt()).toString(Charsets.UTF_8)
                        val id = runCatching { JSONObject(body).optString("id") }.getOrDefault("")
                        if (id.isNotBlank()) cb.onPause(id)
                        writeResponse(out, 200, "application/json", """{"ok":true}""".toByteArray())
                    }
                    method == "POST" && relPath == "/api/resume" -> {
                        val body = readFixedBytes(input, contentLength.coerceAtMost(4_096L).toInt()).toString(Charsets.UTF_8)
                        val id = runCatching { JSONObject(body).optString("id") }.getOrDefault("")
                        if (id.isNotBlank()) cb.onResume(id)
                        writeResponse(out, 200, "application/json", """{"ok":true}""".toByteArray())
                    }
                    method == "POST" && relPath == "/api/drop" -> {
                        val rawName = query.split('&')
                            .firstOrNull { it.startsWith("name=") }
                            ?.substringAfter('=')
                            ?.let { URLDecoder.decode(it, "UTF-8") }
                            ?.ifBlank { "dropped_file.bin" }
                            ?: "dropped_file.bin"
                        val safeName = SecurityUtils.sanitizeFileName(rawName)
                        val tempFile = File(context.cacheDir, "drop_${System.currentTimeMillis()}_$safeName")
                        var remaining = contentLength
                        val buf = ByteArray(128 * 1024)
                        FileOutputStream(tempFile).use { fos ->
                            while (remaining > 0L) {
                                val r = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                                if (r == -1) break
                                fos.write(buf, 0, r)
                                remaining -= r
                            }
                        }
                        val exported = DeviceStorageManager.exportToVelocityFolder(
                            context = context,
                            sourceFile = tempFile,
                            displayName = safeName,
                            mimeType = "application/octet-stream",
                            subFolder = com.velocityx.app.core.util.SmartFolderRouter.categorySubfolder(safeName, true)
                        )
                        val savedPath = exported ?: tempFile.absolutePath
                        if (exported != null) tempFile.delete()
                        cb.onFileDropped(safeName, savedPath)
                        writeResponse(
                            out,
                            200,
                            "application/json",
                            JSONObject().put("ok", true).put("fileName", safeName).toString().toByteArray()
                        )
                    }
                    else -> {
                        writeResponse(out, 404, "text/plain", "Not Found".toByteArray())
                    }
                }
            }
        }
    }

    private fun writeResponse(out: BufferedOutputStream, code: Int, contentType: String, body: ByteArray) {
        val statusText = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            else -> "Not Found"
        }
        val header = "HTTP/1.1 $code $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
            b = input.read()
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }

    private fun readFixedBytes(input: BufferedInputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val r = input.read(out, offset, length - offset)
            if (r == -1) break
            offset += r
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private fun buildDashboardHtml(): String = """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <title>Velocity X — Web Cockpit</title>
          <style>
            body{background:#07090e;color:#e6edf3;font-family:system-ui,-apple-system,sans-serif;margin:0;padding:18px;max-width:780px;margin-inline:auto}
            .brand{font-size:24px;font-weight:900;letter-spacing:1.5px;margin-bottom:4px}.brand span{color:#2e9bff}
            .sub{color:#8b949e;font-size:12px;margin-bottom:16px}
            .card{background:#0d1117;border:1px solid #1f2a3a;border-radius:14px;padding:14px;margin-bottom:14px}
            .speed{font-size:28px;font-weight:800;color:#58b2ff}
            input,button{border-radius:10px;border:1px solid #26354a;padding:10px 12px;font-size:14px}
            input[type=text]{background:#131a24;color:#e6edf3;width:calc(100% - 130px);box-sizing:border-box}
            button{background:#2e9bff;color:#031326;font-weight:700;cursor:pointer;border:none}
            button.sec{background:#1c2533;color:#e6edf3}
            .row{display:flex;justify-content:space-between;align-items:center;gap:8px;margin-top:8px}
            .bar{height:6px;background:#1b2432;border-radius:4px;overflow:hidden;margin-top:6px}
            .fill{height:100%;background:linear-gradient(90deg,#2e9bff,#22c55e)}
            .muted{color:#8b949e;font-size:12px}
          </style>
        </head>
        <body>
          <div class="brand">VELOCITY <span>X</span> COCKPIT</div>
          <div class="sub">Zero-Cloud Local Wi-Fi Control &amp; Live Sync Drop</div>
          <div class="card">
            <div class="muted">LIVE SPEED</div>
            <div class="speed" id="totalSpeed">0 B/s</div>
            <div class="muted" id="totalConns">0 active streams</div>
          </div>
          <div class="card">
            <div style="font-weight:700;margin-bottom:8px">Send Download Link to Phone</div>
            <div class="row">
              <input type="text" id="urlInput" placeholder="https://example.com/file.zip" />
              <button onclick="addUrl()">TURBO</button>
            </div>
            <div class="muted" id="addMsg" style="margin-top:6px"></div>
          </div>
          <div class="card">
            <div style="font-weight:700;margin-bottom:8px">Live Sync Drop (Send File → Velocity X Folder)</div>
            <input type="file" id="fileDrop" style="width:100%;background:#131a24;color:#e6edf3" />
            <div class="row">
              <span class="muted" id="dropMsg">No cloud • Direct over Wi-Fi</span>
              <button onclick="dropFile()">Send File</button>
            </div>
          </div>
          <div class="card">
            <div style="font-weight:700;margin-bottom:8px">Downloads</div>
            <div id="list" class="muted">Loading...</div>
          </div>
          <script>
            const fmt=b=>{if(!b||b<0)return '0 B';const u=['B','KB','MB','GB'];let i=0;while(b>=1024&&i<3){b/=1024;i++;}return b.toFixed(i?1:0)+' '+u[i];};
            async function addUrl(){
              const u=document.getElementById('urlInput').value.trim();
              if(!u)return;
              const r=await fetch('api/add',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({url:u})});
              const d=await r.json();
              document.getElementById('addMsg').textContent=d.ok?'Queued on phone in TURBO mode!':'Invalid URL';
              if(d.ok)document.getElementById('urlInput').value='';
            }
            async function dropFile(){
              const f=document.getElementById('fileDrop').files[0];
              if(!f)return;
              document.getElementById('dropMsg').textContent='Uploading '+f.name+'...';
              const r=await fetch('api/drop?name='+encodeURIComponent(f.name),{method:'POST',body:f});
              const d=await r.json();
              document.getElementById('dropMsg').textContent=d.ok?('Saved '+d.fileName+' to Velocity X folder!'):'Upload failed';
            }
            async function act(type,id){await fetch('api/'+type,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id})});poll();}
            async function poll(){
              try{
                const r=await fetch('api/status');
                const s=await r.json();
                document.getElementById('totalSpeed').textContent=fmt(s.totalSpeedBps)+'/s';
                document.getElementById('totalConns').textContent=s.activeConnections+' active streams';
                document.getElementById('list').innerHTML=s.downloads.map(d=>`
                  <div style="margin-bottom:12px">
                    <div class="row">
                      <span style="color:#e6edf3;font-weight:600">${'$'}{d.fileName}</span>
                      <span class="muted">${'$'}{d.progress}% • ${'$'}{fmt(d.speedBps)}/s</span>
                    </div>
                    <div class="bar"><div class="fill" style="width:${'$'}{d.progress}%"></div></div>
                    <div class="row">
                      <span class="muted">${'$'}{d.status}</span>
                      <span>
                        ${'$'}{d.status==='DOWNLOADING'?`<button class="sec" onclick="act('pause','${'$'}{d.id}')">Pause</button>`:''}
                        ${'$'}{d.status==='PAUSED'||d.status==='FAILED'?`<button class="sec" onclick="act('resume','${'$'}{d.id}')">Resume</button>`:''}
                      </span>
                    </div>
                  </div>`).join('') || 'No downloads yet.';
              }catch(e){}
            }
            poll();setInterval(poll,1000);
          </script>
        </body>
        </html>
    """.trimIndent()
}
