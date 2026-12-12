package app.jasmine.nativeclient

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

internal data class ChapterLink(val id: Long, val title: String, val remoteId: String = "")
internal data class Album(val id: Long, val title: String, val chapters: List<ChapterLink>, val favorite: Boolean?,
    val authors: List<String>, val description: String, val tags: List<String>, val updated:String = "", val liked: Boolean? = null, val likesCount: Long = 0)
internal data class Chapter(val title: String, val pageCount: Int, val payload: JSONObject)
internal data class ReaderPage(val file: File, val width: Int, val height: Int, val bitmap: Bitmap)
internal data class PageLocation(val file: File, val width: Int, val height: Int) {
    fun sampleFor(viewportWidth: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= viewportWidth.coerceAtLeast(1)) sample *= 2
        while ((width / sample).toLong() * (height / sample) > 4_194_304 || height / sample > 8192) sample *= 2
        return sample
    }
}
internal class WebsiteVerificationRequired : IOException()
internal class FavoriteLoginRequired : IOException()
internal class ApiFailure(val kind: String, val code: Long?, val retryAfter: String? = null) : IOException() {
    val loginRejected: Boolean get() = kind == "authentication" || code == 401L
    val rateLimited: Boolean get() = code == 429L && (kind == "http" || kind == "service")
    val retryable: Boolean get() = kind == "timeout" || (kind == "http" && (code == 500L || code != null && code in 502L..504L))
    val userMessage: String get() = when {
        rateLimited -> "请求过于频繁，请稍后再试"
        kind == "timeout" -> "列表请求超时"
        kind == "connection" || kind == "network" -> "API 线路连接失败"
        kind == "http" && code != null && code in 500L..599L -> "服务暂时异常"
        else -> "列表加载失败"
    }
}
internal val detailCoverSize = IntSize(600, 800)
internal class CoverSnapshot(val owner: Any, val images: MutableMap<Long, Bitmap>)

internal class ReaderCache(private val directory: File) {
    private data class CoverKey(val account: Long?, val id: Long, val size: IntSize)

    private val access = ReentrantReadWriteLock(true)
    private val bitmaps = object : LruCache<Any, Bitmap>((if (BuildConfig.DEBUG) 256 else 32) * 1024 * 1024) {
        override fun sizeOf(key: Any, value: Bitmap): Int = value.allocationByteCount
    }
    val coverSnapshots = LruCache<Any, CoverSnapshot>(1)

    fun <T> read(account: Long?, action: (File) -> T): T = access.read {
        action(directory.resolve(account?.toString() ?: "guest"))
    }

    fun cachedCover(account: Long?, id: Long, size: IntSize): Bitmap? = bitmaps.get(CoverKey(account, id, size))

    fun loadCover(account: Long?, id: Long, size: IntSize, decode: (File) -> Bitmap?): Bitmap? = read(account) { path ->
        val key = CoverKey(account, id, size)
        bitmaps.get(key) ?: decode(path)?.also { bitmaps.put(key, it) }
    }

    fun cachedPage(key: Any): Bitmap? = bitmaps.get(key)
    fun putPage(key: Any, bitmap: Bitmap) { bitmaps.put(key, bitmap) }
    fun removePage(key: Any) { bitmaps.remove(key) }

    suspend fun clear() = withContext(Dispatchers.IO) {
        access.write {
            bitmaps.evictAll()
            coverSnapshots.evictAll()
            check(directory.deleteRecursively())
        }
    }
}

internal class ReaderGateway(
    private val cache: ReaderCache,
    private val api: String?,
    private val images: String?,
    private val proxy: String? = null,
    private val session: AccountSession? = null,
) {
    private val apiOrigin = api ?: NetworkRoute.Api.defaultOrigin

    fun browseOnCooldown(): Boolean {
        val now = SystemClock.elapsedRealtime()
        val deadline = browseCooldowns[apiOrigin] ?: return false
        if (deadline > now) return true
        browseCooldowns.remove(apiOrigin, deadline)
        return (browseCooldowns[apiOrigin] ?: 0L) > now
    }

    suspend fun probeRoute(route: NetworkRoute): JSONObject = withContext(Dispatchers.IO) {
        invoke(JSONObject().put("method", "probe_route").put("kind", route.key), includeAccount = false)
    }

    suspend fun refreshRoutes(): RouteRefresh = withContext(Dispatchers.IO) {
        RouteRefresh.decode(invoke(JSONObject().put("method", "refresh_routes"), includeAccount = false))
    }

    suspend fun weekly(): JSONObject = withContext(background) {
        invoke(JSONObject().put("method", "weekly_options"))
    }

    suspend fun catalogDirectory(): CatalogDirectory = measuredApi("categories", JSONObject().put("method", "catalog_directory")) { data ->
        val categories = data.getJSONArray("categories")
        val blocks = data.getJSONArray("blocks")
        CatalogDirectory(
            categories = List(categories.length()) { index ->
                val category = categories.getJSONObject(index)
                category.getString("slug") to category.getString("name")
            },
            blocks = List(blocks.length()) { index ->
                val block = blocks.getJSONObject(index)
                val tags = block.getJSONArray("content")
                block.getString("title") to List(tags.length()) { tags.getString(it) }
            },
        )
    }

    suspend fun comments(album: Long, page: Int): JSONObject = withContext(background) {
        invoke(JSONObject().put("method", "comments").put("album", album).put("page", page))
    }

    suspend fun publishComment(album: Long, text: String, reply: Long?) = withContext(background) {
        invoke(JSONObject().put("method", "publish_comment").put("album", album).put("text", text).put("reply", reply))
    }

    suspend fun dailyCheckInStatus(day: Int): Boolean = withContext(background) {
        invoke(JSONObject().put("method", "daily_check_in_status").put("day", day)).getBoolean("signed")
    }

    suspend fun checkIn(day: Int): String = withContext(background) {
        invoke(JSONObject().put("method", "check_in").put("day", day)).getString("message")
    }

    suspend fun pica(action:JSONObject, authenticated:Boolean=true):Any = withContext(background) {
        invoke(JSONObject().put("method","pica_extra").put("request",action),includeAccount=authenticated).get("value")
    }

    suspend fun login(username: String, password: String): AccountSession = withContext(background) {
        val data = invoke(JSONObject().put("method", "login").put("username", username).put("password", password))
        AccountSession.decode(data.toString()) ?: throw IOException("invalid login response")
    }

    suspend fun validateSession() {
        measuredApi("favorite/session", JSONObject().put("method", "validate_session")) { Unit }
    }

    suspend fun toggleFavorite(id: Long): Boolean = measuredApi(
        "favorite/toggle", JSONObject().put("method", "toggle_favorite").put("id", id),
    ) { it.getBoolean("favorite") }

    suspend fun manageFolder(operation: String, folder: Long? = null, name: String? = null, album: Long? = null) = withContext(background) {
        val mutation = JSONObject().put("operation", operation).put("folder", folder).put("name", name).put("album", album)
        invoke(JSONObject().put("method", "manage_folder").put("mutation", mutation))
    }

    suspend fun catalog(filter: CatalogQuery, page: Int): CatalogPage {
        val request = JSONObject().put("method", "catalog").put("filter", filter.payload())
            .put("page", page).put("order", filter.order)
        return when (filter) {
            is CatalogQuery.Browse -> measuredApi("categories/filter", request, ::parseCatalogPage)
            is CatalogQuery.Search -> measuredApi("search", request, ::parseCatalogPage)
            else -> withContext(background) {
                try { parseCatalogPage(invoke(request)) }
                catch (failure: ApiFailure) {
                    if (filter is CatalogQuery.Favorites && failure.loginRejected) throw FavoriteLoginRequired()
                    throw failure
                }
            }
        }
    }

    private fun parseCatalogPage(data: JSONObject): CatalogPage {
        val items = data.getJSONArray("items")
        val folders = data.getJSONArray("folders")
        return CatalogPage(
            List(items.length()) { index ->
                val item = items.getJSONObject(index)
                CatalogItem(item.getLong("id"), item.getString("title"), item.getString("author"))
            },
            if (data.isNull("total")) null else data.getLong("total"),
            List(folders.length()) { index ->
                val folder = folders.getJSONObject(index)
                folder.getLong("id") to folder.getString("name")
            },
        )
    }

    suspend fun album(id: Long): Album = measuredApi("album", JSONObject().put("method", "album").put("id", id)) { data ->
        val chapters = data.getJSONArray("chapters")
        Album(
            data.getLong("id"),
            data.getString("title"),
            List(chapters.length()) { index ->
                val chapter = chapters.getJSONObject(index)
                ChapterLink(chapter.getLong("id"), chapter.optString("title").ifBlank { "第 ${index + 1} 章" }, chapter.optString("remote_id"))
            },
            if (data.isNull("favorite")) null else data.getBoolean("favorite"),
            data.getJSONArray("authors").let { List(it.length()) { index -> it.getString(index) } },
            if (data.isNull("description")) "" else data.getString("description"),
            data.getJSONArray("tags").let { List(it.length()) { index -> it.getString(index) } },
            data.optString("updated"),
            if(data.isNull("liked")) null else data.getBoolean("liked"),
            data.optLong("likes_count"),
        )
    }

    fun cachedCover(id: Long, size: IntSize): Bitmap? = cache.cachedCover(session?.uid, id, size)

    suspend fun coverFromDisk(id: Long, size: IntSize): Bitmap? = withContext(artworkIo) {
        cache.loadCover(session?.uid, id, size) { directory ->
            // Use the same on-disk path as the core's cover request.
            val file = directory.resolve("albums/${id}_3x4.jpg")
            if (file.isFile) decodeArtwork(file.absolutePath, size.width, size.height) else null
        }
    }

    suspend fun cover(id: Long, size: IntSize): Bitmap? = withContext(artworkIo) {
        cache.loadCover(session?.uid, id, size) { directory ->
            decodeArtwork(JSONObject().put("method", "cover").put("id", id), directory, size.width, size.height)
        }
    }

    fun retainCovers(owner: Any, images: MutableMap<Long, Bitmap>) {
        if (images.isEmpty()) return
        cache.coverSnapshots.put(this, CoverSnapshot(owner, images))
    }

    fun returnedCovers(owner: Any): CoverSnapshot? = cache.coverSnapshots.get(this)?.takeIf { it.owner === owner }

    fun releaseCovers(snapshot: CoverSnapshot? = cache.coverSnapshots.get(this)) {
        if (snapshot != null && cache.coverSnapshots.get(this) === snapshot) cache.coverSnapshots.remove(this)
        snapshot?.images?.clear()
    }

    suspend fun avatar(name: String): Bitmap? = withContext(artworkIo) {
        cache.read(session?.uid) { directory ->
            decodeArtwork(JSONObject().put("method", "avatar").put("name", name), directory, 160, 160)
        }
    }

    private fun decodeArtwork(request: JSONObject, directory: File, maxWidth: Int, maxHeight: Int): Bitmap? {
        val data = invoke(request.put("cache", directory.absolutePath))
        return decodeArtwork(data.getString("path"), maxWidth, maxHeight)
    }

    private fun decodeArtwork(path: String, maxWidth: Int, maxHeight: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        var sample = 1
        while (options.outWidth / sample > maxWidth || options.outHeight / sample > maxHeight) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    suspend fun chapter(album: Long, chapter: Long): Chapter = measuredApi(
        "chapter", JSONObject().put("method", "chapter").put("album", album).put("chapter", chapter),
    ) { data -> Chapter(data.getString("title"), data.getJSONArray("pages").length(), data) }

    fun onlinePages(chapter: Chapter) = ChapterPageCache(cache,
        locate = { index -> cache.read(session?.uid) { directory -> fetch(chapter, index, directory) } },
        decode = { location, width -> cache.read(session?.uid) { decodePage(location, width) } },
    )

    fun offlinePages(chapter: OfflineChapter) = ChapterPageCache(cache, chapter.files::get, ::decodePage)

    suspend fun downloadPage(chapter: Chapter, index: Int, root: File): PageLocation = withContext(Dispatchers.IO) {
        fetch(chapter, index, root, offline = true)
    }

    private fun fetch(chapter: Chapter, index: Int, directory: File, offline: Boolean = false): PageLocation {
        val data = invoke(JSONObject().put("method", "page").put("chapter", chapter.payload)
            .put("index", index).put("cache", directory.absolutePath).put("offline", offline))
        return PageLocation(File(data.getString("path")), data.getInt("width"), data.getInt("height"))
    }

    companion object {
        private val sessionReadMethods = setOf("catalog", "catalog_directory", "comments", "daily_check_in_status",
            "weekly_options", "album", "chapter")

        private fun decodePage(location: PageLocation, viewportWidth: Int): ReaderPage {
            val (file, width, height) = location
            val options = BitmapFactory.Options().apply { inSampleSize = location.sampleFor(viewportWidth) }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: throw IOException("invalid image")
            return ReaderPage(file, width, height, bitmap)
        }

        private val browseCooldowns = ConcurrentHashMap<String, Long>()

        private fun retryAfterMillis(value: String?): Long {
            val header = value?.trim() ?: return 5_000L
            val seconds = header.toLongOrNull()
            if (seconds != null && seconds >= 0) return seconds.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L
            val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val position = ParsePosition(0)
            val date = parser.parse(header, position) ?: return 5_000L
            if (position.index != header.length) return 5_000L
            return (date.time - System.currentTimeMillis()).coerceAtLeast(0L)
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        private val background = Dispatchers.IO.limitedParallelism(2)
        @OptIn(ExperimentalCoroutinesApi::class)
        private val artworkIo = Dispatchers.IO.limitedParallelism(2)
    }

    private suspend fun <T> measuredApi(endpoint: String, request: JSONObject, decode: (JSONObject) -> T): T {
        val queued = SystemClock.elapsedRealtime()
        return withContext(background) {
            val started = SystemClock.elapsedRealtime()
            val browse = endpoint == "categories/filter"
            if (browse && browseOnCooldown()) throw ApiFailure("http", 429)

            var nativeTiming: JSONObject? = null
            var outcome = "ok"
            try {
                decode(invoke(request, onTiming = { nativeTiming = it }))
            } catch (failure: ApiFailure) {
                outcome = "kind=${failure.kind} code=${failure.code ?: "-"}"
                if (browse && failure.rateLimited) {
                    val now = SystemClock.elapsedRealtime()
                    val after = retryAfterMillis(failure.retryAfter).coerceAtMost(Long.MAX_VALUE - now)
                    browseCooldowns.merge(apiOrigin, now + after, ::maxOf)
                }
                throw failure
            } catch (error: Exception) {
                outcome = "kind=local"
                throw error
            } finally {
                val elapsed = SystemClock.elapsedRealtime() - started
                val host = runCatching { URI(apiOrigin).host }.getOrNull() ?: "unknown"
                val timing = nativeTiming?.let {
                    val http = it.getLong("http_ms")
                    val rust = it.getLong("rust_ms")
                    "http_ms=$http rust_other_ms=${(rust - http).coerceAtLeast(0)} " +
                        "bridge_parse_ms=${(elapsed - rust).coerceAtLeast(0)}"
                } ?: "http_ms=- rust_other_ms=- bridge_parse_ms=-"
                Log.println(if (outcome == "ok") Log.INFO else Log.WARN, "JasmineApi",
                    "endpoint=$endpoint host=$host queue_ms=${started - queued} elapsed_ms=$elapsed $timing result=$outcome")
            }
        }
    }

    private fun invoke(request: JSONObject, includeAccount: Boolean = true, onTiming: ((JSONObject?) -> Unit)? = null): JSONObject {
        if (api != null) request.put("api", api)
        if (images != null) request.put("images", images)
        if (proxy != null) request.put("proxy", proxy)
        val owner = session?.takeIf { includeAccount && request.optString("method") != "login" }
        val snapshot = owner?.let { SessionVault.begin(it) }
        if (snapshot != null && request.optString("method") == "validate_session") {
            verifySession(request, snapshot, onTiming)
            return JSONObject().put("valid", true)
        }
        try {
            return perform(request, snapshot, onTiming)
        } catch (failure: ApiFailure) {
            if (!failure.loginRejected || snapshot == null) throw failure
            logRejection(failure)
            verifySession(request, snapshot, null)
            val latest = SessionVault.begin(snapshot.owner)
            if (latest.revision != snapshot.revision && request.optString("method") in sessionReadMethods) {
                return perform(request, latest, onTiming)
            }
            // The original write was rejected. Leave resubmission to the user.
            throw ApiFailure("session_updated", null)
        }
    }

    private fun logRejection(error: ApiFailure) {
        if (BuildConfig.DEBUG) android.util.Log.d("JasmineSession", "origin=$apiOrigin kind=${error.kind} code=${error.code}")
    }

    private fun verifySession(request: JSONObject, refused: SessionVault.Request, timing: ((JSONObject?) -> Unit)?) {
        val owner = refused.owner
        synchronized(owner.validationLock) {
            var latest = SessionVault.begin(owner)
            if (latest.revision == owner.checkedRevision && refused.order <= owner.checkedThrough) {
                owner.checkedFailure?.let { throw it }
                return
            }
            val check = JSONObject(request.toString()).put("method", "validate_session")
            for (attempt in 0..1) {
                val failure = try {
                    perform(check, latest, timing)
                    null
                } catch (error: ApiFailure) {
                    if (error.loginRejected) logRejection(error)
                    error
                }
                if (failure?.loginRejected == true && !SessionVault.isCurrent(latest)) {
                    if (attempt == 0) {
                        latest = SessionVault.begin(owner)
                        continue
                    }
                    throw ApiFailure("unverified", null)
                }
                val status = when {
                    failure == null -> LoginStatus.Authenticated
                    failure.loginRejected -> LoginStatus.Expired
                    else -> LoginStatus.Unverified
                }
                owner.checkedRevision = latest.revision
                owner.checkedThrough = SessionVault.report(latest, status)
                owner.checkedFailure = failure
                if (failure != null) throw failure
                return
            }
        }
    }

    private fun perform(request: JSONObject, snapshot: SessionVault.Request?, onTiming: ((JSONObject?) -> Unit)?): JSONObject {
        if (snapshot != null) request.put("session", snapshot.payload)
        request.put("pica_index", PikaApplication.idFile.absolutePath)
        if (request.optString("method") == "chapter") request.put("quality", PikaApplication.quality())
        val response = NativeCore.request(request.toString()) ?: throw IOException("reader unavailable")
        val parsed = JSONObject(response)
        if (snapshot != null) SessionVault.accept(snapshot, parsed)
        onTiming?.invoke(parsed.optJSONObject("timing"))
        if (parsed.has("error")) {
            val error = parsed.getString("error")
            if (error == "website_verification_required") throw WebsiteVerificationRequired()
            if (error == "favorite_login_required") throw FavoriteLoginRequired()
            parsed.optJSONObject("api_failure")?.let { failure ->
                throw ApiFailure(
                    failure.getString("kind"),
                    if (failure.isNull("code")) null else failure.getLong("code"),
                    if (failure.isNull("retry_after")) null else failure.getString("retry_after"),
                )
            }
            throw IOException(error)
        }
        return parsed.getJSONObject("data")
    }

}
