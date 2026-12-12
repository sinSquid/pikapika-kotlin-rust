package app.pikapika.nativeclient

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DownloadShelf(embedded: Boolean = false, exit: () -> Unit) {
    val c = LocalContext.current
    var tasks by remember { mutableStateOf(Downloads.list(c)) }
    var reading by remember { mutableStateOf<Download?>(null) }
    var deleting by remember { mutableStateOf(emptyList<Book>()) }
    val selected = remember { mutableStateListOf<String>() }
    var managing by remember { mutableStateOf(false) }
    var transferSelection by remember { mutableStateOf(emptySet<String>()) }
    val scope = rememberCoroutineScope()
    val prefs = Downloads.prefs(c)
    DisposableEffect(prefs) {
        val observer =
            SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> tasks = Downloads.list(c) }
        prefs.registerOnSharedPreferenceChangeListener(observer)
        tasks = Downloads.list(c)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(observer) }
    }
    fun back() {
        if (reading != null) reading = null else exit()
    }
    BackHandler(enabled = !embedded || reading != null) { back() }
    Column(
        Modifier.fillMaxSize()
            .then(if (embedded) Modifier else Modifier.safeDrawingPadding())
            .padding(12.dp)
    ) {
        if (!embedded || reading != null) TextButton(onClick = { back() }) { Text("返回") }
        val item = reading
        if (item != null) {
            Text(item.chapter.name)
            val local = tasks.filter { it.book.id == item.book.id && it.state == "已完成" }
            key(item.key) {
                Reader(
                    null,
                    item.book,
                    item.chapter,
                    c.getSharedPreferences("reading", 0),
                    local,
                ) { ep ->
                    reading = local.firstOrNull { it.chapter.id == ep.id }
                }
            }
        } else {
            Text("下载", style = MaterialTheme.typography.headlineMedium)
            var tools by remember { mutableStateOf(false) }
            if (tools) {
                BackHandler { tools = false }
                LazyColumn {
                    item {
                        TextButton(onClick = { tools = false }) { Text("返回书架") }
                        TransferActions(
                            tasks.filter {
                                transferSelection.isEmpty() || it.book.id in transferSelection
                            }
                        )
                        LanShareControl()
                    }
                }
                return@Column
            }
            TextButton(
                onClick = {
                    transferSelection = selected.toSet()
                    tools = true
                }
            ) {
                Text("导入导出与共享")
            }
            var search by remember { mutableStateOf("") }
            val folders = c.getSharedPreferences("download_folders", 0)
            var folder by remember { mutableStateOf("全部") }
            var moving by remember { mutableStateOf(emptyList<Book>()) }
            var version by remember { mutableIntStateOf(0) }
            val choices =
                remember(version, tasks) {
                    listOf("全部") +
                        tasks.map { folders.getString(it.book.id, "默认") ?: "默认" }.distinct()
                }
            if (tasks.isNotEmpty()) {
                OutlinedTextField(
                    search,
                    { search = it },
                    singleLine = true,
                    label = { Text("搜索下载") },
                )
                Picker(folder, choices) { folder = choices[it] }
            }
            if (moving.isNotEmpty())
                FormDialog("移动下载", listOf("目录名称"), { moving = emptyList() }) { v ->
                    val edit = folders.edit()
                    moving.forEach { edit.putString(it.id, v[0]) }
                    edit.apply()
                    version++
                    moving = emptyList()
                    folder = "全部"
                }
            if (tasks.isNotEmpty())
                Row {
                    TextButton(
                        onClick = {
                            managing = !managing
                            selected.clear()
                        }
                    ) {
                        Text(if (managing) "完成管理" else "批量管理")
                    }
                    if (managing) {
                        val books =
                            tasks.map { it.book }.distinctBy { it.id }.filter { it.id in selected }
                        TextButton(enabled = books.isNotEmpty(), onClick = { moving = books }) {
                            Text("移动")
                        }
                        TextButton(enabled = books.isNotEmpty(), onClick = { deleting = books }) {
                            Text("删除选中")
                        }
                    }
                }
            if (tasks.isNotEmpty())
                Row {
                    TextButton(
                        onClick = {
                            tasks
                                .filter { it.state == "下载中" || it.state == "等待下载" }
                                .forEach { Downloads.pause(c, it) }
                        }
                    ) {
                        Text("暂停队列")
                    }
                    TextButton(
                        onClick = {
                            tasks
                                .filter { it.state == "已暂停" || it.state.startsWith("失败") }
                                .forEach { Downloads.resume(c, it) }
                        }
                    ) {
                        Text("继续队列")
                    }
                }
            if (tasks.isEmpty()) Text("暂无已下载的章节")
            LazyColumn {
                tasks
                    .filter {
                        it.book.title.contains(search, true) &&
                            (folder == "全部" || folders.getString(it.book.id, "默认") == folder)
                    }
                    .groupBy { it.book.id }
                    .values
                    .forEach { group ->
                        item {
                            Row {
                                if (managing)
                                    Checkbox(
                                        group.first().book.id in selected,
                                        { v ->
                                            val id = group.first().book.id
                                            if (v) selected += id else selected.remove(id)
                                        },
                                    )
                                Text(group.first().book.title, Modifier.weight(1f))
                                TextButton(onClick = { moving = listOf(group.first().book) }) {
                                    Text("移动")
                                }
                                TextButton(onClick = { deleting = listOf(group.first().book) }) {
                                    Text("删除下载")
                                }
                            }
                        }
                        item {
                            val progress =
                                c.getSharedPreferences("reading", 0)
                                    .getString("book:" + group.first().book.id, null)
                            val last = progress?.let { org.json.JSONObject(it) }
                            val match =
                                group.firstOrNull {
                                    it.state == "已完成" && it.chapter.order == last?.optLong("order")
                                }
                            if (match != null)
                                TextButton(onClick = { reading = match }) {
                                    Text(
                                        "继续阅读 · " +
                                            match.chapter.name +
                                            " · 第" +
                                            (last!!.optInt("page") + 1) +
                                            "页"
                                    )
                                }
                        }
                        items(group, key = { it.key }) { t ->
                            Row {
                                Text(
                                    t.chapter.name + " · " + t.state + " " + t.done + "/" + t.count,
                                    Modifier.weight(1f),
                                )
                                if (t.state == "已完成")
                                    TextButton(onClick = { reading = t }) { Text("阅读") }
                                if (
                                    t.state.startsWith("失败") ||
                                        t.state == "等待下载" ||
                                        t.state == "已暂停"
                                )
                                    TextButton(onClick = { Downloads.resume(c, t) }) { Text("重试") }
                            }
                        }
                    }
            }
        }
    }
    if (deleting.isNotEmpty())
        AlertDialog(
            onDismissRequest = { deleting = emptyList() },
            title = { Text("删除本机下载？") },
            text = { Text("共 " + deleting.size + " 部作品") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val remove = deleting
                        deleting = emptyList()
                        selected.clear()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                remove.forEach { Downloads.remove(c, it.id) }
                            }
                        }
                    }
                ) {
                    Text("删除")
                }
            },
            dismissButton = { TextButton(onClick = { deleting = emptyList() }) { Text("取消") } },
        )
}
