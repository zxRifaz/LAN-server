package com.example.lanserver

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class SimpleHttpServer(
    private val port: Int,
    private val rootDir: File,
    private val onLog: (String) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()

    fun start() {
        if (running.getAndSet(true)) return
        if (!rootDir.exists()) rootDir.mkdirs()

        executor.execute {
            try {
                serverSocket = ServerSocket(port)
                onLog("Listening on port $port")
                while (running.get()) {
                    val client = serverSocket?.accept() ?: break
                    executor.execute { handleClient(client) }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    onLog("Server error: ${e.message}")
                }
            } finally {
                stop()
            }
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        executor.shutdownNow()
        onLog("Server stopped")
    }

    private fun handleClient(socket: Socket) {
        socket.use {
            try {
                it.soTimeout = 15000
                val input = BufferedInputStream(it.getInputStream())
                val output = BufferedOutputStream(it.getOutputStream())

                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.US)
                val rawPath = parts[1].substringBefore("?")

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase(Locale.US)] =
                            line.substring(idx + 1).trim()
                    }
                }

                val clientIp = it.inetAddress?.hostAddress ?: "unknown"
                onLog("$clientIp  $method $rawPath")

                when {
                    method == "GET" && (rawPath == "/" || rawPath == "/index.html") -> {
                        sendHtml(output, buildIndexHtml())
                    }

                    method == "GET" && rawPath == "/api/files" -> {
                        sendJson(output, buildFilesJson())
                    }

                    method == "GET" && rawPath.startsWith("/download/") -> {
                        val name = safeFileName(rawPath.removePrefix("/download/"))
                        val file = File(rootDir, name)
                        if (name.isEmpty() || !file.isFile) {
                            sendText(output, 404, "Not Found", "File not found")
                        } else {
                            sendFile(output, file)
                        }
                    }

                    method == "POST" && rawPath == "/upload" -> {
                        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
                        val rawName = headers["x-filename"] ?: "upload_${System.currentTimeMillis()}"
                        val fileName = safeFileName(rawName)
                        if (contentLength <= 0L || fileName.isEmpty()) {
                            sendText(output, 400, "Bad Request", "Missing file data or filename")
                            return
                        }
                        val target = File(rootDir, fileName)
                        FileOutputStream(target).use { fos ->
                            val buf = ByteArray(16 * 1024)
                            var remaining = contentLength
                            while (remaining > 0) {
                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                val read = input.read(buf, 0, toRead)
                                if (read == -1) break
                                fos.write(buf, 0, read)
                                remaining -= read
                            }
                        }
                        sendJson(output, "{\"ok\":true,\"name\":\"${escapeJson(fileName)}\"}")
                    }

                    method == "DELETE" && rawPath.startsWith("/delete/") -> {
                        val name = safeFileName(rawPath.removePrefix("/delete/"))
                        val file = File(rootDir, name)
                        if (name.isNotEmpty() && file.isFile && file.delete()) {
                            sendJson(output, "{\"ok\":true}")
                        } else {
                            sendText(output, 404, "Not Found", "File not found")
                        }
                    }

                    else -> {
                        sendText(output, 404, "Not Found", "Unknown endpoint: $rawPath")
                    }
                }
                output.flush()
            } catch (e: Exception) {
                onLog("Request error: ${e.message}")
            }
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val end = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, end, Charsets.UTF_8)
            }
            out.write(b)
            prev = b
        }
    }

    private fun safeFileName(raw: String): String {
        val decoded = try {
            URLDecoder.decode(raw, "UTF-8")
        } catch (_: Exception) {
            raw
        }
        return File(decoded).name.replace("..", "")
    }

    private fun sendText(out: BufferedOutputStream, code: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        out.write(
            ("HTTP/1.1 $code $reason\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
        )
        out.write(bytes)
    }

    private fun sendHtml(out: BufferedOutputStream, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        out.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
        )
        out.write(bytes)
    }

    private fun sendJson(out: BufferedOutputStream, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        out.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
        )
        out.write(bytes)
    }

    private fun sendFile(out: BufferedOutputStream, file: File) {
        val mime = guessMimeType(file.name)
        val encodedName = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
        out.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: $mime\r\n" +
                "Content-Disposition: attachment; filename*=UTF-8''$encodedName\r\n" +
                "Content-Length: ${file.length()}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
        )
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read == -1) break
                out.write(buf, 0, read)
            }
        }
    }

    private fun buildFilesJson(): String {
        val files = rootDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name.lowercase(Locale.US) } ?: emptyList()
        val items = files.joinToString(",") { f ->
            "{\"name\":\"${escapeJson(f.name)}\",\"size\":${f.length()},\"modified\":${f.lastModified()}}"
        }
        return "[$items]"
    }

    private fun buildIndexHtml(): String {
        val files = rootDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name.lowercase(Locale.US) } ?: emptyList()
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val rows = if (files.isEmpty()) {
            "<tr><td colspan='4' style='text-align:center;color:#777;padding:24px'>No shared files yet. Upload one above.</td></tr>"
        } else {
            files.joinToString("\n") { f ->
                val enc = URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
                val safeName = f.name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                "<tr>" +
                    "<td><a href='/download/$enc'>$safeName</a></td>" +
                    "<td>${formatSize(f.length())}</td>" +
                    "<td>${df.format(Date(f.lastModified()))}</td>" +
                    "<td><button class='del' onclick=\"delFile('$enc')\">Delete</button></td>" +
                    "</tr>"
            }
        }

        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Android LAN Server</title>
<style>
  body { font-family: system-ui, -apple-system, sans-serif; max-width: 820px; margin: 24px auto; padding: 0 16px; background: #f6f8fa; color: #1f2328; }
  h1 { margin-bottom: 4px; font-size: 1.6rem; }
  .card { background: #fff; border: 1px solid #d0d7de; border-radius: 12px; padding: 16px; margin-top: 16px; }
  .row { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
  button { background: #1a73e8; color: #fff; border: none; border-radius: 8px; padding: 8px 14px; cursor: pointer; font-size: 0.9rem; }
  button.del { background: #d93025; padding: 5px 10px; font-size: 0.8rem; }
  table { width: 100%; border-collapse: collapse; margin-top: 8px; }
  th, td { text-align: left; padding: 10px 8px; border-bottom: 1px solid #eaeef2; font-size: 0.92rem; }
  a { color: #1a73e8; text-decoration: none; word-break: break-all; }
  a:hover { text-decoration: underline; }
  #msg { margin-top: 8px; font-size: 0.88rem; color: #555; }
</style>
</head>
<body>
  <h1>Android LAN Server</h1>
  <div style="color:#57606a;font-size:0.92rem">Upload or download files over your local Wi-Fi network.</div>

  <div class="card">
    <div class="row">
      <input type="file" id="fileInput">
      <button onclick="uploadFile()">Upload File</button>
    </div>
    <div id="msg"></div>
  </div>

  <div class="card">
    <table>
      <thead><tr><th>File</th><th>Size</th><th>Modified</th><th>Action</th></tr></thead>
      <tbody>$rows</tbody>
    </table>
  </div>

<script>
async function uploadFile() {
  const input = document.getElementById('fileInput');
  const msg = document.getElementById('msg');
  if (!input.files.length) { msg.textContent = 'Select a file first.'; return; }
  const file = input.files[0];
  msg.textContent = 'Uploading ' + file.name + '...';
  try {
    const res = await fetch('/upload', {
      method: 'POST',
      headers: { 'X-Filename': encodeURIComponent(file.name) },
      body: file
    });
    if (!res.ok) throw new Error('HTTP ' + res.status);
    msg.textContent = 'Uploaded!';
    setTimeout(() => location.reload(), 400);
  } catch (e) {
    msg.textContent = 'Upload failed: ' + e.message;
  }
}

async function delFile(encodedName) {
  if (!confirm('Delete this file?')) return;
  const res = await fetch('/delete/' + encodedName, { method: 'DELETE' });
  if (res.ok) location.reload();
  else alert('Delete failed');
}
</script>
</body>
</html>"""
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun guessMimeType(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "html", "htm" -> "text/html; charset=utf-8"
            "txt", "log", "md" -> "text/plain; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js" -> "application/javascript; charset=utf-8"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "pdf" -> "application/pdf"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    private fun escapeJson(value: String): String {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}
