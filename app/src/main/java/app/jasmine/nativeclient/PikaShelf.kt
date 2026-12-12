package app.jasmine.nativeclient

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun PikaShelfActions(album: Album, account: AccountSession?) {
    val owner = account?.uid ?: return
    var picker by remember(album.id) { mutableStateOf(false) }
    var saved by
        remember(album.id, owner) {
            mutableStateOf(PikaApplication.shelf(owner, "subscriptions").has(album.id.toString()))
        }
    Row {
        TextButton(
            onClick = {
                val data = PikaApplication.shelf(owner, "subscriptions")
                if (saved) data.remove(album.id.toString())
                else
                    data.put(
                        album.id.toString(),
                        JSONObject().put("title", album.title).put("updated", album.updated),
                    )
                PikaApplication.saveShelf(owner, "subscriptions", data)
                saved = !saved
            }
        ) {
            Text(if (saved) "取消订阅" else "订阅作品")
        }
        if (album.tags.isNotEmpty()) TextButton(onClick = { picker = true }) { Text("收藏标签") }
    }
    if (picker)
        JasmineDialog("收藏标签", { picker = false }, scrollable = true) {
            album.tags.forEach { tag ->
                TextButton(
                    onClick = {
                        val data = PikaApplication.shelf(owner, "tags")
                        data.put(tag, true)
                        PikaApplication.saveShelf(owner, "tags", data)
                        picker = false
                    }
                ) {
                    Text(tag)
                }
            }
        }
}

@Composable
internal fun PikaShelf(
    owner: Long,
    gateway: ReaderGateway,
    close: () -> Unit,
    open: (Long) -> Unit,
    search: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tags by remember(owner) { mutableStateOf(PikaApplication.shelf(owner, "tags")) }
    var subscriptions by
        remember(owner) { mutableStateOf(PikaApplication.shelf(owner, "subscriptions")) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    JasmineDialog(
        "标签与订阅",
        close,
        scrollable = true,
        actions = { dismiss -> TextButton(onClick = dismiss) { Text("关闭") } },
    ) {
        Text("收藏标签")
        tags.keys().asSequence().toList().sorted().forEach { tag ->
            Row {
                TextButton(
                    onClick = {
                        search(tag)
                        close()
                    }
                ) {
                    Text(tag)
                }
                TextButton(
                    onClick = {
                        tags = JSONObject(tags.toString()).apply { remove(tag) }
                        PikaApplication.saveShelf(owner, "tags", tags)
                    }
                ) {
                    Text("移除")
                }
            }
        }
        TextButton(
            enabled = !busy,
            onClick = {
                busy = true
                scope.launch {
                    try {
                        val updated = JSONObject(subscriptions.toString())
                        var count = 0
                        for (id in updated.keys().asSequence().toList()) {
                            val item = updated.getJSONObject(id)
                            val remote = gateway.album(id.toLong())
                            if (
                                remote.updated.isNotBlank() &&
                                    remote.updated != item.optString("updated")
                            ) {
                                item.put("updated", remote.updated).put("unread", true)
                                count++
                            }
                        }
                        subscriptions = updated
                        PikaApplication.saveShelf(owner, "subscriptions", updated)
                        message = "$count 部作品有更新"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        message = e.message ?: "检查失败"
                    } finally {
                        busy = false
                    }
                }
            },
        ) {
            Text(if (busy) "检查中…" else "检查订阅更新")
        }
        if (message.isNotEmpty()) Text(message)
        subscriptions.keys().asSequence().toList().forEach { id ->
            val item = subscriptions.getJSONObject(id)
            Row {
                TextButton(
                    onClick = {
                        subscriptions =
                            JSONObject(subscriptions.toString()).apply {
                                getJSONObject(id).put("unread", false)
                            }
                        PikaApplication.saveShelf(owner, "subscriptions", subscriptions)
                        open(id.toLong())
                        close()
                    }
                ) {
                    Text(
                        (if (item.optBoolean("unread")) "有更新 · " else "") + item.getString("title")
                    )
                }
                TextButton(
                    onClick = {
                        subscriptions = JSONObject(subscriptions.toString()).apply { remove(id) }
                        PikaApplication.saveShelf(owner, "subscriptions", subscriptions)
                    }
                ) {
                    Text("移除")
                }
            }
        }
    }
}
