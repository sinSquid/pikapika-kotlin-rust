package app.jasmine.nativeclient

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.util.UUID
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/** All mutations re-read the latest record, including checks that finish after user actions. */
internal object Subscriptions {
    var revision by mutableIntStateOf(0)
        private set

    private val checking = mutableSetOf<Long>()

    fun entries(owner: Long): JSONObject = PikaApplication.shelf(owner, "subscriptions")

    private fun write(owner: Long, data: JSONObject) {
        PikaApplication.saveShelf(owner, "subscriptions", data)
        revision++
    }

    @Synchronized
    fun subscribe(owner: Long, album: Album) {
        val data = entries(owner)
        if (data.has(album.id.toString())) return
        val ids = album.chapters.map { it.remoteId }.filter { it.isNotEmpty() }.toSet()
        data.put(
            album.id.toString(),
            JSONObject()
                .put("title", album.title)
                .put("generation", UUID.randomUUID().toString())
                .put("known", JSONArray(ids.toList()))
                .put("read", JSONArray())
                .put("unread", JSONArray()),
        )
        write(owner, data)
    }

    @Synchronized
    fun cancel(owner: Long, ids: Set<Long>) {
        val data = entries(owner)
        ids.forEach { data.remove(it.toString()) }
        write(owner, data)
    }

    fun unread(item: JSONObject): Set<String> = strings(item, "unread")

    private fun strings(item: JSONObject, key: String): Set<String> {
        val list = item.optJSONArray(key) ?: return emptySet()
        return (0 until list.length()).map { list.getString(it) }.toSet()
    }

    @Synchronized
    fun acknowledge(owner: Long, albumId: Long, remoteId: String) {
        if (remoteId.isEmpty()) return
        val data = entries(owner)
        val item = data.optJSONObject(albumId.toString()) ?: return
        val read = strings(item, "read") + remoteId
        item.put("read", JSONArray(read.toList()))
        item.put("unread", JSONArray((unread(item) - remoteId).toList()))
        write(owner, data)
    }

    /** Snapshot generations also migrate the earlier timestamp-only subscription format. */
    @Synchronized
    fun begin(owner: Long): Map<Long, String> {
        val data = entries(owner)
        var changed = false
        val result =
            data.keys().asSequence().toList().associate { id ->
                val item = data.getJSONObject(id)
                if (!item.has("generation")) {
                    item.put("generation", UUID.randomUUID().toString())
                    changed = true
                }
                id.toLong() to item.getString("generation")
            }
        if (changed) write(owner, data)
        return result
    }

    @Synchronized
    fun merge(owner: Long, album: Album, generation: String) {
        val data = entries(owner)
        val item = data.optJSONObject(album.id.toString()) ?: return
        if (item.optString("generation") != generation) return
        val now = album.chapters.map { it.remoteId }.filter { it.isNotEmpty() }.toSet()
        // Missing remote identifiers cannot establish a reliable baseline.
        if (now.size != album.chapters.size) return
        val newIds = if (item.has("known")) now - strings(item, "known") else emptySet()
        val unread = ((unread(item) + newIds) intersect now) - strings(item, "read")
        item
            .put("title", album.title)
            .put("known", JSONArray(now.toList()))
            .put("unread", JSONArray(unread.toList()))
        item.remove("updated")
        write(owner, data)
    }

    suspend fun check(owner: Long, gateway: ReaderGateway): String {
        if (!checking.add(owner)) return "正在检查更新"
        var failed = 0
        try {
            val snapshot = begin(owner)
            for ((id, generation) in snapshot) {
                try {
                    merge(owner, gateway.album(id), generation)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed++
                }
            }
            return if (failed > 0) "$failed 部作品检查失败，其余已更新" else "更新检查完成"
        } finally {
            checking.remove(owner)
        }
    }

    fun total(owner: Long): Int {
        val data = entries(owner)
        return data.keys().asSequence().sumOf { unread(data.getJSONObject(it)).size }
    }
}
