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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun ShelfActions(info: Details) {
    val prefs = LocalContext.current.getSharedPreferences("library", 0)
    val id = info.book.id
    val folders = prefs.getStringSet("folders", emptySet()).orEmpty().toList().sorted()
    val saved = preference(prefs, "local:$id", "")
    val sub = preference(prefs, "sub:$id", "")
    fun entry(folder: String = "") =
        JSONObject()
            .put("id", id)
            .put("title", info.book.title)
            .put("author", info.book.author)
            .put("folder", folder)
            .put("updated", info.updated)
            .toString()
    var editing by remember { mutableStateOf(false) }
    Column {
        Row {
            Picker(
                if (saved == "") "加入本地收藏" else "移动或移除",
                listOf("默认收藏夹") + folders + listOf("新建收藏夹", "移除"),
            ) {
                when (it) {
                    folders.size + 1 -> editing = true
                    folders.size + 2 -> prefs.edit().remove("local:$id").apply()
                    else ->
                        prefs
                            .edit()
                            .putString("local:$id", entry(if (it == 0) "" else folders[it - 1]))
                            .apply()
                }
            }
            TextButton(
                onClick = {
                    if (sub.isEmpty()) prefs.edit().putString("sub:$id", entry()).apply()
                    else prefs.edit().remove("sub:$id").apply()
                }
            ) {
                Text(if (sub.isEmpty()) "订阅更新" else "取消订阅")
            }
        }
        if (info.tags.isNotEmpty())
            Picker("收藏标签", info.tags) { i ->
                val tags = prefs.getStringSet("tags", emptySet()).orEmpty() + info.tags[i]
                prefs.edit().putStringSet("tags", tags).apply()
            }
    }
    if (editing)
        FormDialog("新建收藏夹", listOf("名称"), { editing = false }) { v ->
            val name = v[0].trim()
            val all = prefs.getStringSet("folders", emptySet()).orEmpty() + name
            prefs.edit().putStringSet("folders", all).putString("local:$id", entry(name)).apply()
            editing = false
        }
}

@Composable
internal fun LocalShelf(
    api: Library,
    openBook: (Book) -> Unit,
    search: (String) -> Unit,
    exit: () -> Unit,
) {
    BackHandler(onBack = exit)
    val p = LocalContext.current.getSharedPreferences("library", 0)
    var rev by remember { mutableIntStateOf(0) }
    var section by remember { mutableStateOf("本地收藏") }
    var folder by remember { mutableStateOf("全部") }
    var edit by remember { mutableStateOf(false) }
    var deleteFolder by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(p) {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> rev++ }
        p.registerOnSharedPreferenceChangeListener(l)
        onDispose { p.unregisterOnSharedPreferenceChangeListener(l) }
    }
    val items =
        remember(rev, section, folder) {
            p.all
                .filterKeys { it.startsWith(if (section == "订阅") "sub:" else "local:") }
                .values
                .map { JSONObject(it as String) }
                .filter { section == "订阅" || folder == "全部" || it.optString("folder") == folder }
                .sortedBy { it.optString("title") }
        }
    val folders =
        remember(rev) {
            listOf("全部", "") + p.getStringSet("folders", emptySet()).orEmpty().sorted()
        }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        TextButton(onClick = exit) { Text("返回") }
        Row {
            listOf("本地收藏", "标签", "订阅").forEach {
                TextButton(
                    onClick = {
                        section = it
                        message = ""
                    }
                ) {
                    Text(it)
                }
            }
        }
        if (section == "本地收藏")
            Row {
                Picker(
                    if (folder == "") "默认收藏夹" else folder,
                    folders.map { it.ifEmpty { "默认收藏夹" } },
                ) {
                    folder = folders[it]
                }
                if (folder !in listOf("全部", "")) {
                    TextButton(onClick = { edit = true }) { Text("重命名") }
                    TextButton(onClick = { deleteFolder = true }) { Text("删除目录") }
                }
            }
        if (section == "订阅")
            TextButton(
                enabled = !refreshing,
                onClick = {
                    refreshing = true
                    scope.launch {
                        try {
                            var count = 0
                            for (item in items) {
                                val id = item.getString("id")
                                val latest = api.details(id)
                                if (latest.updated != item.optString("updated")) {
                                    p.edit()
                                        .putString(
                                            "sub:$id",
                                            item
                                                .put("updated", latest.updated)
                                                .put("changed", true)
                                                .toString(),
                                        )
                                        .apply()
                                    count++
                                }
                            }
                            message = "$count 部作品有更新"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = e.message.orEmpty()
                        } finally {
                            refreshing = false
                        }
                    }
                },
            ) {
                Text("检查更新")
            }
        Text(message)
        LazyColumn {
            if (section == "标签")
                items(p.getStringSet("tags", emptySet()).orEmpty().sorted()) { tag ->
                    Row {
                        TextButton(onClick = { search(tag) }) { Text(tag) }
                        TextButton(
                            onClick = {
                                p.edit()
                                    .putStringSet(
                                        "tags",
                                        p.getStringSet("tags", emptySet()).orEmpty() - tag,
                                    )
                                    .apply()
                            }
                        ) {
                            Text("移除")
                        }
                    }
                }
            else
                items(items) { item ->
                    val id = item.getString("id")
                    Row {
                        TextButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (item.optBoolean("changed"))
                                    p.edit()
                                        .putString("sub:$id", item.put("changed", false).toString())
                                        .apply()
                                openBook(
                                    Book(
                                        id,
                                        item.getString("title"),
                                        item.optString("author"),
                                        null,
                                    )
                                )
                            },
                        ) {
                            Text(
                                (if (item.optBoolean("changed")) "有更新 · " else "") +
                                    item.getString("title")
                            )
                        }
                        TextButton(
                            onClick = {
                                p.edit()
                                    .remove((if (section == "订阅") "sub:" else "local:") + id)
                                    .apply()
                            }
                        ) {
                            Text("移除")
                        }
                    }
                }
        }
    }
    if (deleteFolder)
        AlertDialog(
            onDismissRequest = { deleteFolder = false },
            text = { Text("删除目录并将作品移入默认收藏夹？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val edit =
                            p.edit()
                                .putStringSet(
                                    "folders",
                                    p.getStringSet("folders", emptySet()).orEmpty() - folder,
                                )
                        p.all
                            .filterKeys { it.startsWith("local:") }
                            .forEach { (k, v) ->
                                val o = JSONObject(v as String)
                                if (o.optString("folder") == folder)
                                    edit.putString(k, o.put("folder", "").toString())
                            }
                        edit.apply()
                        folder = "全部"
                        deleteFolder = false
                    }
                ) {
                    Text("删除")
                }
            },
            dismissButton = { TextButton(onClick = { deleteFolder = false }) { Text("取消") } },
        )
    if (edit)
        FormDialog("重命名收藏夹", listOf("新名称"), { edit = false }) { v ->
            val name = v[0].trim()
            val all = p.getStringSet("folders", emptySet()).orEmpty()
            require(name !in all && name != "全部") { "名称已使用" }
            val change = p.edit().putStringSet("folders", all - folder + name)
            p.all
                .filterKeys { it.startsWith("local:") }
                .forEach { (k, raw) ->
                    val item = JSONObject(raw as String)
                    if (item.optString("folder") == folder)
                        change.putString(k, item.put("folder", name).toString())
                }
            change.apply()
            folder = name
            edit = false
        }
}
