package app.jasmine.nativeclient

import android.os.SystemClock
import android.util.AtomicFile
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal object ApiRoutes {
    private class State {
        var failures = 0
        var until = 0L
        var success = .8
        var duration = 1000L
        var firstByte = 500L
        fun score() = .5 * success + .3 / (1 + duration / 1000.0) + .2 / (1 + firstByte / 500.0)
    }
    private val records = mutableMapOf<Pair<String, String>, State>()
    private var network: Any? = null
    @Synchronized fun networkChanged(value: Any?) {
        if (network != value) { network = value; records.clear() }
    }

    @Synchronized fun record(host: String, endpoint: String, ok: Boolean, ms: Long, first: Long? = null) {
        val state = records.getOrPut(host to endpoint) { State() }
        state.success = state.success * .7 + if (ok) .3 else 0.0
        if (ok) {
            state.duration = ms
            if (first != null) state.firstByte = first
            state.failures = 0
            state.until = 0
        } else if (++state.failures >= 2) {
            state.until = SystemClock.elapsedRealtime() + (60000L shl (state.failures - 2).coerceAtMost(3)).coerceAtMost(300000L)
        }
    }

    @Synchronized fun choose(hosts: List<String>, endpoint: String, preferSession: Boolean): String? {
        val now = SystemClock.elapsedRealtime()
        val available = hosts.filter { (records[it to endpoint]?.until ?: 0) <= now }
        val host = hosts.firstOrNull()?.takeIf { preferSession && it in available } ?: available.maxByOrNull { host ->
                val state = records[host to endpoint]
                val probe = records[host to "probe"]
                (state?.score() ?: probe?.score() ?: State().score()) + if (host == hosts.first()) .02 else 0.0
            } ?: return null
        records[host to endpoint]?.let { if (it.failures >= 2) it.until = now + 6500 }
        return host
    }
}

internal object ReadQueue {
    // A prefetch or a download must never occupy both public API workers.
    enum class Priority { Adjacent, Prefetch, Download }

    private class Ticket(val priority: Priority) {
        val turn = CompletableDeferred<Unit>()
    }
    private val waiting = mutableListOf<Ticket>()
    private var occupied = 0
    private object Background : CoroutineContext.Element, CoroutineContext.Key<Background> {
        override val key: CoroutineContext.Key<*> get() = this
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    private val chapterIo = Dispatchers.IO.limitedParallelism(2)

    suspend fun <T> backgroundChapter(priority: Priority = Priority.Download, action: suspend () -> T): T {
        val ticket = Ticket(priority)
        val queued = synchronized(waiting) {
            if (occupied >= 2) waiting.add(ticket) else {
                occupied++
                false
            }
        }
        try {
            if (queued) ticket.turn.await()
            currentCoroutineContext().ensureActive()
            return withContext(Background) { action() }
        } finally {
            val next = synchronized(waiting) {
                // A cancelled waiter does not own the slot. Once selected, it must pass it on.
                if (waiting.remove(ticket)) null else {
                    val selected = waiting.minByOrNull { it.priority }
                    if (selected == null) occupied-- else waiting.remove(selected)
                    selected
                }
            }
            next?.turn?.complete(Unit)
        }
    }

    private val sequence = AtomicLong()
    private class Task(val rank: Int, val work: Runnable) : Runnable, Comparable<Task> {
        val order = sequence.incrementAndGet()
        override fun compareTo(other: Task) = compareValuesBy(this, other, Task::rank, Task::order)
        override fun run() = work.run()
    }
    private val pool = ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, PriorityBlockingQueue())
    fun dispatcher(rank: Int) = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (context[Background] != null) chapterIo.dispatch(context, block)
            else pool.execute(Task(rank, block))
        }
    }
}

internal class PublicCache(private val root: File) {
    private val versions = ConcurrentHashMap<File, Long>()
    private val invalidFiles = ConcurrentHashMap.newKeySet<File>()
    private val locks = Array(32) { Any() }
    private val freeEntries = AtomicInteger()
    private val trimming = AtomicBoolean()
    private val maintenance = CoroutineScope(Dispatchers.IO)

    private fun lock(file: File) = locks[file.hashCode() and (locks.size - 1)]

    fun version(file: File): Long = versions[file] ?: 0L

    fun invalidate(file: File) = synchronized(lock(file)) {
        versions[file] = version(file) + 1
        AtomicFile(file).delete()
        if (file.exists()) invalidFiles.add(file)
    }

    fun readVersioned(file: File, version: Long): JSONObject? = synchronized(lock(file)) {
        if (version(file) == version && file !in invalidFiles) read(file) else null
    }

    fun writeVersioned(file: File, version: Long, value: JSONObject): Boolean =
        store(file, value, version)

    fun file(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return root.resolve(android.util.Base64.encodeToString(digest, 11))
    }

    fun read(file: File): JSONObject? = runCatching {
        val bytes = synchronized(lock(file)) {
            if (!file.exists()) return null
            AtomicFile(file).readFully()
        }
        JSONObject(String(bytes, Charsets.UTF_8))
    }.getOrNull()

    fun write(file: File, value: JSONObject) {
        store(file, value, null)
    }

    private fun store(file: File, value: JSONObject, expected: Long?): Boolean {
        val copy = JSONObject(value.toString())
        copy.remove("favorite")
        copy.remove("liked")
        val bytes = copy.toString().toByteArray()
        val added = synchronized(lock(file)) {
            if (expected != null && version(file) != expected) return false
            val isNew = !file.exists()
            val target = AtomicFile(file)
            val stream = target.startWrite()
            try {
                stream.write(bytes)
                target.finishWrite(stream)
                invalidFiles.remove(file)
            } catch (e: Exception) {
                target.failWrite(stream)
                throw e
            }
            isNew
        }
        if (added && freeEntries.decrementAndGet() < 0 && trimming.compareAndSet(false, true)) {
            maintenance.launch {
                try {
                    trim()
                } finally {
                    trimming.set(false)
                }
            }
        }
        return true
    }

    private fun trim() {
        // Reserve room only for files observed on disk. Keep writes during the scan in the count.
        val before = freeEntries.get()
        val files = root.listFiles()?.filterNot { '.' in it.name } ?: return
        var count = files.size
        if (count > 256) {
            val oldest = files.map { it to it.lastModified() }.sortedBy { it.second }.take(count - 224)
            for ((file, modified) in oldest) synchronized(lock(file)) {
                if (file.lastModified() == modified) {
                    AtomicFile(file).delete()
                    if (!file.exists()) count--
                }
            }
        }
        freeEntries.addAndGet(256 - count - before)
    }
}
