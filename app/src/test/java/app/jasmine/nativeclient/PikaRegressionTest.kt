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

class PikaRegressionTest {
    @Test
    fun imageRoutesDistinguishTheSelectedOriginFromProbeOnlyHosts() {
        val images = NetworkRoute.Images
        for (host in images.builtInOrigins) {
            val selected = NetworkSettings().withOrigin(images, host)
            assertTrue(images.supportsSelection(host))
            assertEquals(host, selected.images)
            assertEquals(host, NetworkSettings.decode(selected.encode()).images)
        }
        assertTrue(images.supportsSelection("https://192.0.2.1"))
        assertFalse(images.supportsSelection("https://example.org"))
    }

    @Test
    fun searchUsesDistinctFiltersWithoutRemappingOldHistory() {
        assertEquals(listOf(0, 2, 3, 5), catalogSearchFields.map { it.first })
        assertEquals("汉化组", searchFieldLabel(5))
        assertEquals("上传者", searchFieldLabel(6))
        for (field in listOf(1, 4, 5, 6)) {
            assertEquals(field, CatalogQuery.Search("sample", field, "ua").payload().getInt("field"))
        }
    }

    @Test
    fun repeatedPageCanLeadToNewWorksAndLoopIsBounded() {
        val sample = CatalogPage(listOf(CatalogItem(7L, "fixture", "", null)), 4, emptyList())
        assertTrue(hasNextCatalogPage(sample, received = 1, repeatPages = 0, favorites = false))
        assertTrue(hasNextCatalogPage(sample, received = 2, repeatPages = 1, favorites = false))
        val next = sample.copy(items = listOf(CatalogItem(8L, "next", "", null)))
        assertTrue(hasNextCatalogPage(next, received = 3, repeatPages = 0, favorites = false))
        assertFalse(hasNextCatalogPage(next, received = 4, repeatPages = 0, favorites = false))
        assertFalse(hasNextCatalogPage(sample.copy(items = emptyList()), 1, 0, false))
        assertFalse(hasNextCatalogPage(sample.copy(total = null), 4, 3, false))
    }

    @Test
    fun validEmptyCommentsAreDistinctFromMalformedResponses() {
        validateCommentList(JSONObject("""{"list":[],"total":0}"""))
        assertThrows(JSONException::class.java) { validateCommentList(JSONObject("""{"total":0}""")) }
        assertThrows(JSONException::class.java) { validateCommentList(JSONObject("""{"list":[{"CID":"2"}]}""")) }
        assertThrows(JSONException::class.java) { validateCommentList(JSONObject("""{"list":[1]}""")) }
        validateCommentList(JSONObject("""{"list":[{"CID":"2","content":"fixture","replys":[]}]}"""))
    }

    @Test
    fun pngCheckRejectsTruncatedAndCorruptedOfflinePage() {
        val valid = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNgYGAAAAAEAAH2FzhVAAAAAElFTkSuQmCC",
        )
        val directory = java.nio.file.Files.createTempDirectory("jasmine-offline-page").toFile()
        try {
            val file = directory.resolve("page.png")
            file.writeBytes(valid)
            assertTrue(file.hasCompletePng())
            file.writeBytes(valid.copyOf(valid.size - 6))
            assertFalse(file.hasCompletePng())
            valid[45] = (valid[45].toInt() xor 1).toByte()
            file.writeBytes(valid)
            assertFalse(file.hasCompletePng())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun differentChaptersCanRunWhileSameChapterWaits() = runBlocking {
        val key = DownloadKey(1, 2, 3)
        val sameOldBucket = key.copy(chapter = key.chapter + 32)
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            withChapterLock(key) { release.await() }
        }
        var secondEntered = false
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            withChapterLock(key) { secondEntered = true }
        }
        try {
            assertFalse(secondEntered)
            withTimeout(1000) { withChapterLock(sameOldBucket) { assertFalse(secondEntered) } }
        } finally {
            release.complete(Unit)
            first.join()
            second.join()
        }
        assertTrue(secondEntered)
    }

    @Test
    fun endOfChapterRequiresDwellAndLeavingCancelsTheMark() = runBlocking {
        var marked = 0
        awaitReadingEnd(false) { marked++ }
        val fastSwipe = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitReadingEnd(true) { marked++ }
        }
        fastSwipe.cancelAndJoin()
        assertEquals(0, marked)
        awaitReadingEnd(true) { marked++ }
        assertEquals(1, marked)
    }

}
