package app.pikapika.nativeclient

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class Cover(val server: String, val path: String)

internal data class Category(val name: String, val cover: Cover?)

internal data class Book(val id: String, val title: String, val author: String, val cover: Cover?)

internal data class Details(
    val book: Book,
    val description: String,
    val favourite: Boolean,
    val tags: List<String>,
    val updated: String,
    val liked: Boolean,
    val creator: String,
    val team: String,
)

internal data class Chapter(val id: String, val name: String, val order: Long)

internal data class Results<T>(val items: List<T>, val page: Int, val pages: Int)

internal data class Query(
    val category: String? = null,
    val keyword: String? = null,
    val sort: String = "newest",
    val field: String = "c",
)

private fun JSONObject.cover(): Cover? =
    optJSONObject("thumb")?.let { Cover(it.getString("fileServer"), it.getString("path")) }

private fun JSONObject.book() =
    Book(
        getString("_id"),
        getString("title"),
        optString("author").takeUnless { it == "null" }.orEmpty(),
        cover(),
    )

private fun <T> JSONArray.mapObjects(read: (JSONObject) -> T) =
    List(length()) { read(getJSONObject(it)) }

private fun <T> JSONObject.page(read: (JSONObject) -> T) =
    Results(getJSONArray("docs").mapObjects(read), getInt("page"), getInt("pages"))

internal class Library(private val token: String, private val expired: () -> Unit) {
    private suspend fun <T> remote(call: () -> T): T =
        try {
            withContext(Dispatchers.IO) { call() }
        } catch (e: SecurityException) {
            expired()
            throw e
        }

    private fun request(op: String, vararg fields: Pair<String, Any?>): String {
        val input = JSONObject().put("op", op)
        fields.forEach { (name, value) -> input.put(name, value) }
        return NativeCore.browse(token, input.toString())
    }

    suspend fun categories() = remote {
        JSONArray(request("categories"))
            .mapObjects { it }
            .filterNot { it.optBoolean("isWeb") }
            .map { Category(it.getString("title"), it.cover()) }
            .distinctBy { it.name }
    }

    suspend fun books(query: Query, page: Int) = remote {
        val raw =
            if (query.keyword == null) {
                request(
                    "comics",
                    "field" to query.field,
                    "category" to query.category,
                    "sort" to query.sort,
                    "page" to page,
                )
            } else {
                request(
                    "search",
                    "keyword" to query.keyword,
                    "categories" to JSONArray(listOfNotNull(query.category)),
                    "sort" to query.sort,
                    "page" to page,
                )
            }
        JSONObject(raw).page { it.book() }
    }

    suspend fun details(id: String) = remote {
        val obj = JSONObject(request("detail", "id" to id))
        Details(
            obj.book(),
            obj.optString("description").takeUnless { it == "null" }.orEmpty(),
            obj.getBoolean("isFavourite"),
            obj.getJSONArray("tags").let { a -> List(a.length()) { a.getString(it) } },
            obj.optString("updatedAt"),
            obj.optBoolean("isLiked"),
            obj.optJSONObject("_creator")?.optString("_id").orEmpty(),
            obj.optString("chineseTeam").takeUnless { it == "null" }.orEmpty(),
        )
    }

    suspend fun chapters(id: String, page: Int) = remote {
        JSONObject(request("episodes", "id" to id, "page" to page)).page {
            Chapter(it.getString("_id"), it.getString("title"), it.getLong("order"))
        }
    }

    suspend fun extra(op: String, vararg fields: Pair<String, Any?>): Any = remote {
        val request = JSONObject().put("op", op)
        fields.forEach { (k, v) -> request.put(k, v) }
        org.json.JSONTokener(NativeCore.extra(token, request.toString())).nextValue()
    }

    suspend fun favourites(page: Int) = remote {
        JSONObject(request("favourites", "page" to page)).page { it.book() }
    }

    suspend fun toggleFavourite(id: String) = remote {
        when (org.json.JSONTokener(request("toggle_favourite", "id" to id)).nextValue()) {
            "favourite" -> true
            "un_favourite" -> false
            else -> throw IOException("收藏状态未知，请刷新")
        }
    }

    suspend fun pictures(id: String, chapter: Chapter, quality: String) = remote {
        val images = mutableListOf<Cover>()
        var page = 1
        do {
            val result =
                JSONObject(
                        request(
                            "pictures",
                            "id" to id,
                            "order" to chapter.order,
                            "quality" to quality,
                            "page" to page,
                        )
                    )
                    .page {
                        val m = it.getJSONObject("media")
                        Cover(m.getString("fileServer"), m.getString("path"))
                    }
            check(result.page == page)
            images.addAll(result.items)
            page++
        } while (page <= result.pages)
        images.toList()
    }
}

internal class Pages<T> {
    val items = mutableStateListOf<T>()
    var busy by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var page by mutableIntStateOf(0)
        private set

    var more by mutableStateOf(true)
        private set

    suspend fun next(fetch: suspend (Int) -> Results<T>) {
        if (busy || !more) return
        busy = true
        error = null
        try {
            val next = fetch(page + 1)
            require(next.page == page + 1) { "返回的页码有误" }
            items.addAll(next.items)
            page = next.page
            more = page < next.pages
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            busy = false
        }
    }
}

internal object Covers {
    private val slots = Semaphore(4)
    private val cache =
        object : LruCache<Cover, Bitmap>(12 * 1024 * 1024) {
            override fun sizeOf(key: Cover, value: Bitmap) = value.byteCount
        }

    fun clear() = cache.evictAll()

    suspend fun load(cover: Cover): Bitmap =
        cache.get(cover)
            ?: slots.withPermit {
                cache.get(cover)
                    ?: withContext(Dispatchers.IO) {
                        ensureActive()
                        val bytes = NativeCore.cover(cover.server, cover.path)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        var sample = 1
                        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 768) sample *= 2
                        val bitmap =
                            BitmapFactory.decodeByteArray(
                                bytes,
                                0,
                                bytes.size,
                                BitmapFactory.Options().apply { inSampleSize = sample },
                            ) ?: throw IOException("封面解码失败")
                        cache.put(cover, bitmap)
                        bitmap
                    }
            }
}
