package app.jasmine.nativeclient

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun PikaDiscover(
    gateway: ReaderGateway,
    close: () -> Unit,
    related: Long? = null,
    open: (Long) -> Unit,
) {
    val context = LocalContext.current
    var section by remember { mutableStateOf(if (related == null) "random" else "recommendations") }
    val scope = rememberCoroutineScope()
    var thread by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var game by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableIntStateOf(1) }


    var retry by remember { mutableIntStateOf(0) }
    val requestKey = listOf(section, game, thread, reply, page, retry, related)
    var value by remember(gateway, requestKey) { mutableStateOf<Any?>(null) }
    var error by remember(gateway, requestKey) { mutableStateOf("") }
    LaunchedEffect(gateway, requestKey) {
        try {
            val action =
                JSONObject()
                    .put("op", if (thread) "comments" else if (game == null) section else "game")
                    .put("page", page)
            if (game != null) action.put("id", game)
            else if (related != null) action.put("id", related)
            if (thread)
                action
                    .put("kind", if (reply == null) "game" else "comment")
                    .put("id", reply ?: game)
            val result = gateway.pica(action)
            if (section == "random" || section == "recommendations" || section == "collections") {
                val groups = result as JSONArray
                fun checkBooks(books: JSONArray) {
                    for (i in 0 until books.length()) books.getJSONObject(i).getLong("id")
                }
                if (section == "collections") {
                    for (i in 0 until groups.length()) checkBooks(groups.getJSONObject(i).getJSONArray("items"))
                } else checkBooks(groups)
            } else {
                val data = result as JSONObject
                if (thread || game == null) {
                    val items = data.getJSONArray("docs")
                    for (i in 0 until items.length()) items.getJSONObject(i).getString("_id")
                }
            }
            value = result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message.orEmpty().ifBlank { "加载失败" }
        }
    }
    val discovering = related == null
    JasmineModal(
        onDismissRequest = close,
        layout =
            ModalLayout(
                height = if (discovering) ModalSize.Fixed(580.dp) else ModalSize.Content,
                maxHeight = if (discovering) null else ModalLayout().maxHeight,
                contentPadding = PaddingValues(20.dp),
            ),
        scrollBody = true,
        contentSpacing = 8.dp,
        header = {
            if (discovering) {
                Row {
                    listOf("random" to "随机", "collections" to "合集", "games" to "游戏").forEach {
                        (key, label) ->
                        TextButton(
                            onClick = {
                                section = key
                                thread = false
                                reply = null
                                game = null
                                page = 1
                                retry++
                            }
                        ) {
                            Text(label)
                        }
                    }
                }
            } else JasmineDialogTitle("相关推荐")
        },
        footer =
            if (discovering) null
            else
                { dismiss ->
                    Row(horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = dismiss) { Text("关闭") }
                    }
                },
    ) {
        if (error.isNotEmpty()) TextButton(onClick = { retry++ }) { Text("$error · 重试") }
        if (value == null && error.isEmpty()) Text("正在加载")
        when (val data = value) {
            is JSONArray -> {
                @Composable
                fun books(list: JSONArray) {
                    for (i in 0 until list.length()) {
                        val item = list.getJSONObject(i)
                        TextButton(onClick = { open(item.getLong("id")) }) {
                            Text(item.optString("title"))
                        }
                    }
                }
                if (section == "collections")
                    for (i in 0 until data.length()) {
                        val group = data.getJSONObject(i)
                        Text(group.optString("title"))
                        books(group.getJSONArray("items"))
                    }
                else books(data)
            }
            is JSONObject ->
                if (thread) {
                    val rows = data.optJSONArray("docs") ?: JSONArray()
                    for (i in 0 until rows.length()) {
                        val comment = rows.getJSONObject(i)
                        Text(comment.optJSONObject("_user")?.optString("name").orEmpty())
                        Text(comment.optString("content"))
                        TextButton(
                            onClick = {
                                reply = comment.getString("_id")
                                page = 1
                            }
                        ) {
                            Text("回复")
                        }
                    }
                    Row {
                        TextButton(enabled = page > 1, onClick = { page-- }) { Text("上一页") }
                        TextButton(enabled = page < data.optInt("pages", 1), onClick = { page++ }) {
                            Text("下一页")
                        }
                    }
                    OutlinedTextField(draft, { draft = it }, label = { Text("评论内容") })
                    TextButton(
                        enabled = !sending && draft.isNotBlank(),
                        onClick = {
                            sending = true
                            scope.launch {
                                try {
                                    gateway.pica(
                                        JSONObject()
                                            .put("op", "post")
                                            .put("kind", if (reply == null) "game" else "comment")
                                            .put("id", reply ?: game)
                                            .put("content", draft.trim())
                                    )
                                    draft = ""
                                    retry++
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.message.orEmpty().ifBlank { "发送失败" }
                                } finally {
                                    sending = false
                                }
                            }
                        },
                    ) {
                        Text("发表")
                    }
                    TextButton(
                        onClick = {
                            if (reply != null) reply = null else thread = false
                            page = 1
                        }
                    ) {
                        Text("返回")
                    }
                } else if (game == null) {
                    val docs = data.optJSONArray("docs") ?: JSONArray()
                    for (i in 0 until docs.length()) {
                        val item = docs.getJSONObject(i)
                        TextButton(onClick = { game = item.getString("_id") }) {
                            Text(item.optString("title"))
                        }
                    }
                    Row {
                        TextButton(enabled = page > 1, onClick = { page-- }) { Text("上一页") }
                        TextButton(enabled = page < data.optInt("pages", 1), onClick = { page++ }) {
                            Text("下一页")
                        }
                    }
                } else {
                    Text(data.optString("title"))
                    Text(data.optString("description"))
                    val links = data.optJSONArray("androidLinks") ?: JSONArray()
                    for (i in 0 until links.length()) {
                        val uri = Uri.parse(links.optString(i))
                        if (uri.scheme == "https" || uri.scheme == "http")
                            TextButton(
                                onClick = {
                                    runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                        }
                                        .onFailure { error = "无法打开下载链接" }
                                }
                            ) {
                                Text("下载地址 " + (i + 1))
                            }
                    }
                    TextButton(
                        onClick = {
                            thread = true
                            page = 1
                        }
                    ) {
                        Text("游戏评论")
                    }
                    TextButton(onClick = { game = null }) { Text("返回游戏列表") }
                }
        }
    }
}
