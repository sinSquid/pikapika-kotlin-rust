package app.jasmine.nativeclient

import android.app.ActivityManager
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

internal const val MiB = 1024 * 1024

internal enum class ReaderBudget(val total: Int, val chapter: Int, val nativeMiB: Int) {
    Tight(32, 24, 64), Normal(64, 48, 96), High(128, 112, 96), Flagship(160, 144, 128);

    companion object {
        fun select(low: Boolean, heap: Long, headroom: Long, available: Long, total: Long, count: Int): ReaderBudget = when {
            low || headroom < heap / 5 || available < 512L * MiB -> Tight
            heap < 256L * MiB || total < 6L * 1024 * MiB || available < 1536L * MiB -> Normal
            total >= 12L * 1024 * MiB && available >= 3072L * MiB && count >= 12 -> Flagship
            else -> High
        }

        fun sample(manager: ActivityManager, count: Int): ReaderBudget {
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            val rt = Runtime.getRuntime()
            val heap = rt.maxMemory()
            return select(info.lowMemory || manager.isLowRamDevice, heap, heap - rt.totalMemory() + rt.freeMemory(),
                info.availMem - info.threshold, info.totalMem, count)
        }
    }
}

internal data class PageKey(val owner: Any, val index: Int, val width: Int)

// One accounting ledger for chapter pages, covers and avatars. Reservations are
// replaced by actual allocation sizes under the same lock when decoding finishes.
internal class ReaderBitmaps {
    private val values = LinkedHashMap<Any, Bitmap>(16, 0.75f, true)
    private val visible = mutableMapOf<Any, Set<PageKey>>()
    private val previous = mutableMapOf<Any, Set<PageKey>>()
    private val near = mutableMapOf<Any, List<PageKey>>()
    private val reserved = mutableMapOf<PageKey, Long>()
    private val changed = MutableStateFlow(0L)
    private var exclusive = false
    private var bytes = 0L
    private var budget = ReaderBudget.Tight

    @Synchronized fun get(key: Any): Bitmap? = values[key]

    @Synchronized fun resize(next: ReaderBudget) {
        if (budget == next) return
        budget = next
        values.keys.filterIsInstance<PageKey>().map { it.owner }.distinct().forEach { trim(it) }
        trim(null)
        changed.value++
    }

    @Synchronized fun keep(owner: Any, current: Set<PageKey>, recent: Set<PageKey>, nearest: List<PageKey>) {
        visible[owner] = current
        previous[owner] = recent
        near[owner] = nearest
    }

    @Synchronized fun release(owner: Any) {
        visible.remove(owner)
        previous.remove(owner)
        near.remove(owner)
        val iterator = values.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if ((entry.key as? PageKey)?.owner !== owner) continue
            bytes -= entry.value.allocationByteCount
            iterator.remove()
        }
    }

    private fun priority(key: Any): Int = when {
        key !is PageKey -> 0
        visible[key.owner]?.contains(key) == true -> 5
        near[key.owner]?.firstOrNull() == key -> 4
        near[key.owner]?.contains(key) == true -> 3
        previous[key.owner]?.contains(key) == true -> 2
        else -> 1
    }

    private fun usage(owner: Any?): Long {
        if (owner == null) return bytes + reserved.values.sum()
        var size = 0L
        for ((key, bitmap) in values) if ((key as? PageKey)?.owner === owner) size += bitmap.allocationByteCount
        for ((key, amount) in reserved) if (key.owner === owner) size += amount
        return size
    }

    // Prove admission before removing anything. A failed warmup must not evict cached pages.
    private fun canFit(owner: Any?, extra: Long, rank: Int): Boolean {
        val limit = (if (owner == null) budget.total else budget.chapter) * MiB
        var needed = usage(owner) + extra - limit
        if (needed <= 0) return true
        for ((key, bitmap) in values) {
            if (owner != null && (key as? PageKey)?.owner !== owner) continue
            if (priority(key) < rank) needed -= bitmap.allocationByteCount
            if (needed <= 0) return true
        }
        return false
    }

    private fun trim(owner: Any?, extra: Long = 0, below: Int = Int.MAX_VALUE): Boolean {
        val limit = (if (owner == null) budget.total else budget.chapter) * MiB
        var excess = usage(owner) + extra - limit
        while (excess > 0) {
            var victim: Any? = null
            var lowest = below
            for (key in values.keys) {
                if (owner != null && (key as? PageKey)?.owner !== owner) continue
                val rank = priority(key)
                if (rank < lowest) {
                    victim = key
                    lowest = rank
                    if (rank == 0) break
                }
            }
            val bitmap = values.remove(victim ?: return false) ?: return false
            bytes -= bitmap.allocationByteCount
            excess -= bitmap.allocationByteCount
        }
        return true
    }

    suspend fun reserve(key: PageKey, estimate: Long, warming: Boolean, large: Boolean): Boolean {
        while (true) {
            val version = synchronized(this) {
                if (warming && budget == ReaderBudget.Tight) return false
                if (!exclusive && (!large || reserved.isEmpty()) && key !in reserved) {
                    val charge = estimate.coerceAtMost(budget.chapter.toLong() * MiB)
                    val rank = if (warming) priority(key) else Int.MAX_VALUE
                    if (canFit(key.owner, charge, rank) && canFit(null, charge, rank)) {
                        trim(key.owner, charge, rank)
                        trim(null, charge, rank)
                        reserved[key] = charge
                        exclusive = large
                        return true
                    }
                }
                if (warming) return false
                changed.value
            }
            changed.first { it != version }
        }
    }

    @Synchronized fun finish(key: PageKey, bitmap: Bitmap?) {
        reserved.remove(key)
        exclusive = false
        if (bitmap != null) put(key, bitmap)
        changed.value++
    }

    @Synchronized fun put(key: Any, bitmap: Bitmap) {
        bytes -= values.remove(key)?.allocationByteCount ?: 0
        values[key] = bitmap
        bytes += bitmap.allocationByteCount
        if (key is PageKey) trim(key.owner)
        trim(null)
    }

    @Synchronized fun evictAll() {
        values.clear()
        bytes = 0
    }
}
