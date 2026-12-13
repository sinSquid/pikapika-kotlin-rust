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
internal fun PikaSubscriptionIcon(album: Album, account: AccountSession?, enabled: Boolean, toast: JasmineToastState) {
    val owner = account?.uid ?: return
    val scope = rememberCoroutineScope()
    val saved = album.id in Subscriptions.entries(owner)
    var pending by remember(owner, album.id) { mutableStateOf(false) }
    val loaded = Subscriptions.loaded(owner)
    AlbumActionIcon(
        if (saved) JasmineGlyph.BellFilled else JasmineGlyph.Bell,
        if (!loaded) "重试加载订阅" else if (saved) "取消订阅" else "订阅作品",
        enabled && !pending,
        if (saved) LocalActionIconColors.current.favorite
        else androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        pending = true
        scope.launch {
            try {
                val success = when {
                    !loaded -> Subscriptions.load(owner)
                    saved -> Subscriptions.cancel(owner, setOf(album.id))
                    else -> Subscriptions.subscribe(owner, album)
                }
                if (!success) toast.show("订阅操作失败，请重试", ToastTone.Failure)
            } finally {
                pending = false
            }
        }
    }
}

@Composable
internal fun PikaTagAction(album: Album, account: AccountSession?) {
    val owner = account?.uid ?: return
    if (album.tags.isEmpty()) return
    var picker by remember(album.id, owner) { mutableStateOf(false) }
    TextButton(onClick = { picker = true }) { Text("收藏标签") }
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
internal fun PikaShelf(owner: Long, close: () -> Unit, search: (String) -> Unit) {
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
internal fun SubscriptionUpdates(
    owner: Long,
    gateway: ReaderGateway,
    toast: JasmineToastState,
    bottomPadding: androidx.compose.ui.unit.Dp,
    open: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val subscriptions = Subscriptions.entries(owner)
    val ids = remember(subscriptions) {
        subscriptions.values.sortedWith(compareByDescending<Subscriptions.Row> { it.count }.thenBy { it.title }).map { it.id }
    }
    var managing by remember(owner) { mutableStateOf(false) }
    val selected = remember(owner) { mutableStateListOf<Long>() }
    var confirm by remember(owner) { mutableStateOf(false) }
    var busy by remember(owner) { mutableStateOf(false) }
    var cancelling by remember(owner) { mutableStateOf(false) }
    val loaded = Subscriptions.loaded(owner)
    LaunchedEffect(ids) { selected.retainAll(ids.toSet()) }
    Column(Modifier.fillMaxSize().padding(horizontal = jasmineGutter)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (managing) {
                TextButton(
                    enabled = ids.isNotEmpty(),
                    onClick = {
                        selected.clear()
                        selected.addAll(ids)
                    },
                ) {
                    Text("全选")
                }
                TextButton(enabled = selected.isNotEmpty(), onClick = { confirm = true }) {
                    Text("取消订阅（${selected.size}）")
                }
                TextButton(
                    onClick = {
                        managing = false
                        selected.clear()
                    }
                ) {
                    Text("完成")
                }
            } else {
                TextButton(
                    enabled = !busy && (!loaded || ids.isNotEmpty()),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                when (val failures = Subscriptions.check(owner, gateway)) {
                                    null -> toast.show("订阅读取失败，请重试", ToastTone.Failure)
                                    0 -> toast.show("更新检查完成", ToastTone.Success)
                                    else -> toast.show("$failures 部作品检查失败", ToastTone.Failure)
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(if (busy) "检查中…" else "检查更新")
                }
                TextButton(enabled = ids.isNotEmpty(), onClick = { managing = true }) { Text("管理") }
            }
        }
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = bottomPadding + 8.dp),
        ) {
            if (loaded && ids.isEmpty()) item { Text("暂无订阅，进入漫画详情点击铃铛添加") }
            items(ids.size, key = { ids[it] }) { index ->
                val id = ids[index]
                val item = subscriptions.getValue(id)
                val count = item.count
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    if (managing)
                        androidx.compose.material3.Checkbox(
                            id in selected,
                            { checked -> if (checked) selected.add(id) else selected.remove(id) },
                            modifier =
                                Modifier.semantics {
                                    contentDescription = "选择订阅 " + item.title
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
                        Text(item.title + if (count > 0) " · 有 $count 章更新" else "")
                    }
                }
            }
        }
    }
    if (confirm)
        JasmineDialog(
            "取消选中的订阅？",
            { if (!cancelling) confirm = false },
            actions = { dismiss ->
                TextButton(onClick = dismiss, enabled = !cancelling) { Text("返回") }
                TextButton(
                    enabled = !cancelling && selected.isNotEmpty(),
                    onClick = {
                        val removed = selected.toSet()
                        cancelling = true
                        scope.launch {
                            try {
                                if (Subscriptions.cancel(owner, removed)) selected.clear()
                                else toast.show("取消订阅失败，请重试", ToastTone.Failure)
                                confirm = false
                            } finally {
                                cancelling = false
                            }
                        }
                    }
                ) {
                    Text("取消订阅")
                }
            },
        ) {
            Text("共 " + selected.size + " 部作品")
        }
}
