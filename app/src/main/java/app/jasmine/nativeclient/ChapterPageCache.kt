package app.jasmine.nativeclient

import android.util.LruCache
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/** Owns the file locations and sampled-image keys for one open chapter. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ChapterPageCache(
    private val cache: ReaderCache,
    private val locate: (Int) -> PageLocation,
    private val localPreview: (Int) -> java.io.File?,
    private val decode: (PageLocation, Int) -> ReaderPage,
    private val onRelease: () -> Unit = {},
    val sizes: MutableMap<Int, androidx.compose.ui.unit.IntSize> = androidx.compose.runtime.mutableStateMapOf(),
    private val invalidate: ((PageLocation) -> Unit)? = null,
) {
    private val chapterKey = Any()
    private var released = false
    private var entryWarmup: Job? = null
    private var preferred = emptySet<ImageKey>()
    private var nearby = emptyList<ImageKey>()
    private val displayed = ConcurrentHashMap.newKeySet<Int>()
    private data class ImageKey(val chapter: Any, val index: Int, val width: Int)
    private val locations = ConcurrentHashMap<Int, PageLocation>()
    private val locating = ConcurrentHashMap<Int, CompletableDeferred<PageLocation>>()
    private val decoding = ConcurrentHashMap<ImageKey, CompletableDeferred<ReaderPage>>()

    // Keys hold no bitmap references. Pixel storage is charged to the same budget as covers.
    private val keys = object : LruCache<ImageKey, Int>(minOf(24 * 1024 * 1024L, Runtime.getRuntime().maxMemory() / 12).toInt()) {
        override fun sizeOf(key: ImageKey, value: Int) = value
        override fun entryRemoved(evicted: Boolean, key: ImageKey, oldValue: Int, newValue: Int?) {
            if (newValue == null) cache.removePage(key)
        }
    }

    fun peek(index: Int, width: Int): ReaderPage? {
        val location = locations[index] ?: return null
        val key = ImageKey(chapterKey, index, width)
        val bitmap = cache.cachedPage(key) ?: return null
        keys.get(key)
        return ReaderPage(location.file, location.width, location.height, bitmap)
    }

    fun wasDisplayed(index: Int) = index in displayed
    fun displayed(index: Int) { displayed.add(index) }

    fun keepAround(visible: IntRange, width: Int, forward: Boolean, extent: Int, vertical: Boolean) {
        val retained = visible.map { ImageKey(chapterKey, it, width) }.toMutableSet()
        var index = if (forward) visible.first - 1 else visible.last + 1
        val step = if (forward) -1 else 1
        var covered = 0L
        while (index >= 0 && covered < extent) {
            val location = locations[index] ?: break
            retained.add(ImageKey(chapterKey, index, width))
            covered += if (vertical) width.toLong() * location.height / location.width.coerceAtLeast(1) else extent.toLong()
            index += step
        }
        synchronized(keys) {
            if (released) return
            preferred = retained
            preferred.forEach { keys.get(it) }
            cache.keepPages(chapterKey, retained, nearby)
        }
    }

    fun keepNear(indices: List<Int>, width: Int) = synchronized(keys) {
        val next = indices.map { ImageKey(chapterKey, it, width) }
        if (!released && nearby != next) {
            nearby = next
            cache.keepPages(chapterKey, preferred, nearby)
        }
    }

    private suspend fun location(index: Int): PageLocation = locations[index]?.takeIf { it.file.isFile }
        ?: shared(index, locating) {
            locations[index]?.takeIf { it.file.isFile } ?: files.withPermit { locate(index) }.also { locations[index] = it.copy(fromDisk = true) }
        }

    private suspend fun <K : Any, V> shared(key: K, flights: ConcurrentHashMap<K, CompletableDeferred<V>>,
        work: suspend () -> V): V {
        val context = currentCoroutineContext()
        while (true) {
            context.ensureActive()
            val pending = CompletableDeferred<V>()
            val existing = flights.putIfAbsent(key, pending)
            if (existing != null) {
                try {
                    return existing.await()
                } catch (canceled: CancellationException) {
                    // Only the caller that was canceled should stop. The owner has removed its flight.
                    context.ensureActive()
                    continue
                }
            }
            try {
                return work().also { pending.complete(it) }
            } catch (error: Throwable) {
                flights.remove(key, pending)
                pending.completeExceptionally(error)
                throw error
            } finally {
                flights.remove(key, pending)
            }
        }
    }

    private suspend fun image(index: Int, width: Int, warming: Boolean = false, entryScope: CoroutineScope? = null): ReaderPage {
        peek(index, width)?.let { return it }
        val key = ImageKey(chapterKey, index, width)
        // Resolve before claiming the decode slot so a visible page can take over a warm file.
        val file = location(index)
        if (entryScope != null) prepareNextFile(entryScope, index + 1)
        return shared(key, decoding) {
            peek(index, width) ?: run {
                val page = try {
                    decodes.withPermit { decode(file, width) }
                } catch (error: java.io.IOException) {
                    if (file.file.isFile) {
                        if (invalidate == null) throw error
                        invalidate.invoke(file)
                    }
                    locations.remove(index, file)
                    val retry = location(index)
                    decodes.withPermit { decode(retry, width) }
                }
                synchronized(keys) {
                    val bytes = page.bitmap.allocationByteCount
                    if (!released && bytes <= keys.maxSize() &&
                        (!warming || key in nearby ||
                            (bytes <= keys.maxSize() - keys.size() && cache.hasRoomForPage(bytes.toLong())))) {
                        preferred.forEach { keys.get(it) }
                        nearby.asReversed().forEach { keys.get(it) }
                        cache.putPage(key, page.bitmap)
                        keys.put(key, bytes)
                    }
                }
                page
            }
        }
    }

    suspend fun localFile(index: Int): java.io.File? =
        locations[index]?.file ?: withContext(thumbnailIo) { localPreview(index) }

    suspend fun cachedSize(index: Int): androidx.compose.ui.unit.IntSize? = withContext(thumbnailIo) {
        val path = localPreview(index) ?: return@withContext null
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path.path, options)
        if (options.outWidth > 0 && options.outHeight > 0)
            androidx.compose.ui.unit.IntSize(options.outWidth, options.outHeight) else null
    }

    suspend fun thumbnail(index: Int, edge: Int) = localThumbnail(localFile(index), edge)

    suspend fun localThumbnail(file: java.io.File?, edge: Int) = withContext(thumbnailIo) {
        if (file?.isFile != true) return@withContext null
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return@withContext null
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > edge * 2) sample *= 2
        android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun clearPreferred() = synchronized(keys) {
        if (preferred.isNotEmpty() || nearby.isNotEmpty()) {
            nearby = emptyList()
            preferred = emptySet()
            cache.keepPages(chapterKey, emptySet())
        }
    }

    fun release() = synchronized(keys) {
        entryWarmup?.cancel()
        released = true
        keys.evictAll()
        cache.keepPages(chapterKey, emptySet())
        onRelease()
    }

    suspend fun entryPage(index: Int, width: Int, warmup: CoroutineScope?) =
        withContext(readerIo) { image(index, width, entryScope = warmup) }

    private fun prepareNextFile(scope: CoroutineScope, index: Int) {
        // The first transfer has finished. Overlap the next file with first-frame decoding.
        entryWarmup = scope.launch {
            try {
                val location = warmFile(index)
                sizes[index] = androidx.compose.ui.unit.IntSize(location.width, location.height)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The visible page retains its normal retry path. */ }
        }
    }

    suspend fun page(index: Int, width: Int): ReaderPage {
        peek(index, width)?.let { return it }
        return withContext(readerIo) { image(index, width) }
    }

    suspend fun warmFile(index: Int): PageLocation {
        return withContext(preloadIo) { location(index) }
    }

    suspend fun warmImage(index: Int, width: Int) {
        if (peek(index, width) != null) return
        withContext(preloadIo) {
            val file = location(index)
            val sample = file.sampleFor(width)
            val estimatedBytes = ((file.width + sample - 1) / sample).toLong() *
                ((file.height + sample - 1) / sample) * 4
            warmDecode.withPermit {
                if (peek(index, width) != null) return@withPermit
                val key = ImageKey(chapterKey, index, width)
                val fits = synchronized(keys) {
                    if (released) false
                    else if (key in nearby) {
                        val nearer = nearby.takeWhile { it != key }.sumOf { (keys.get(it) ?: 0).toLong() }
                        estimatedBytes <= keys.maxSize() - nearer
                    } else {
                        // Distant pages may use spare space, never evict another prepared page.
                        estimatedBytes <= keys.maxSize() - keys.size() && cache.hasRoomForPage(estimatedBytes)
                    }
                }
                if (fits) image(index, width, warming = true)
            }
        }
    }

    companion object {
        private val thumbnailIo = Dispatchers.IO.limitedParallelism(1)
        private val readerIo = Dispatchers.IO.limitedParallelism(2)
        private val warmDecode = kotlinx.coroutines.sync.Semaphore(1)
        private val files = kotlinx.coroutines.sync.Semaphore(5)
        private val decodes = kotlinx.coroutines.sync.Semaphore(2)
        private val preloadIo = Dispatchers.IO.limitedParallelism(3)
    }
}
