package app.pikapika.nativeclient

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal object Transfer {
    fun export(c: Context, tasks: List<Download>, uri: Uri) {
        require(tasks.isNotEmpty() && tasks.all { it.state == "已完成" }) { "没有可导出的完整章节" }
        val meta = JSONArray()
        tasks.forEach { meta.put(JSONObject(it.encode())) }
        ZipOutputStream(checkNotNull(c.contentResolver.openOutputStream(uri, "wt")).buffered())
            .use { zip ->
                zip.putNextEntry(ZipEntry("chapters.json"))
                zip.write(meta.toString().toByteArray())
                zip.closeEntry()
                tasks.forEachIndexed { chapter, t ->
                    repeat(t.count) { i ->
                        val file = File(Downloads.directory(c, t.key), "$i.img")
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(file.path, opts)
                        val ext =
                            when (opts.outMimeType) {
                                "image/png" -> "png"
                                "image/webp" -> "webp"
                                "image/gif" -> "gif"
                                else -> "jpg"
                            }
                        zip.putNextEntry(
                            ZipEntry("%04d/%05d.%s".format(java.util.Locale.ROOT, chapter, i, ext))
                        )
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
    }

    fun import(c: Context, uri: Uri): Int {
        val archive = File.createTempFile("incoming", ".zip", c.cacheDir)
        val staged = mutableListOf<Download>()
        try {
            checkNotNull(c.contentResolver.openInputStream(uri)).use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            ZipFile(archive).use { zip ->
                val entries = zip.entries().asSequence().toList()
                val meta = zip.getEntry("chapters.json")
                val data =
                    if (meta == null) null
                    else {
                        require(meta.size in 1..2_000_000)
                        JSONArray(zip.getInputStream(meta).bufferedReader().use { it.readText() })
                    }
                val images =
                    entries
                        .filter {
                            !it.isDirectory &&
                                it.name.substringAfterLast('.').lowercase() in
                                    setOf("png", "jpg", "jpeg", "gif", "webp")
                        }
                        .sortedBy { it.name }
                require(images.isNotEmpty()) { "压缩包没有图片" }
                val groups =
                    if (data == null) listOf(images)
                    else
                        List(data.length()) { n ->
                            images.filter { it.name.substringBefore('/').toIntOrNull() == n }
                        }
                val existing = Downloads.list(c).map { it.book.id to it.chapter.id }.toMutableSet()
                for ((n, files) in groups.withIndex()) {
                    val key = UUID.randomUUID().toString()
                    val task =
                        if (data == null) {
                            val title =
                                c.contentResolver
                                    .query(
                                        uri,
                                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                                        null,
                                        null,
                                        null,
                                    )
                                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                                    ?: "导入漫画"
                            Download(
                                key,
                                Book(key, title, "", null),
                                Chapter(key, "第 1 章", 1),
                                "original",
                            )
                        } else Download.decode(data.getJSONObject(n).toString()).copy(key = key)
                    require(files.isNotEmpty() && (data == null || files.size == task.count)) {
                        "压缩包章节不完整"
                    }
                    if (!existing.add(task.book.id to task.chapter.id)) continue
                    val ready = task.copy(count = files.size, done = files.size, state = "已完成")
                    staged += ready
                    val dir = Downloads.directory(c, key)
                    check(dir.mkdirs())
                    files.forEachIndexed { i, e ->
                        require(e.size in 1..64L * 1024 * 1024 && e.size < dir.usableSpace) {
                            "图片过大或存储空间不足"
                        }
                        val file = File(dir, "$i.img")
                        zip.getInputStream(e).use { input ->
                            file.outputStream().use { out ->
                                val buf = ByteArray(32768)
                                var total = 0L
                                while (true) {
                                    val size = input.read(buf)
                                    if (size < 0) break
                                    total += size
                                    require(total <= e.size)
                                    out.write(buf, 0, size)
                                }
                                require(total == e.size)
                            }
                        }
                        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(file.path, info)
                        require(info.outWidth > 0) { "无法读取归档中的图片" }
                    }
                }
            }
            synchronized(Downloads) {
                val existing = Downloads.list(c).map { it.book.id to it.chapter.id }.toSet()
                val unique = staged.filterNot { it.book.id to it.chapter.id in existing }
                val prefs = Downloads.prefs(c).edit()
                unique.forEach { prefs.putString(it.key, it.encode()) }
                check(prefs.commit())
                (staged - unique.toSet()).forEach {
                    Downloads.directory(c, it.key).deleteRecursively()
                }
                return unique.size
            }
        } catch (e: Exception) {
            staged.forEach { Downloads.directory(c, it.key).deleteRecursively() }
            throw e
        } finally {
            archive.delete()
        }
    }
}

@Composable
internal fun TransferActions(tasks: List<Download>) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var exported by remember { mutableStateOf<Uri?>(null) }
    suspend fun transfer(block: () -> String) {
        busy = true
        try {
            msg = withContext(Dispatchers.IO) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            msg = e.message ?: "传输失败"
        } finally {
            busy = false
        }
    }
    val output =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            if (uri != null)
                scope.launch {
                    exported = null
                    val snapshot = tasks.filter { it.state == "已完成" }
                    transfer {
                        Transfer.export(c, snapshot, uri)
                        "导出完成"
                    }
                    if (msg == "导出完成") exported = uri
                }
        }
    val input =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch { transfer { "已导入 " + Transfer.import(c, uri) + " 章" } }
        }
    Column {
        Row {
            TextButton(
                enabled = !busy,
                onClick = {
                    input.launch(
                        arrayOf(
                            "application/zip",
                            "application/x-cbz",
                            "application/octet-stream",
                            "application/vnd.comicbook+zip",
                        )
                    )
                },
            ) {
                Text("导入 ZIP / CBZ")
            }
            TextButton(
                enabled = !busy && tasks.any { it.state == "已完成" },
                onClick = { output.launch("pikapika.cbz") },
            ) {
                Text("导出已下载")
            }
            exported?.let { uri ->
                TextButton(
                    onClick = {
                        val send =
                            Intent(Intent.ACTION_SEND)
                                .setType("application/zip")
                                .putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        send.clipData = android.content.ClipData.newRawUri("下载归档", uri)
                        c.startActivity(Intent.createChooser(send, "分享下载归档"))
                    }
                ) {
                    Text("分享")
                }
            }
        }
        if (msg.isNotEmpty()) Text(msg)
    }
}

@Composable
internal fun ImportDialog(uri: Uri, close: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(uri) { mutableStateOf(false) }
    var result by remember(uri) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("导入漫画归档") },
        text = { Text(result ?: if (busy) "正在导入…" else "将所选文件中的章节保存到离线书架，已有章节会跳过。") },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (result != null) close()
                    else {
                        busy = true
                        scope.launch {
                            try {
                                val count = withContext(Dispatchers.IO) { Transfer.import(c, uri) }
                                result = "已导入 $count 章"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                result = e.message ?: "导入失败"
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            ) {
                Text(if (result == null) "导入" else "完成")
            }
        },
        dismissButton = {
            if (result == null) TextButton(enabled = !busy, onClick = close) { Text("取消") }
        },
    )
}
