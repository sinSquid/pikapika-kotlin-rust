package app.jasmine.nativeclient

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun PikaShelfActions(album: Album, account: AccountSession?) {
    val owner = account?.uid ?: return
    var picker by remember(album.id) { mutableStateOf(false) }
    val subscriptionRevision = Subscriptions.revision
    val saved =
        remember(album.id, owner, subscriptionRevision) {
            Subscriptions.entries(owner).has(album.id.toString())
        }
    Row {
        TextButton(
            onClick = {
                if (saved) Subscriptions.cancel(owner, setOf(album.id))
                else Subscriptions.subscribe(owner, album)
            }
        ) {
            JasmineIcon(JasmineGlyph.Bell)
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
    var tags by remember(owner) { mutableStateOf(PikaApplication.shelf(owner, "tags")) }
    JasmineDialog(
        "收藏标签",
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
    }
}

@Composable
internal fun SubscriptionUpdates(owner: Long, gateway: ReaderGateway, open: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val revision = Subscriptions.revision
    val subscriptions = remember(owner, revision) { Subscriptions.entries(owner) }
    val ids =
        subscriptions
            .keys()
            .asSequence()
            .map(String::toLong)
            .toList()
            .sortedWith(
                compareByDescending<Long> {
                        Subscriptions.unread(subscriptions.getJSONObject(it.toString())).size
                    }
                    .thenBy { subscriptions.getJSONObject(it.toString()).getString("title") }
            )
    var managing by remember(owner) { mutableStateOf(false) }
    val selected = remember(owner) { mutableStateListOf<Long>() }
    var confirm by remember(owner) { mutableStateOf(false) }
    var busy by remember(owner) { mutableStateOf(false) }
    var message by remember(owner) { mutableStateOf("") }
    LaunchedEffect(ids) { selected.retainAll(ids.toSet()) }
    androidx.compose.foundation.lazy.LazyColumn(
        contentPadding =
            androidx.compose.foundation.layout.PaddingValues(
                horizontal = jasmineGutter,
                vertical = 8.dp,
            )
    ) {
        item {
            Row {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                message = Subscriptions.check(owner, gateway)
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(if (busy) "检查中…" else "检查更新")
                }
                TextButton(
                    onClick = {
                        managing = !managing
                        selected.clear()
                    }
                ) {
                    Text(if (managing) "完成" else "管理")
                }
                if (managing)
                    TextButton(
                        onClick = {
                            selected.clear()
                            selected.addAll(ids)
                        }
                    ) {
                        Text("全选")
                    }
            }
            if (message.isNotEmpty()) Text(message)
            if (ids.isEmpty()) Text("暂无订阅，进入漫画详情点击铃铛添加")
        }
        items(ids.size, key = { ids[it] }) { index ->
            val id = ids[index]
            val item = subscriptions.getJSONObject(id.toString())
            val count = Subscriptions.unread(item).size
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (managing)
                    androidx.compose.material3.Checkbox(
                        id in selected,
                        { checked -> if (checked) selected.add(id) else selected.remove(id) },
                        modifier =
                            Modifier.semantics {
                                contentDescription = "选择订阅 " + item.getString("title")
                            },
                    )
                TextButton(
                    onClick = {
                        if (managing) {
                            if (!selected.remove(id)) selected.add(id)
                        } else open(id)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(item.getString("title") + if (count > 0) " · 有 $count 章更新" else "")
                }
            }
        }
        if (managing)
            item {
                TextButton(enabled = selected.isNotEmpty(), onClick = { confirm = true }) {
                    Text("取消订阅（" + selected.size + "）")
                }
            }
    }
    if (confirm)
        JasmineDialog(
            "取消选中的订阅？",
            { confirm = false },
            actions = { dismiss ->
                TextButton(onClick = dismiss) { Text("返回") }
                TextButton(
                    onClick = {
                        Subscriptions.cancel(owner, selected.toSet())
                        selected.clear()
                        confirm = false
                    }
                ) {
                    Text("取消订阅")
                }
            },
        ) {
            Text("共 " + selected.size + " 部作品")
        }
}
