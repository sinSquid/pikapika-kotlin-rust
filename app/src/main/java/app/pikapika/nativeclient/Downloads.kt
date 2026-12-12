package app.pikapika.nativeclient

import android.content.Context
import android.graphics.BitmapFactory
import androidx.work.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class Download(
    val key: String,
    val book: Book,
    val chapter: Chapter,
    val quality: String,
    val done: Int = 0,
    val count: Int = 0,
    val state: String = "等待下载",
) {
    fun encode() =
        JSONObject()
            .put("key", key)
            .put("book", book.id)
            .put("title", book.title)
            .put("ep", chapter.id)
            .put("name", chapter.name)
            .put("order", chapter.order)
            .put("quality", quality)
            .put("done", done)
            .put("count", count)
            .put("state", state)
            .toString()

    companion object {
        fun decode(raw: String): Download {
            val v = JSONObject(raw)
            return Download(
                v.getString("key"),
                Book(v.getString("book"), v.getString("title"), "", null),
                Chapter(v.getString("ep"), v.getString("name"), v.getLong("order")),
                v.getString("quality"),
                v.getInt("done"),
                v.getInt("count"),
                v.getString("state"),
            )
        }
    }
}

internal object Downloads {
    fun prefs(c: Context) = c.getSharedPreferences("download_tasks", 0)

    fun list(c: Context) =
        prefs(c).all.values.map { Download.decode(it as String) }.sortedBy { it.chapter.order }

    fun directory(c: Context, key: String) = File(c.filesDir, "chapters/$key")

    fun get(c: Context, key: String) = prefs(c).getString(key, null)?.let(Download::decode)

    @Synchronized
    fun add(c: Context, book: Book, chapters: List<Chapter>, quality: String) {
        val existing = list(c).filter { it.book.id == book.id }.map { it.chapter.id }.toSet()
        for (chapter in chapters.distinctBy { it.id }.filterNot { it.id in existing }) {
            val task = Download(UUID.randomUUID().toString(), book, chapter, quality)
            check(prefs(c).edit().putString(task.key, task.encode()).commit())
            schedule(c, task.key)
        }
    }

    fun schedule(c: Context, key: String, restart: Boolean = false) {
        val builder = OneTimeWorkRequestBuilder<ChapterWorker>()
        if (c.getSharedPreferences("settings", 0).getString("wifiOnly", "关闭") == "开启")
            builder.setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
            )
        val work = builder.setInputData(workDataOf("key" to key)).build()
        WorkManager.getInstance(c)
            .enqueueUniqueWork(
                key,
                if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                work,
            )
    }

    @Synchronized
    fun pause(c: Context, t: Download) {
        val current = get(c, t.key) ?: return
        if (current.state == "已完成") return
        check(prefs(c).edit().putString(t.key, current.copy(state = "已暂停").encode()).commit())
        WorkManager.getInstance(c).cancelUniqueWork(t.key)
    }

    @Synchronized
    fun resume(c: Context, t: Download) {
        val current = get(c, t.key) ?: return
        if (current.state == "已完成") return
        check(prefs(c).edit().putString(t.key, current.copy(state = "等待下载").encode()).commit())
        schedule(c, t.key, true)
    }

    @Synchronized
    fun update(c: Context, task: Download) {
        if (get(c, task.key)?.let { it.state != "已暂停" } == true)
            check(prefs(c).edit().putString(task.key, task.encode()).commit())
    }

    @Synchronized
    fun remove(c: Context, id: String) {
        for (t in list(c).filter { it.book.id == id }) {
            check(prefs(c).edit().remove(t.key).commit())
            WorkManager.getInstance(c).cancelUniqueWork(t.key)
            directory(c, t.key).deleteRecursively()
        }
    }
}

class ChapterWorker(c: Context, params: WorkerParameters) : CoroutineWorker(c, params) {
    private companion object {
        private val pools = mutableMapOf<Int, Semaphore>()

        @Synchronized
        fun slots(c: Context): Semaphore {
            val n =
                c.getSharedPreferences("settings", 0)
                    .getString("threads", "2")
                    ?.toIntOrNull()
                    ?.coerceIn(1, 4) ?: 2
            return pools.getOrPut(n) { Semaphore(n) }
        }
    }

    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            slots(applicationContext).withPermit {
                val key = inputData.getString("key") ?: return@withPermit Result.failure()
                val c = applicationContext
                var task = Downloads.get(c, key) ?: return@withPermit Result.success()
                if (task.state == "已暂停" || task.state == "已完成") return@withPermit Result.success()
                val dir = Downloads.directory(c, key)
                try {
                    check(dir.isDirectory || dir.mkdirs())
                    val manifest = File(dir, "pages.json")
                    val pages =
                        if (manifest.isFile) JSONArray(manifest.readText())
                        else {
                            val secure = PrivatePreferences(c)
                            val net = c.getSharedPreferences("settings", 0)
                            NativeCore.configureNetwork(
                                secure.load("proxy").orEmpty(),
                                net.getString("apiIp", "").orEmpty(),
                                net.getString("imageIp", "").orEmpty(),
                            )
                            val token = secure.load("session") ?: error("请先登录")
                            val all =
                                Library(token) {}.pictures(task.book.id, task.chapter, task.quality)
                            check(all.isNotEmpty()) { "章节暂无图片" }
                            val data = JSONArray()
                            all.forEach { data.put(JSONArray().put(it.server).put(it.path)) }
                            val tmp = File(dir, "pages.tmp")
                            tmp.writeText(data.toString())
                            check(tmp.renameTo(manifest))
                            data
                        }
                    task = task.copy(count = pages.length(), done = 0, state = "下载中")
                    Downloads.update(c, task)
                    for (i in 0 until pages.length()) {
                        ensureActive()
                        if (Downloads.get(c, key) == null) return@withPermit Result.success()
                        val dest = File(dir, "$i.img")
                        if (!dest.exists()) {
                            val ref = pages.getJSONArray(i)
                            val bytes = NativeCore.cover(ref.getString(0), ref.getString(1))
                            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
                            check(info.outWidth > 0 && info.outHeight > 0) { "无效图片" }
                            val tmp = File(dir, "$i.part")
                            tmp.writeBytes(bytes)
                            ensureActive()
                            check(tmp.renameTo(dest))
                        }
                        task = task.copy(done = i + 1)
                        Downloads.update(c, task)
                    }
                    Downloads.update(c, task.copy(state = "已完成"))
                    Result.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Downloads.update(c, task.copy(state = "失败：" + (e.message ?: "下载失败")))
                    Result.failure()
                } finally {
                    if (Downloads.get(c, key) == null) dir.deleteRecursively()
                }
            }
        }
}
