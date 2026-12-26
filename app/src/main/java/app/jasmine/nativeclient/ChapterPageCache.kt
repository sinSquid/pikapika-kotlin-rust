package app.jasmine.nativeclient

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
    @Volatile private var released = false
    private var entryWarmup: Job? = null
    private var visibleKeys = emptySet<PageKey>()
    private var preferred = emptySet<PageKey>()
    private var nearby = emptyList<PageKey>()
    private val displayed = ConcurrentHashMap.newKeySet<Int>()
    private val locations = ConcurrentHashMap<Int, PageLocation>()
    private val locating = ConcurrentHashMap<Int, CompletableDeferred<PageLocation>>()
    private val decoding = ConcurrentHashMap<PageKey, CompletableDeferred<ReaderPage?>>()

    fun peek(index: Int, width: Int): ReaderPage? {
        val location = locations[index] ?: return null
        val key = PageKey(chapterKey, index, width)
        val bitmap = cache.bitmaps.get(key) ?: return null
        return ReaderPage(location.file, location.width, location.height, bitmap)
    }

    fun wasDisplayed(index: Int) = index in displayed
    fun displayed(index: Int) { displayed.add(index) }

    fun keepAround(visible: IntRange, width: Int, forward: Boolean, extent: Int, vertical: Boolean) {
        val retained = mutableSetOf<PageKey>()
        var index = if (forward) visible.first - 1 else visible.last + 1
        val step = if (forward) -1 else 1
        var covered = 0L
        while (index >= 0 && covered < extent) {
            val location = locations[index] ?: break
            retained.add(PageKey(chapterKey, index, width))
            covered += if (vertical) width.toLong() * location.height / location.width.coerceAtLeast(1) else extent.toLong()
            index += step
        }
        synchronized(chapterKey) {
            if (released) return
            visibleKeys = visible.mapTo(mutableSetOf()) { PageKey(chapterKey, it, width) }
            preferred = retained
            cache.bitmaps.keep(chapterKey, visibleKeys, preferred, nearby)
        }
    }

    fun keepNear(indices: List<Int>, width: Int) = synchronized(chapterKey) {
        val next = indices.map { PageKey(chapterKey, it, width) }
        if (!released && nearby != next) {
            nearby = next
            cache.bitmaps.keep(chapterKey, visibleKeys, preferred, nearby)
        }
    }

    private suspend fun location(index: Int): PageLocation = locations[index]?.takeIf { it.file.isFile }
        ?: sharedImageLoad(index, locating) {
            locations[index]?.takeIf { it.file.isFile } ?: files.withPermit { locate(index) }.also { locations[index] = it.copy(fromDisk = true) }
        }

    private suspend fun decodeReserved(
        key: PageKey, file: PageLocation, warming: Boolean,
        promote: ((java.io.File) -> java.io.File)? = null,
    ): ReaderPage? = decodes.withPermit {
        val sample = file.sampleFor(key.width)
        val estimate = ((file.width + sample - 1) / sample).toLong() * ((file.height + sample - 1) / sample) * 4
        val large = file.height > 8192 || estimate >= 12L * MiB
        if (!cache.bitmaps.reserve(key, estimate, warming, large)) return@withPermit null
        var result: ReaderPage? = null
        try {
            currentCoroutineContext().ensureActive()
            val page = decode(file, key.width)
            currentCoroutineContext().ensureActive()
            result = if (promote == null) page else page.copy(file = promote(file.file))
            result
        } finally {
            synchronized(chapterKey) {
                cache.bitmaps.finish(key, if (released) null else result?.bitmap)
            }
        }
    }

    private suspend fun image(index: Int, width: Int, warming: Boolean = false, entryScope: CoroutineScope? = null): ReaderPage? {
        peek(index, width)?.let { return it }
        val key = PageKey(chapterKey, index, width)
        val file = location(index)
        if (entryScope != null) prepareNextFile(entryScope, index + 1)
        do {
            val loaded = sharedImageLoad(key, decoding) {
                peek(index, width) ?: try {
                    decodeReserved(key, file, warming)
                } catch (error: java.io.IOException) {
                    if (file.file.isFile) {
                        if (invalidate == null) throw error
                        invalidate.invoke(file)
                    }
                    locations.remove(index)
                    decodeReserved(key, location(index), warming)
                }
            }
            // A visible waiter can take over when a speculative decode declined its reservation.
            if (loaded != null || warming) return loaded
        } while (true)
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

    fun clearPreferred() = synchronized(chapterKey) {
        if (visibleKeys.isNotEmpty() || preferred.isNotEmpty()) {
            visibleKeys = emptySet()
            nearby = emptyList()
            preferred = emptySet()
            cache.bitmaps.keep(chapterKey, visibleKeys, preferred, nearby)
        }
    }

    fun release() = synchronized(chapterKey) {
        entryWarmup?.cancel()
        released = true
        cache.bitmaps.release(chapterKey)
        onRelease()
    }

    suspend fun entryPage(index: Int, width: Int, warmup: CoroutineScope?) =
        withContext(readerIo) { requireNotNull(image(index, width, entryScope = warmup)) }

    suspend fun refreshedPage(
        index: Int, width: Int, download: () -> PageLocation, promote: (java.io.File) -> java.io.File,
    ): ReaderPage = withContext(readerIo) {
        val staged = files.withPermit { download() }
        currentCoroutineContext().ensureActive()
        val page = requireNotNull(decodeReserved(PageKey(chapterKey, index, width), staged, false, promote))
        locations[index] = PageLocation(page.file, page.width, page.height)
        page
    }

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
        return withContext(readerIo) { requireNotNull(image(index, width)) }
    }

    suspend fun warmFile(index: Int): PageLocation {
        return withContext(preloadIo) { location(index) }
    }

    suspend fun warmImage(index: Int, width: Int) {
        if (peek(index, width) != null) return
        withContext(preloadIo) {
            warmDecode.withPermit {
                if (!released && cache.foreground) image(index, width, warming = true)
            }
        }
    }

    companion object {
        private val thumbnailIo = Dispatchers.IO.limitedParallelism(1)
        private val readerIo = Dispatchers.IO.limitedParallelism(2)
        private val warmDecode = kotlinx.coroutines.sync.Semaphore(2)
        private val files = kotlinx.coroutines.sync.Semaphore(8)
        private val decodes = kotlinx.coroutines.sync.Semaphore(3)
        private val preloadIo = Dispatchers.IO.limitedParallelism(6)
    }
}

internal suspend fun <K : Any, V> sharedImageLoad(key: K, flights: ConcurrentHashMap<K, CompletableDeferred<V>>,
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
