package app.pikapika.nativeclient

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.io.*
import java.net.*
import java.util.UUID
import kotlinx.coroutines.*

/** Only completed downloads are exposed while the user keeps the share open. */
internal class LanShare(private val context: Context) : Closeable {
    private val listener = ServerSocket(0)
    private val prefix = "/" + UUID.randomUUID().toString()
    private val active = java.util.concurrent.atomic.AtomicReference<Socket?>()
    val links: List<String> =
        java.util.Collections.list(NetworkInterface.getNetworkInterfaces())
            .flatMap { java.util.Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { "http://${it.hostAddress}:${listener.localPort}$prefix/" }
            .distinct()

    private fun escape(s: String) = android.text.TextUtils.htmlEncode(s)

    private fun send(out: OutputStream, type: String, bytes: ByteArray) {
        out.write(
            "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
                .toByteArray()
        )
        out.write(bytes)
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 5000
        val input = socket.getInputStream().buffered()
        val request = ByteArrayOutputStream()
        while (request.size() < 4096) {
            val b = input.read()
            if (b < 0 || b == 10) break
            request.write(b)
        }
        val parts = request.toString("US-ASCII").trim().split(" ")
        val out = socket.getOutputStream().buffered()
        val path = parts.getOrNull(1).orEmpty()
        val tasks = Downloads.list(context).filter { it.state == "已完成" }
        if (parts.firstOrNull() != "GET" || !path.startsWith("$prefix/")) {
            out.write(
                "HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                    .toByteArray()
            )
        } else {
            val segments = path.removePrefix("$prefix/").split("/")
            val task = tasks.find { it.key == segments.first() }
            when {
                path == "$prefix/archive.cbz" && tasks.isNotEmpty() -> {
                    val archive =
                        java.io.File.createTempFile("lan-export", ".cbz", context.cacheDir)
                    try {
                        Transfer.export(context, tasks, android.net.Uri.fromFile(archive))
                        out.write(
                            "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename=pikapika.cbz\r\nContent-Length: ${archive.length()}\r\nConnection: close\r\n\r\n"
                                .toByteArray()
                        )
                        archive.inputStream().use { it.copyTo(out) }
                    } finally {
                        archive.delete()
                    }
                }
                path == "$prefix/" -> {
                    val html =
                        tasks.joinToString("") {
                            "<li><a href='${it.key}/'>${escape(it.book.title)} · ${escape(it.chapter.name)}</a></li>"
                        }
                    send(
                        out,
                        "text/html; charset=utf-8",
                        "<meta charset=utf-8><meta name=viewport content='width=device-width'><h1>离线书架</h1><a href='archive.cbz'>下载归档</a><ul>$html</ul>"
                            .toByteArray(),
                    )
                }
                task != null && segments.size == 2 && segments.last().isEmpty() -> {
                    val imgs =
                        (0 until task.count).joinToString("") {
                            "<img loading=lazy style='display:block;max-width:100%;margin:auto' src='$it'>"
                        }
                    send(
                        out,
                        "text/html; charset=utf-8",
                        "<meta charset=utf-8><meta name=viewport content='width=device-width'><h1>${escape(task.chapter.name)}</h1>$imgs"
                            .toByteArray(),
                    )
                }
                task != null &&
                    segments.size == 2 &&
                    (segments[1].toIntOrNull() ?: -1) in 0 until task.count -> {
                    val file =
                        File(Downloads.directory(context, task.key), "${segments[1].toInt()}.img")
                    file.inputStream().use { stream ->
                        val b = stream.buffered()
                        val mime =
                            URLConnection.guessContentTypeFromStream(b)
                                ?: "application/octet-stream"
                        out.write(
                            "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${file.length()}\r\nConnection: close\r\n\r\n"
                                .toByteArray()
                        )
                        b.copyTo(out)
                    }
                }
                else ->
                    out.write(
                        "HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                            .toByteArray()
                    )
            }
        }
        out.flush()
    }

    fun run() {
        while (!listener.isClosed) {
            val socket =
                try {
                    listener.accept()
                } catch (e: SocketException) {
                    if (listener.isClosed) return else throw e
                }
            active.set(socket)
            try {
                socket.use { serve(it) }
            } catch (_: IOException) {} finally {
                active.compareAndSet(socket, null)
            }
        }
    }

    override fun close() {
        listener.close()
        active.getAndSet(null)?.close()
    }
}

@Composable
internal fun LanShareControl() {
    val c = LocalContext.current
    var receive by remember { mutableStateOf(false) }
    var received by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(false) }
    var links by remember { mutableStateOf(emptyList<String>()) }
    var error by remember { mutableStateOf("") }
    DisposableEffect(enabled) {
        val job = SupervisorJob()
        val resource = java.util.concurrent.atomic.AtomicReference<LanShare?>()
        if (enabled)
            CoroutineScope(job + Dispatchers.IO).launch {
                try {
                    val server = LanShare(c)
                    server.use {
                        resource.set(server)
                        ensureActive()
                        withContext(Dispatchers.Main) {
                            links = server.links
                            error = if (links.isEmpty()) "未找到局域网地址" else ""
                        }
                        server.run()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { error = e.message.orEmpty() }
                }
            }
        onDispose {
            job.cancel()
            resource.getAndSet(null)?.close()
        }
    }
    if (receive)
        FormDialog("从局域网接收", listOf("发送设备显示的共享链接"), { receive = false }) { v ->
            val count = withContext(Dispatchers.IO) { receiveArchive(c, v[0]) }
            received = "已导入 " + count + " 章"
            receive = false
        }
    Column {
        TextButton(onClick = { receive = true }) { Text("从另一设备接收") }
        if (received.isNotEmpty()) Text(received)
        TextButton(
            onClick = {
                enabled = !enabled
                links = emptyList()
                error = ""
            }
        ) {
            Text(if (enabled) "停止局域网共享" else "局域网共享")
        }
        if (enabled) {
            Text("同一局域网内打开以下链接。离开下载页后共享关闭。")
            SelectionContainer { Text(links.joinToString("\n")) }
            Text(error)
        }
    }
}

private fun receiveArchive(c: Context, address: String): Int {
    val url = java.net.URI(address.trim())
    val host = url.host.orEmpty()
    require(
        url.scheme == "http" &&
            host.matches(Regex("[0-9.]+")) &&
            url.port in 1..65535 &&
            url.path.matches(Regex("/[0-9a-fA-F-]{36}/?"))
    ) {
        "请输入发送端显示的完整共享链接"
    }
    val ip = InetAddress.getByName(host)
    require(ip.isSiteLocalAddress || ip.isLoopbackAddress) { "仅支持局域网地址" }
    val tmp = File.createTempFile("lan-receive", ".cbz", c.cacheDir)
    try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(ip, url.port), 8000)
            socket.soTimeout = 120000
            socket
                .getOutputStream()
                .write(
                    ("GET " +
                            url.path.trimEnd('/') +
                            "/archive.cbz HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n")
                        .toByteArray()
                )
            val input = socket.getInputStream().buffered()
            fun line(): String {
                val bytes = ByteArrayOutputStream()
                while (bytes.size() < 4096) {
                    val b = input.read()
                    check(b >= 0) { "传输提前结束" }
                    if (b == 10) return bytes.toString("US-ASCII").trimEnd('\r')
                    bytes.write(b)
                }
                error("无效响应")
            }
            require(line().startsWith("HTTP/1.1 200 ")) { "设备未提供可下载的归档" }
            var length = -1L
            for (i in 0..64) {
                val h = line()
                if (h.isEmpty()) break
                if (h.startsWith("content-length:", true))
                    length = h.substringAfter(':').trim().toLong()
            }
            require(length > 0 && length < tmp.usableSpace / 2) { "归档大小无效或存储空间不足" }
            tmp.outputStream().use { output ->
                var left = length
                val buf = ByteArray(32768)
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    check(n > 0) { "传输中断" }
                    output.write(buf, 0, n)
                    left -= n
                }
            }
        }
        return Transfer.import(c, android.net.Uri.fromFile(tmp))
    } finally {
        tmp.delete()
    }
}
