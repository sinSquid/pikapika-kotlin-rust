package app.jasmine.nativeclient

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditRegressionTest {
    @Test
    fun readingOptionsKeepPreviousValuesAndRoundTripNegativeMargins() {
        val defaults = DisplaySettings.decode(null)
        assertEquals(8, defaults.preloadCount)
        assertEquals(4, defaults.preloadConcurrency)
        assertTrue(defaults.disablePinch && defaults.doubleTap)
        assertEquals(4, DisplaySettings.decode("""{"preloadCount":4}""").preloadCount)
        assertFalse(DisplaySettings.decode("""{"preloadCount":4}""").disablePinch)
        val crop = defaults.copy(marginPercent = -3, marginDp = -6, preloadConcurrency = 6, doubleTap = false)
        assertEquals(crop, DisplaySettings.decode(crop.encode()))
        assertEquals(crop, DisplaySettings.decode(crop.copy(marginPercent = -5, marginDp = -20).encode()))
        assertEquals(60, crop.copy(fixedMargin = true, marginDp = 20).horizontalMargin(400, 3f))
        assertEquals(-12, crop.horizontalMargin(400, 3f))
        assertEquals(-18, crop.copy(fixedMargin = true).horizontalMargin(400, 3f))
        assertEquals(20, crop.copy(marginPercent = 5).horizontalMargin(400, 3f))
        assertFalse(DisplaySettings.decode(crop.copy(disablePinch = false).encode()).disablePinch)
        assertEquals(0, DisplaySettings.decode(crop.copy(preloadCount = 0).encode()).preloadCount)
    }

    @Test
    fun rememberedCredentialsRequireMatchingAccountAndRoute() {
        val account = AccountSession.decode("""{"uid":7,"username":"sample","pica_token":"fixture"}""")!!
        assertFalse(ApiFailure("authentication", null).confirmsExpiry())
        assertFalse(ApiFailure("http", 403).confirmsExpiry())
        assertFalse(ApiFailure("http", 429).confirmsExpiry())
        assertTrue(ApiFailure("http", 401).confirmsExpiry())
        assertTrue(ApiFailure("service", 401).confirmsExpiry())
        val saved = RememberedLogin(7, "https://example.test", "sample", "fixture")
        val restored = RememberedLogin.decode(saved.encode())!!
        assertTrue(restored.matches("https://example.test/", account))
        assertFalse(restored.matches("https://other.test", account))
        assertFalse(RememberedLogin(8, saved.origin, "other", "fixture").matches(saved.origin, account))
        assertTrue(RememberedLogin.decode(JSONObject(saved.encode()).put("password", "").toString()) == null)
    }

    @Test
    fun readerPressureAndReservationAreBounded() = runBlocking {
        fun tier(low: Boolean, count: Int) = ReaderBudget.select(low, 256L * MiB, 180L * MiB,
            4000L * MiB, 15000L * MiB, count)
        assertEquals(ReaderBudget.Tight, tier(true, 16))
        assertEquals(ReaderBudget.High, tier(false, 8))
        assertEquals(ReaderBudget.Flagship, tier(false, 12))
        val store = ReaderBitmaps()
        store.resize(ReaderBudget.Normal)
        val first = PageKey(Any(), 0, 1024)
        val next = first.copy(index = 1)
        assertTrue(store.reserve(first, 28L * MiB, true, false))
        assertFalse(store.reserve(next, 24L * MiB, true, false))
        store.finish(first, null)
        assertTrue(store.reserve(next, 24L * MiB, true, true))
        assertFalse(store.reserve(first, 1L * MiB, true, false))
        store.finish(next, null)
        store.resize(ReaderBudget.Tight)
        assertFalse(store.reserve(first, 1L * MiB, true, false))
    }

    @Test
    fun backgroundChaptersLeaveRoomForAnInteractiveRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val count = java.util.concurrent.atomic.AtomicInteger()
        val first = List(2) { launch {
            ReadQueue.backgroundChapter {
                kotlinx.coroutines.withContext(ReadQueue.dispatcher(0)) {
                    if (count.incrementAndGet() == 2) started.complete(Unit)
                    runBlocking { release.await() }
                }
            }
        } }
        try {
            withTimeout(2000) { started.await() }
            val second = launch(start = CoroutineStart.UNDISPATCHED) {
                ReadQueue.backgroundChapter { assertTrue(release.isCompleted) }
            }
            withTimeout(2000) {
                kotlinx.coroutines.withContext(ReadQueue.dispatcher(0)) { assertFalse(second.isCompleted) }
            }
        } finally {
            release.complete(Unit)
            first.forEach { it.join() }
        }
    }

    @Test
    fun adjacentChaptersPassQueuedDownloadsAndSkipCancelledWaiters() = runBlocking {
        val order = mutableListOf<ReadQueue.Priority>()
        val release = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val active = launch(start = CoroutineStart.UNDISPATCHED) {
            ReadQueue.backgroundChapter { release.await() }
        }
        val other = launch(start = CoroutineStart.UNDISPATCHED) {
            ReadQueue.backgroundChapter { second.await() }
        }
        fun enqueue(priority: ReadQueue.Priority) = launch(start = CoroutineStart.UNDISPATCHED) {
            ReadQueue.backgroundChapter(priority) { order.add(priority) }
        }
        val queued = ReadQueue.Priority.entries.reversed().map { enqueue(it) }
        enqueue(ReadQueue.Priority.Adjacent).cancelAndJoin()
        release.complete(Unit)
        withTimeout(2000) {
            active.join()
            queued.forEach { it.join() }
            second.complete(Unit)
            other.join()
        }
        assertEquals(ReadQueue.Priority.entries.toList(), order)
    }

    @Test
    fun weeklyOptionsRejectBrokenPayloads() {
        assertThrows(IllegalArgumentException::class.java) { weeklyOptions(JSONObject()) }
        val valid = JSONObject("""{"categories":[{"id":"1","time":"Week"}],"type":[{"id":"a","title":"Topic"}]}""")
        assertEquals(listOf("1" to "Week"), weeklyOptions(valid).first)
        valid.getJSONArray("type").getJSONObject(0).put("id", "")
        assertThrows(IllegalArgumentException::class.java) { weeklyOptions(valid) }
    }

}
