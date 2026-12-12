package app.pikapika.nativeclient

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
internal fun ColumnScope.History(store: SharedPreferences, open: (JSONObject) -> Unit) {
    var rev by remember { mutableIntStateOf(0) }
    var manage by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var remove by remember { mutableStateOf(emptyList<String>()) }
    DisposableEffect(store) {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> rev++ }
        store.registerOnSharedPreferenceChangeListener(l)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(l) }
    }
    val rows =
        remember(rev) {
            store.all
                .filterKeys { it.startsWith("book:") }
                .values
                .map { JSONObject(it as String) }
                .sortedWith(
                    compareByDescending<JSONObject> {
                            store.getBoolean("pin:" + it.getString("id"), false)
                        }
                        .thenByDescending { it.getLong("time") }
                )
        }
    Row {
        Text("阅读历史", Modifier.weight(1f).padding(8.dp))
        TextButton(
            onClick = {
                manage = !manage
                selected.clear()
            }
        ) {
            Text(if (manage) "完成" else "管理")
        }
    }
    if (manage)
        Row {
            TextButton(enabled = selected.isNotEmpty(), onClick = { remove = selected.toList() }) {
                Text("删除选中")
            }
            TextButton(
                enabled = rows.isNotEmpty(),
                onClick = { remove = rows.map { it.getString("id") } },
            ) {
                Text("清空历史")
            }
        }
    LazyColumn(Modifier.weight(1f, fill = false)) {
        items(rows) { h ->
            val id = h.getString("id")
            Row {
                if (manage)
                    Checkbox(id in selected, { if (it) selected += id else selected.remove(id) })
                TextButton(onClick = { open(h) }, modifier = Modifier.weight(1f)) {
                    Text(
                        h.getString("title") +
                            " · " +
                            h.getString("name") +
                            " · 第" +
                            (h.getInt("page") + 1) +
                            "页"
                    )
                }
                if (manage)
                    TextButton(
                        onClick = {
                            store
                                .edit()
                                .putBoolean("pin:$id", !store.getBoolean("pin:$id", false))
                                .apply()
                        }
                    ) {
                        Text(if (store.getBoolean("pin:$id", false)) "取消置顶" else "置顶")
                    }
            }
        }
    }
    if (remove.isNotEmpty())
        AlertDialog(
            onDismissRequest = { remove = emptyList() },
            text = { Text("删除 " + remove.size + " 条历史记录？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val edit = store.edit()
                        remove.forEach { edit.remove("book:$it").remove("pin:$it") }
                        edit.apply()
                        remove = emptyList()
                        selected.clear()
                    }
                ) {
                    Text("删除")
                }
            },
            dismissButton = { TextButton(onClick = { remove = emptyList() }) { Text("取消") } },
        )
}
