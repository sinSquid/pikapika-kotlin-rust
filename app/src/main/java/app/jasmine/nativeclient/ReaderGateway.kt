package app.jasmine.nativeclient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlin.random.Random

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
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
    val authors: List<String>, val description: String, val tags: List<String>, val published: String? = null, val updated: Long? = null,
    val related: List<CatalogItem> = emptyList(),
    val works: List<String> = emptyList(), val actors: List<String> = emptyList(),
    val views: Long? = null, val likes: Long? = null, val photos: Long? = null,
    val commentCount: Long? = null, val liked: Boolean? = null, val likesCount: Long = 0,
    val chineseTeam: String? = null, val creatorId: String? = null, val creatorName: String? = null)
internal data class Chapter(val title: String, val pageCount: Int, val payload: JSONObject)
internal data class ReaderPage(val file: File, val width: Int, val height: Int, val bitmap: Bitmap,
    val fromDisk: Boolean = true)
internal data class PageLocation(val file: File, val width: Int, val height: Int,
    val fromDisk: Boolean = true) {
    fun sampleFor(viewportWidth: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= viewportWidth.coerceAtLeast(1)) sample *= 2
        while ((width / sample).toLong() * (height / sample) > 4_194_304 || height / sample > 8192) sample *= 2
        return sample
    }
}
internal class WebsiteVerificationRequired : IOException()
internal class FavoriteLoginRequired : IOException()
internal class ApiFailure(val kind: String, val code: Long?, val retryAfter: String? = null, val stage: String? = null) : IOException() {
    val loginRejected: Boolean get() = kind == "authentication" || code == 401L
    val rateLimited: Boolean get() = code == 429L && (kind == "http" || kind == "service")
    val retryable: Boolean get() = kind == "timeout" || kind == "connection" || kind == "network" || (kind == "http" && (code == 500L || code != null && code in 502L..504L))
    val userMessage: String get() = when {
        rateLimited -> "请求过于频繁，请稍后再试"
        kind == "timeout" -> "列表请求超时"
        kind == "connection" || kind == "network" -> "API 线路连接失败"
        kind == "http" && code != null && code in 500L..599L -> "服务暂时异常"
        else -> "列表加载失败"
    }
}
internal fun normalizedTimestamp(value: Any?): Long? {
    val raw = value?.toString() ?: return null
    val number = raw.toLongOrNull()?.takeIf { it > 0 }
        ?: return runCatching {
            val iso = raw.replace(Regex("(\\.\\d{3})\\d+"), "$1")
            val format = if ('.' in iso) "yyyy-MM-dd'T'HH:mm:ss.SSSXXX" else "yyyy-MM-dd'T'HH:mm:ssXXX"
            java.text.SimpleDateFormat(format, java.util.Locale.ROOT).apply { isLenient = false }.parse(iso)?.time
        }.getOrNull()
    val millis = if (number < 100_000_000_000L) number * 1000 else number
    return millis.takeIf { it <= 253402300799999L }
}

internal val detailCoverSize = IntSize(600, 800)
internal class CoverSnapshot(val owner: Any, val images: MutableMap<Long, Bitmap>)

internal fun File.isWithin(root: File): Boolean {
    val base = root.canonicalPath
    val candidate = canonicalPath
    return candidate == base || candidate.startsWith(base.trimEnd(File.separatorChar) + File.separator)
}

internal class ReaderCache(private val directory: File) {
    private data class AvatarKey(val account: Long?, val name: String)

    fun loadAvatar(account: Long?, name: String, decode: (File) -> Bitmap?): Bitmap? = read(account) { path ->
        val key = AvatarKey(account, name)
        bitmaps.get(key) ?: decode(path)?.also { bitmaps.put(key, it) }
    }

    private data class CoverKey(val account: Long?, val id: Long, val size: IntSize)

    private val access = ReentrantReadWriteLock(true)
    val bitmaps = ReaderBitmaps()
    var budget by androidx.compose.runtime.mutableStateOf(ReaderBudget.Tight)
        private set
    var foreground by androidx.compose.runtime.mutableStateOf(true)
    var networkLimit by androidx.compose.runtime.mutableIntStateOf(6)
        private set
    private var timeouts = 0
    private var reducedUntil = 0L
    private var lastUpgrade = 0L

    fun setBudget(next: ReaderBudget, initial: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (next > budget && !initial && now - lastUpgrade < 15_000) return
        if (next != budget || initial) {
            val selected = if (!initial && next > budget) ReaderBudget.entries[budget.ordinal + 1] else next
            budget = selected
            lastUpgrade = now
            bitmaps.resize(selected)
            NativeCore.setImageBudget(selected.nativeMiB)
        }
    }

    @Synchronized fun imageResult(error: ApiFailure?) {
        val now = SystemClock.elapsedRealtime()
        if (error?.rateLimited == true) {
            networkLimit = 1
            reducedUntil = now + 30_000
        } else if (error?.kind == "timeout") {
            if (++timeouts >= 2) {
                networkLimit = minOf(networkLimit, 2)
                reducedUntil = now + 15_000
            }
        } else if (error == null) {
            timeouts = 0
            if (now >= reducedUntil && networkLimit < 6) {
                networkLimit++
                reducedUntil = now + 3000
            }
        }
    }

    val coverSnapshots = LruCache<Any, CoverSnapshot>(1)

    val publicCache = PublicCache(directory.resolveSibling("catalog-v1"))
    val scratch: File get() = directory.resolveSibling("reader-probes")

    fun <T> read(account: Long?, action: (File) -> T): T = access.read {
        action(directory.resolve(account?.toString() ?: "guest"))
    }

    fun cachedCover(account: Long?, id: Long, size: IntSize): Bitmap? = bitmaps.get(CoverKey(account, id, size))

    fun loadCover(account: Long?, id: Long, size: IntSize, decode: (File) -> Bitmap?): Bitmap? = read(account) { path ->
        val key = CoverKey(account, id, size)
        bitmaps.get(key) ?: decode(path)?.also { bitmaps.put(key, it) }
    }

    private val protected = java.util.IdentityHashMap<Any, File>()
    fun protect(owner: Any, path: File) {
        val canonical = path.canonicalFile
        access.read { synchronized(protected) { protected[owner] = canonical } }
    }
    fun unprotect(owner: Any) { synchronized(protected) { protected.remove(owner) } }
    suspend fun hasActiveChapter(): Boolean = synchronized(protected) { protected.isNotEmpty() }
    data class Cleanup(val bytes: Long, val failed: Int, val skipped: Boolean)
    private fun protectedPaths() = synchronized(protected) { protected.values.toList() }
    suspend fun reclaimableBytes(): Long = withContext(Dispatchers.IO) {
        access.read {
            val paths = protectedPaths()
            directory.walkTopDown().filter { file -> file.isFile && paths.none { file.isWithin(it) } }.sumOf { it.length() }
        }
    }
    suspend fun cleanup(): Cleanup = withContext(Dispatchers.IO) {
        access.write {
            bitmaps.evictAll()
            coverSnapshots.evictAll()
            var bytes = 0L
            var failed = 0
            var skipped = false
            val paths = protectedPaths()
            for (file in directory.walkTopDown().filter { it.isFile }) {
                if (paths.any { file.isWithin(it) }) { skipped = true; continue }
                val length = file.length()
                if (file.delete()) bytes += length else failed++
            }
            Cleanup(bytes, failed, skipped)
        }
    }

}

internal class ReaderGateway(
    val cache: ReaderCache,
    private val api: String?,
    @Volatile private var images: String?,
    private val proxy: String? = null,
    private val session: AccountSession? = null,
    private val preferences: PrivatePreferences? = null,
    private val fixtureFallback: String? = null,
    private val network: (() -> android.net.Network?)? = null,
) {
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshed = ConcurrentHashMap<String, kotlinx.coroutines.Deferred<JSONObject?>>()
    private val pendingReads = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()

    fun updateImages(origin: String?) { images = origin }

    private val apiOrigin = api ?: NetworkRoute.Api.defaultOrigin
    val routeKey get() = listOf(apiOrigin, images, proxy).toString()

    val favoriteDirectory = FavoriteDirectories.get(apiOrigin, session?.uid)

    suspend fun loadFavoriteDirectory() {
        favoriteDirectory.load { catalog(CatalogQuery.Favorites(), 1).folders }
    }

    fun browseOnCooldown(): Boolean {
        val now = SystemClock.elapsedRealtime()
        val deadline = browseCooldowns[apiOrigin] ?: return false
        if (deadline > now) return true
        browseCooldowns.remove(apiOrigin, deadline)
        return (browseCooldowns[apiOrigin] ?: 0L) > now
    }

    suspend fun probeRoute(route: NetworkRoute): JSONObject = withContext(Dispatchers.IO) {
        val origin = if (route == NetworkRoute.Api) apiOrigin else images ?: route.defaultOrigin
        if ((browseCooldowns[origin] ?: 0) > SystemClock.elapsedRealtime()) throw ApiFailure("http", 429)
        try {
            invoke(JSONObject().put("method", "probe_route").put("kind", route.key), includeAccount = false)
        } catch (e: ApiFailure) {
            if (e.rateLimited) coolDown(origin, e.retryAfter)
            throw e
        }
    }

    suspend fun weekly(): JSONObject = withContext(background) {
        readRequest(JSONObject().put("method", "weekly_options"))
    }

    private val directoryKey get() = "catalog_directory:$apiOrigin"

    suspend fun cachedDirectory(): Pair<Long, CatalogDirectory>? {
        val raw = preferences?.load(directoryKey) ?: return null
        return runCatching {
            val stored = JSONObject(raw)
            stored.getLong("time") to parseDirectory(stored.getJSONObject("data"))
        }.getOrNull()
    }

    suspend fun catalogDirectory(): CatalogDirectory {
        val data = measuredApi("categories", JSONObject().put("method", "catalog_directory")) { it }
        val directory = parseDirectory(data)
        try {
            preferences?.save(directoryKey, JSONObject().put("time", System.currentTimeMillis()).put("data", data).toString())
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { Log.w("JasmineApi", "Failed to persist category directory") }
        return directory
    }

    private fun parseDirectory(data: JSONObject): CatalogDirectory {
        val categories = data.getJSONArray("categories")
        val blocks = data.getJSONArray("blocks")
        return CatalogDirectory(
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

    private fun commentKey(album: Long, page: Int) = JSONObject().put("method", "comments").put("album", album).put("page", page).put("format", 2)

    suspend fun comments(album: Long, page: Int): JSONObject = withContext(background) {
        readRequest(commentKey(album, page))
    }

    suspend fun commentReplies(album: Long, parent: Long, page: Int): JSONObject = withContext(background) {
        invoke(commentKey(album, page).put("parent", parent)).also(::validateCommentList)
    }

    suspend fun likeComment(album: Long, id: Long, sourcePage: Int): Boolean = withContext(background) {
        val owner = checkNotNull(session)
        check(SessionVault.isCurrentOwner(owner))
        try {
            val result = invoke(JSONObject().put("method", "comment_like").put("id", id))
            check(SessionVault.isCurrentOwner(owner))
            result.getBoolean("liked")
        } finally {
            invalidateComments(album, sourcePage)
        }
    }

    private fun publicFile(key: String) = cache.publicCache.file("$apiOrigin\n${session?.uid}\n$key")

    fun commentVersion(album: Long, page: Int): Long =
        cache.publicCache.version(publicFile(commentKey(album, page).toString()))

    suspend fun refreshedComments(album: Long, page: Int): JSONObject? {
        val key = commentKey(album, page).toString()
        return refreshed.remove("$key\n${cache.publicCache.version(publicFile(key))}")?.await()
    }

    suspend fun publishComment(album: Long, text: String, reply: Long?, sourcePage: Int) = withContext(background) {
        invoke(JSONObject().put("method", "publish_comment").put("album", album).put("text", text).put("reply", reply))
        invalidateComments(album, sourcePage)
    }

    private fun invalidateComments(album: Long, sourcePage: Int) {
        val key = commentKey(album, sourcePage).toString()
        val file = publicFile(key)
        val prior = cache.publicCache.version(file)
        cache.publicCache.invalidate(file)
        refreshed.remove("$key\n$prior")
    }

    suspend fun dailyCheckInStatus(day: Int): Boolean = withContext(background) {
        readRequest(JSONObject().put("method", "daily_check_in_status").put("day", day)).getBoolean("signed")
    }

    suspend fun checkIn(day: Int): String = withContext(background) {
        invoke(JSONObject().put("method", "check_in").put("day", day)).getString("message")
    }

    suspend fun pica(action:JSONObject, authenticated:Boolean=true):Any = withContext(background) {
        invoke(JSONObject().put("method","pica_extra").put("request",action),includeAccount=authenticated).get("value")
    }

    suspend fun login(username: String, password: String): AccountSession = withContext(background) {
        val data = invoke(JSONObject().put("method", "login").put("username", username).put("password", password))
        data.put("login_account", username).put("origin", apiOrigin.trimEnd('/'))
        AccountSession.decode(data.toString()) ?: throw IOException("invalid login response")
    }

    suspend fun likeStatus(id: Long): Pair<Boolean, Long> = withContext(background) {
        val owner = checkNotNull(session)
        check(SessionVault.isCurrentOwner(owner))
        val data = invoke(JSONObject().put("method", "like_status").put("id", id))
        check(SessionVault.isCurrentOwner(owner))
        data.getBoolean("liked") to data.getLong("likes_count")
    }

    suspend fun validateSession() {
        measuredApi("favorite/session", JSONObject().put("method", "validate_session")) { Unit }
    }

    suspend fun setFavorite(id: Long, desired: Boolean, verifyOnly: Boolean): Boolean = withContext(background) {
        val owner = checkNotNull(session)
        fun status(): Boolean {
            check(SessionVault.isCurrentOwner(owner))
            val result = invoke(JSONObject().put("method", "favorite_status").put("id", id))
            check(SessionVault.isCurrentOwner(owner))
            return result.getBoolean("favorite")
        }
        val before = status()
        if (verifyOnly || before == desired) return@withContext before
        currentCoroutineContext().ensureActive()
        check(SessionVault.isCurrentOwner(owner))
        val actual = try {
            invoke(JSONObject().put("method", "toggle_favorite").put("id", id)).getBoolean("favorite")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A toggle can succeed even when its response never arrives.
            status()
        }
        check(SessionVault.isCurrentOwner(owner))
        actual
    }

    suspend fun manageFolder(operation: String, folder: Long? = null, name: String? = null, album: Long? = null) {
        withContext(background) {
            val mutation = JSONObject().put("operation", operation).put("folder", folder).put("name", name).put("album", album)
            invoke(JSONObject().put("method", "manage_folder").put("mutation", mutation))
            if (operation != "move") withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                favoriteDirectory.mutate(operation, folder, name)
            }
        }
        if (operation == "add") {
            try { loadFavoriteDirectory() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { Log.w("JasmineApi", "Folder created; directory refresh pending") }
        }
    }

    suspend fun catalog(filter: CatalogQuery, page: Int): CatalogPage {
        val directoryRevision = if (filter is CatalogQuery.Favorites) {
            withContext(Dispatchers.Main.immediate) { favoriteDirectory.revision }
        } else null
        val request = JSONObject().put("method", "catalog").put("filter", filter.payload())
            .put("page", page).put("order", filter.order)
        return when (filter) {
            is CatalogQuery.Browse -> measuredApi("categories/filter", request, ::parseCatalogPage)
            is CatalogQuery.Search -> measuredApi("search", request, ::parseCatalogPage)
            else -> withContext(background) {
                try { parseCatalogPage(readRequest(request, coalescingVersion = directoryRevision)) }
                catch (failure: ApiFailure) {
                    if (filter is CatalogQuery.Favorites && failure.loginRejected) throw FavoriteLoginRequired()
                    throw failure
                }
            }
        }
    }

    private val catalogDates = android.util.LruCache<Long, Pair<String?, Long?>>(1024)

    private fun parseCatalogPage(data: JSONObject): CatalogPage {
        val items = data.getJSONArray("items")
        val folders = data.getJSONArray("folders")
        return CatalogPage(
            List(items.length()) { index ->
                val item = items.getJSONObject(index)
                val id = item.getLong("id")
                val previous = catalogDates.get(id)
                val published = item.optString("published").takeIf { it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) }
                    ?: previous?.first
                val updated = normalizedTimestamp(item.opt("updated")) ?: previous?.second
                if (published != null || updated != null) catalogDates.put(id, published to updated)
                CatalogItem(id, item.getString("title"), item.getString("author"), updated, published)
            },
            if (data.isNull("total")) null else data.getLong("total"),
            List(folders.length()) { index ->
                val folder = folders.getJSONObject(index)
                folder.getLong("id") to folder.getString("name")
            },
        )
    }

    private fun albumRequest(id: Long) = JSONObject().put("method", "album").put("id", id)
    suspend fun album(id: Long, refresh: Boolean = false): Album = measuredApi("album", albumRequest(id).apply { if (refresh) put("refresh", true) }) { parseAlbum(id, it) }
    fun discardAlbumRefresh(id: Long) {
        // A personal change can finish while this detail is underneath another one.
        refreshed.remove(albumRequest(id).toString())
    }

    suspend fun refreshedAlbum(id: Long): Album? {
        val key = albumRequest(id).toString()
        val task = refreshed[key] ?: return null
        // Navigating into a recommendation may cancel this waiter. Keep the result for back.
        val data = task.await()
        val album = data?.let { parseAlbum(id, it) }
        refreshed.remove(key, task)
        return album
    }

    suspend fun refreshedList(filter: CatalogQuery, page: Int): CatalogPage? {
        val key = JSONObject().put("method", "catalog").put("filter", filter.payload())
            .put("page", page).put("order", filter.order).toString()
        val refresh = refreshed[key] ?: return null
        return try {
            refresh.await()?.let(::parseCatalogPage)
        } catch (e: CancellationException) {
            if (filter is CatalogQuery.Browse && refreshed.remove(key, refresh)) refresh.cancel()
            throw e
        }
    }

    private fun parseAlbum(id: Long, data: JSONObject): Album {
        val dates = catalogDates.get(id)
        fun count(key: String) = data.opt(key)?.toString()?.toLongOrNull()?.takeIf { it >= 0 }
        fun terms(key: String) = data.optJSONArray(key)?.let { values ->
            List(values.length()) { (values.opt(it) as? String).orEmpty().trim() }.filter { it.isNotEmpty() }.distinct()
        }.orEmpty()
        val chapters = data.getJSONArray("chapters")
        return Album(
            data.getLong("id"),
            data.getString("title"),
            List(chapters.length()) { index ->
                val chapter = chapters.getJSONObject(index)
                ChapterLink(chapter.getLong("id"), chapter.optString("title").ifBlank { "第 ${index + 1} 章" }, chapter.optString("remote_id"))
            },
            if (data.isNull("favorite")) null else data.getBoolean("favorite"),
            terms("authors"),
            if (data.isNull("description")) "" else data.getString("description"),
            terms("tags"),
            data.optString("published").take(10).takeIf { it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) } ?: dates?.first,
            normalizedTimestamp(data.opt("updated")) ?: dates?.second,
            data.optJSONArray("related")?.let { rows -> List(rows.length()) { index ->
                val item = rows.getJSONObject(index)
                CatalogItem(item.getLong("id"), item.getString("title"), item.optString("author"),
                    normalizedTimestamp(item.opt("updated")))
            }.filter { it.id != id }.distinctBy { it.id } }.orEmpty(),
            terms("works"), terms("actors"), count("total_views"), count("likes_count"), count("total_photos"),
            count("comment_total"), data.opt("liked") as? Boolean, data.optLong("likes_count"),
            (data.opt("chinese_team") as? String)?.takeIf { it.isNotBlank() },
            (data.optJSONObject("creator")?.opt("_id") as? String)?.takeIf { it.isNotBlank() },
            data.optJSONObject("creator")?.opt("name") as? String,
        )
    }

    suspend fun recommendations(id: Long): List<CatalogItem> {
        val rows = pica(JSONObject().put("op", "recommendations").put("id", id)) as org.json.JSONArray
        return List(rows.length()) { index ->
            val item = rows.getJSONObject(index)
            CatalogItem(item.getLong("id"), item.getString("title"), item.optString("author"), normalizedTimestamp(item.opt("updated")))
        }.filter { it.id != id }.distinctBy { it.id }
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
        val context = currentCoroutineContext()
        context.ensureActive()
        cache.loadCover(session?.uid, id, size) { directory ->
            decodeArtwork(JSONObject().put("method", "cover").put("id", id), directory, size.width, size.height) { context.ensureActive() }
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

    private val pendingAvatars = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

    suspend fun avatar(media: JSONObject): Bitmap? = sharedImageLoad(media.toString(), pendingAvatars) {
        withContext(artworkIo) {
            val context = currentCoroutineContext()
            context.ensureActive()
            cache.loadAvatar(session?.uid, media.toString()) { directory ->
                decodeArtwork(JSONObject().put("method", "avatar").put("media", media), directory, 160, 160) { context.ensureActive() }
            }
        }
    }

    private fun decodeArtwork(request: JSONObject, directory: File, maxWidth: Int, maxHeight: Int, ensureActive: () -> Unit): Bitmap? {
        repeat(2) { attempt ->
            ensureActive()
            val data = invoke(request.put("cache", directory.absolutePath))
            val file = File(data.getString("path"))
            decodeArtwork(file.absolutePath, maxWidth, maxHeight)?.let { return it }
            check(file.isWithin(directory))
            if (file.exists()) check(file.delete())
            if (attempt == 1) throw IOException("invalid image")
        }
        return null
    }

    private fun decodeArtwork(path: String, maxWidth: Int, maxHeight: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        var sample = 1
        while (options.outWidth / sample > maxWidth || options.outHeight / sample > maxHeight) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    suspend fun backgroundChapter(album: Long, chapter: Long,
        priority: ReadQueue.Priority = ReadQueue.Priority.Download): Chapter =
        ReadQueue.backgroundChapter(priority) { chapter(album, chapter) }

    suspend fun chapter(album: Long, chapter: Long, refresh: Boolean = false): Chapter = measuredApi(
        "chapter", JSONObject().put("method", "chapter").put("album", album).put("chapter", chapter).put("refresh", refresh),
    ) { data -> Chapter(data.getString("title"), data.getJSONArray("pages").length(), data) }

    fun onlinePages(chapter: Chapter): ChapterPageCache {
        val guard = Any()
        val root = cache.read(session?.uid) { it }
        val sizes = androidx.compose.runtime.mutableStateMapOf<Int, IntSize>()
        val main = Handler(Looper.getMainLooper())
        val manifest = chapter.payload
        val chapterPath = "pica/${manifest.getLong("album_id")}/${manifest.getLong("chapter_id")}"
        val quality = manifest.optString("quality", "original")
        cache.protect(guard, root.resolve(chapterPath))
        return ChapterPageCache(cache, sizes = sizes,
        onRelease = { cache.unprotect(guard) },
        locate = { index ->
            cache.read(session?.uid) { directory ->
                try {
                    fetch(chapter, index, directory) { w, h ->
                        main.post { sizes[index] = IntSize(w, h) }
                    }.also { if (!it.fromDisk) cache.imageResult(null) }
                } catch (failure: ApiFailure) {
                    cache.imageResult(failure)
                    throw failure
                }
            }
        },
        localPreview = { index ->
            val path = manifest.getJSONArray("pages").getJSONObject(index).getString("path")
            val digest = java.security.MessageDigest.getInstance("MD5").digest(path.toByteArray())
                .joinToString("") { "%02x".format(it) }
            cache.read(session?.uid) { directory ->
                directory.resolve("$chapterPath/$quality/$index-$digest.img").takeIf { it.isFile }
            }
        },
        decode = { location, width -> cache.read(session?.uid) { decodePage(location, width) } },
        invalidate = { location -> cache.read(session?.uid) { root ->
            check(location.file.isWithin(root))
            if (location.file.exists()) check(location.file.delete())
        } },
        )
    }

    // Only promote a fully decoded replacement. A staging directory under the same
    // cache root keeps the rename on one filesystem and leaves the old file readable.
    suspend fun refreshPage(pages: ChapterPageCache, chapter: Chapter, index: Int, width: Int): ReaderPage =
        withContext(Dispatchers.IO) {
            val root = cache.read(session?.uid) { it }
            val stage = root.resolve(".refreshes/" + java.util.UUID.randomUUID())
            cache.protect(stage, stage)
            try {
                pages.refreshedPage(index, width, download = {
                    fetch(chapter, index, stage, repair = true)
                }, promote = { file ->
                    check(file.isWithin(stage))
                    val destination = root.resolve(file.relativeTo(stage))
                    val parent = requireNotNull(destination.parentFile)
                    if (!parent.isDirectory) parent.mkdirs()
                    if (!file.renameTo(destination)) throw IOException("Cannot replace cached page")
                    destination
                })
            } finally {
                stage.deleteRecursively()
                cache.unprotect(stage)
            }
        }

    fun offlinePages(chapter: OfflineChapter, onCorrupt: (Int) -> Unit = {}) =
        ChapterPageCache(cache, chapter.files::get, { chapter.files[it].file }, { location, width ->
            try {
                val bitmap = location.decodeOffline(location.sampleFor(width))
                ReaderPage(location.file, location.width, location.height, bitmap)
            } catch (error: IOException) {
                onCorrupt(chapter.files.indexOf(location))
                throw error
            }
        })

    suspend fun downloadPage(chapter: Chapter, index: Int, root: File, repair: Boolean = false): PageLocation = withContext(Dispatchers.IO) {
        fetch(chapter, index, root, offline = true, repair = repair)
    }

    private fun fetch(chapter: Chapter, index: Int, directory: File, offline: Boolean = false,
        repair: Boolean = false, size: PageSizeListener? = null): PageLocation {
        val manifest = chapter.payload
        val target = JSONObject()
            .put("album_id", manifest.getLong("album_id"))
            .put("chapter_id", manifest.getLong("chapter_id"))
            .put("quality", manifest.optString("quality", "original"))
            .put("media", manifest.getJSONArray("pages").getJSONObject(index))
        val data = invoke(JSONObject().put("method", "page").put("target", target)
            .put("index", index).put("cache", directory.absolutePath).put("offline", offline)
            .put("refresh", repair), size = size)
        return PageLocation(File(data.getString("path")), data.getInt("width"), data.getInt("height"),
            data.getBoolean("cached"))
    }

    companion object {
        private val sessionReadMethods = setOf("catalog", "catalog_directory", "comments", "daily_check_in_status",
            "weekly_options", "album", "chapter")

        private fun decodePage(location: PageLocation, viewportWidth: Int): ReaderPage {
            val (file, width, height) = location
            val options = BitmapFactory.Options().apply { inSampleSize = location.sampleFor(viewportWidth) }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: throw IOException("invalid image")
            return ReaderPage(file, width, height, bitmap, location.fromDisk)
        }

        private val browseCooldowns = ConcurrentHashMap<String, Long>()

        private fun coolDown(origin: String, header: String?) {
            val now = SystemClock.elapsedRealtime()
            browseCooldowns.merge(origin, now + retryAfterMillis(header).coerceAtMost(Long.MAX_VALUE - now), ::maxOf)
        }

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

    private suspend fun readRequest(
        request: JSONObject, onTiming: ((JSONObject?) -> Unit)? = null, coalescingVersion: Long? = null,
    ): JSONObject {
        val method = request.getString("method")
        if (method == "validate_session") {
            currentCoroutineContext().ensureActive()
            return invoke(request, onTiming = onTiming)
        }
        if (method !in sessionReadMethods) {
            currentCoroutineContext().ensureActive()
            return invoke(request, onTiming = onTiming)
        }
        if (method == "chapter") request.put("quality", PikaApplication.quality())
        val payload = request.toString()
        val filter = request.optJSONObject("filter")?.optString("kind")
        val isPublic = method in setOf("catalog_directory", "album", "chapter", "comments", "weekly_options") ||
            (method == "catalog" && filter != "favorites")
        if (isPublic) return publicRead(request, payload, filter ?: method, onTiming)
        val key = if (coalescingVersion == null) payload else "$payload\n$coalescingVersion"
        val pending = CompletableDeferred<JSONObject>()
        pendingReads.putIfAbsent(key, pending)?.let { return JSONObject(it.await().toString()) }
        try {
            repeat(2) { attempt ->
                currentCoroutineContext().ensureActive()
                try {
                    val result = invoke(JSONObject(payload), onTiming = onTiming)
                    currentCoroutineContext().ensureActive()
                    pending.complete(result)
                    return JSONObject(result.toString())
                } catch (e: ApiFailure) {
                    if (attempt == 1 || !e.retryable) throw e
                    Log.w("JasmineApi", "Retrying read method=$method kind=${e.kind} code=${e.code}")
                    delay(Random.nextLong(700, 1_201))
                }
            }
            throw IOException("read failed")
        } catch (e: Throwable) {
            pending.completeExceptionally(e)
            throw e
        } finally { pendingReads.remove(key, pending) }
    }

    private suspend fun publicRead(request: JSONObject, key: String, endpoint: String, timing: ((JSONObject?) -> Unit)?): JSONObject {
        val ttl = if (request.optBoolean("refresh")) 0L else when (endpoint) {
            "catalog_directory" -> 1440L
            "album" -> 360L
            "comments" -> 5L
            "browse", "search", "weekly", "weekly_options" -> 30L
            else -> 0L
        }
        val file = publicFile(key)
        val comments = endpoint == "comments"
        val version = if (comments) cache.publicCache.version(file) else null
        val requestKey = if (version == null) key else "$key\n$version"
        val cached = when {
            version != null -> cache.publicCache.readVersioned(file, version)?.takeIf {
                try { validateCommentList(it); true }
                catch (_: org.json.JSONException) { false }
            }
            ttl > 0 -> cache.publicCache.read(file)?.takeIf {
                endpoint != "weekly_options" || runCatching { weeklyOptions(it) }.isSuccess
            }
            else -> null
        }
        suspend fun fetch(rank: Int): JSONObject {
            val pending = CompletableDeferred<JSONObject>()
            while (true) {
                val other = pendingReads.putIfAbsent(requestKey, pending) ?: break
                try {
                    val data = other.await()
                    if (version != null && cache.publicCache.version(file) != version) throw IOException("Superseded comments")
                    return JSONObject(data.toString())
                }
                catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    pendingReads.remove(requestKey, other)
                }
            }
            try {
                val data = withContext(ReadQueue.dispatcher(rank)) {
                    routedRead(request, endpoint, timing)
                }
                currentCoroutineContext().ensureActive()
                if (comments) validateCommentList(data)
                if (endpoint == "weekly_options") weeklyOptions(data)
                if (ttl > 0) try {
                    if (version == null) cache.publicCache.write(file, data)
                    else cache.publicCache.writeVersioned(file, version, data)
                } catch (_: IOException) {
                    Log.w("JasmineApi", "Cache write failed endpoint=$endpoint")
                }
                if (version != null && cache.publicCache.version(file) != version) throw IOException("Superseded comments")
                pending.complete(data)
                return data
            } catch (e: Throwable) {
                pending.completeExceptionally(e)
                throw e
            } finally { pendingReads.remove(requestKey, pending) }
        }
        if (cached != null) {
            val age = System.currentTimeMillis() - file.lastModified()
            val stale = age !in 0 until ttl * 60000 || (endpoint == "album" && age >= 600_000L)
            if (stale || (endpoint == "album" && session != null)) {
                if (refreshed.size > 32) refreshed.entries.removeIf { it.value.isCompleted }
                refreshed.compute(requestKey) { _, previous ->
                    previous?.takeUnless { it.isCompleted } ?: refreshScope.async {
                        try { fetch(3) }
                        catch (e: CancellationException) { throw e }
                        catch (error: Exception) {
                            if (comments) throw error
                            Log.w("JasmineApi", "Refresh failed endpoint=$endpoint")
                            null
                        }
                    }
                }
            } else {
                refreshed[requestKey]?.takeIf { it.isCompleted }?.let { refreshed.remove(requestKey, it) }
            }
            if (BuildConfig.DEBUG) Log.d("JasmineApi", "cache=$endpoint stale=$stale")
            return cached
        }
        return fetch(when (endpoint) {
            "chapter" -> 0
            "album", "search" -> 1
            "catalog_directory", "weekly_options" -> 3
            else -> 2
        })
    }

    private suspend fun routedRead(request: JSONObject, endpoint: String, timing: ((JSONObject?) -> Unit)?): JSONObject {
        val local = apiOrigin.startsWith("http://")
        if (!local && network != null) {
            val active = network.invoke()
            ApiRoutes.networkChanged(active)
            if (active == null) throw ApiFailure("connection", null)
        }
        val saved = if (local) null else preferences?.load(RouteDirectory.key)
        val candidates = if (local) listOfNotNull(apiOrigin, fixtureFallback).toMutableList() else
            (listOf(apiOrigin) + RouteDirectory.decode(saved, NetworkSettings()).hosts(NetworkRoute.Api, apiOrigin).filter(NetworkRoute.Api::supportsSelection) +
                NetworkRoute.Api.builtInOrigins).distinct().toMutableList()
        val now = SystemClock.elapsedRealtime()
        if ((browseCooldowns[apiOrigin] ?: 0L) > now) throw ApiFailure("http", 429)
        candidates.removeAll { (browseCooldowns[it] ?: 0L) > now }
        val deadline = now + 12000
        var failure: ApiFailure? = null
        repeat(2) {
            currentCoroutineContext().ensureActive()
            val preferSession = endpoint == "album" && session != null && candidates.firstOrNull() == apiOrigin
            val host = ApiRoutes.choose(candidates, endpoint, preferSession)
                ?: throw failure ?: ApiFailure("connection", null)
            candidates.remove(host)
            val started = SystemClock.elapsedRealtime()
            if (started >= deadline) throw ApiFailure("timeout", null)
            val call = JSONObject(request.toString()).put("api", host).put("budget_ms", minOf(6000L, deadline - started))
            images?.let { call.put("images", it) }
            proxy?.let { call.put("proxy", it) }
            val personal = session != null && (host == apiOrigin || host == NetworkRoute.Api.defaultOrigin || host in RouteDirectory.decode(saved, NetworkSettings()).custom(NetworkRoute.Api))
            try {
                val snapshot = if (personal) session?.let { SessionVault.begin(it) } else null
                val result = try {
                    perform(call, snapshot, timing)
                } catch (failure: ApiFailure) {
                    if (endpoint != "album" || snapshot == null || !failure.confirmsExpiry()) throw failure
                    // A detail error alone cannot expire a Pika token. Recheck on the account route.
                    fun remainingBudget(): Long {
                        val remaining = deadline - SystemClock.elapsedRealtime()
                        if (remaining <= 0) throw ApiFailure("timeout", null)
                        return minOf(6000L, remaining)
                    }
                    currentCoroutineContext().ensureActive()
                    val check = JSONObject().put("api", apiOrigin).put("budget_ms", remainingBudget())
                    proxy?.let { check.put("proxy", it) }
                    verifySession(check, snapshot, null)
                    currentCoroutineContext().ensureActive()
                    perform(call.put("budget_ms", remainingBudget()), SessionVault.begin(snapshot.owner), timing)
                }
                if (snapshot != null && !SessionVault.isCurrentOwner(snapshot.owner)) throw ApiFailure("superseded", null)
                if (!personal && endpoint == "album") {
                    result.remove("favorite")
                    result.remove("liked")
                }
                val elapsed = SystemClock.elapsedRealtime() - started
                ApiRoutes.record(host, endpoint, true, elapsed)
                if (BuildConfig.DEBUG) Log.d("JasmineApi", "route=$host endpoint=$endpoint ok ms=$elapsed")
                return result
            } catch (e: ApiFailure) {
                Log.w("JasmineApi", "route=$host endpoint=$endpoint kind=${e.kind} code=${e.code}")
                if (e.rateLimited) coolDown(host, e.retryAfter)
                if (!e.retryable) throw e
                ApiRoutes.record(host, endpoint, false, SystemClock.elapsedRealtime() - started)
                failure = e
            }
        }
        throw failure ?: ApiFailure("timeout", null)
    }

    private suspend fun <T> measuredApi(endpoint: String, request: JSONObject, decode: (JSONObject) -> T): T {
        val queued = SystemClock.elapsedRealtime()
        return withContext(background) {
            val started = SystemClock.elapsedRealtime()
            var nativeTiming: JSONObject? = null
            var outcome = "ok"
            try {
                decode(readRequest(request, onTiming = { nativeTiming = it }))
            } catch (failure: ApiFailure) {
                outcome = "kind=${failure.kind} code=${failure.code ?: "-"}"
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
                        "outside_last_rust_ms=${(elapsed - rust).coerceAtLeast(0)}"
                } ?: "http_ms=- rust_other_ms=- outside_last_rust_ms=-"
                Log.println(if (outcome == "ok") Log.INFO else Log.WARN, "JasmineApi",
                    "endpoint=$endpoint host=$host queue_ms=${started - queued} elapsed_ms=$elapsed $timing result=$outcome")
            }
        }
    }

    private fun invoke(request: JSONObject, includeAccount: Boolean = true,
        onTiming: ((JSONObject?) -> Unit)? = null, size: PageSizeListener? = null): JSONObject {
        if (api != null) request.put("api", api)
        images?.let { request.put("images", it) }
        if (proxy != null) request.put("proxy", proxy)
        val owner = session?.takeIf { includeAccount && request.optString("method") != "login" }
        val snapshot = owner?.let { SessionVault.begin(it) }
        if (snapshot != null && request.optString("method") == "validate_session") {
            verifySession(request, snapshot, onTiming)
            return JSONObject().put("valid", true)
        }
        try {
            return perform(request, snapshot, onTiming, size)
        } catch (failure: ApiFailure) {
            if (!failure.loginRejected || snapshot == null) throw failure
            logRejection(failure)
            verifySession(request, snapshot, null)
            val latest = SessionVault.begin(snapshot.owner)
            if (latest.revision != snapshot.revision && request.optString("method") in sessionReadMethods) {
                return perform(request, latest, onTiming, size)
            }
            // The original write was rejected. Leave resubmission to the user.
            throw ApiFailure("session_updated", null)
        }
    }

    private fun logRejection(error: ApiFailure) {
        Log.w("JasmineSession", "event=rejected kind=${error.kind} code=${error.code}")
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
                if (failure?.loginRejected == true) {
                    val current = SessionVault.isCurrent(latest)
                    if (attempt == 0) {
                        if (!current) latest = SessionVault.begin(owner)
                        continue
                    }
                    if (!current) throw ApiFailure("unverified", null)
                }
                val status = when {
                    failure == null -> LoginStatus.Authenticated
                    failure.loginRejected -> LoginStatus.Expired
                    else -> LoginStatus.Unverified
                }
                owner.checkedRevision = latest.revision
                owner.checkedThrough = SessionVault.report(latest, status)
                Log.i("JasmineSession", "event=verify status=$status kind=${failure?.kind ?: "ok"} " +
                    "code=${failure?.code ?: 0}")
                owner.checkedFailure = failure
                if (failure != null) throw failure
                return
            }
        }
    }

    private fun perform(request: JSONObject, snapshot: SessionVault.Request?,
        onTiming: ((JSONObject?) -> Unit)?, size: PageSizeListener? = null): JSONObject {
        val origin = when (request.getString("method")) {
            "probe_route", "discussion_login", "publish_comment" -> null
            "page", "cover", "avatar" -> request.optString("images").ifEmpty { NetworkRoute.Images.defaultOrigin }
            else -> request.optString("api", apiOrigin)
        }
        if (origin != null) {
            val remaining = (browseCooldowns[origin] ?: 0L) - SystemClock.elapsedRealtime()
            if (remaining > 0) {
                if (request.getString("method") in setOf("page", "cover", "avatar")) {
                    request.put("cache_only_retry_after", ((remaining - 1) / 1_000 + 1).toString())
                } else throw ApiFailure("http", 429)
            }
        }
        if (snapshot != null) request.put("session", snapshot.payload)
        request.put("pica_index", PikaApplication.idFile.absolutePath)
        val method = request.optString("method")
        if (method == "chapter" && !request.has("quality")) request.put("quality", PikaApplication.quality())
        val migration = if (method == "album" || method == "chapter") {
            val album = request.getLong(if (method == "album") "id" else "album")
            val key = "chapter_mapping_v1:$album"
            if (PikaApplication.listPreference(key) == null) {
                val saved = OfflineStore(PikaApplication.instance).use { it.legacyIds(album) }
                if (saved.length() > 0) request.put("legacy_ids", saved)
                key
            } else null
        } else null
        val response = NativeCore.request(request.toString(), size) ?: throw IOException("reader unavailable")
        val parsed = JSONObject(response)
        if (snapshot != null) SessionVault.accept(snapshot, parsed)
        onTiming?.invoke(parsed.optJSONObject("timing"))
        if (parsed.has("error")) {
            val error = parsed.getString("error")
            if (error == "website_verification_required") throw WebsiteVerificationRequired()
            if (error == "favorite_login_required") throw FavoriteLoginRequired()
            parsed.optJSONObject("api_failure")?.let { failure ->
                if (origin != null && !request.has("cache_only_retry_after") && failure.optLong("code") == 429L) coolDown(origin, failure.optString("retry_after"))
                throw ApiFailure(
                    failure.getString("kind"),
                    if (failure.isNull("code")) null else failure.getLong("code"),
                    if (failure.isNull("retry_after")) null else failure.getString("retry_after"),
                    if (failure.isNull("stage")) null else failure.getString("stage"),
                )
            }
            throw IOException(error)
        }
        val data = parsed.getJSONObject("data")
        if (migration != null) PikaApplication.saveListPreference(migration, "1")
        return data
    }

}
