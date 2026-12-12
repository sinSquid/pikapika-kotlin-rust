package app.jasmine.nativeclient

import android.text.Html
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class CommentLine(val id: Long?, val user: String, val username: String, val avatar: String, val text: String, val depth: Int, val spoiler: Boolean)

@Composable
internal fun Discussion(
    gateway: ReaderGateway, album: Long, account: AccountSession?, toast: JasmineToastState,
    page: Int, pageSize: Int, totalPages: Int, onPage: (Int) -> Unit,
    onPageInfo: (Int, Int) -> Unit, onPostingChanged: (Boolean) -> Unit,
    tabsIndex: Int, overview: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    var rows by remember(album) { mutableStateOf<List<CommentLine>>(emptyList()) }
    var attempt by remember(album) { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf<CommentLine?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun sendComment() {
        if (account == null) return
        if (sending) return
        sending = true
        onPostingChanged(true)
        scope.launch {
            try {
                gateway.publishComment(album, draft, reply?.id)
                draft = ""
                reply = null
                rows = emptyList()
                onPage(1)
                attempt++
                toast.show("已提交评论", ToastTone.Success)
            } catch (canceled: CancellationException) { throw canceled }
            catch (_: Exception) { toast.show("提交失败，请检查网络或重新登录。", ToastTone.Failure) }
            finally {
                sending = false
                onPostingChanged(false)
            }
        }
    }
    LaunchedEffect(gateway, album, page, attempt) {
        loading = true
        failed = false
        try {
            val data = gateway.comments(album, page)
            val list = data.optJSONArray("list")
            val number = list?.length() ?: 0
            rows = buildList {
                for (index in 0 until number) list?.optJSONObject(index)?.let { addComments(it, this, 0) }
            }
            val total = data.optString("total").toIntOrNull()?.takeIf { it >= 0 }
            val observedPageSize = if (page == 1 && number > 0) number else pageSize
            val lastPage = total?.let { pageCountFor(it, observedPageSize) }
                ?: (page + if (number == observedPageSize) 1 else 0)
            onPageInfo(observedPageSize, lastPage)
            if (page > lastPage) onPage(lastPage)
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    val threads = remember(rows) {
        buildList<List<CommentLine>> {
            var start = 0
            for (index in 1 until rows.size) {
                if (rows[index].depth == 0) {
                    add(rows.subList(start, index))
                    start = index
                }
            }
            if (rows.isNotEmpty()) add(rows.subList(start, rows.size))
        }
    }
    DetailPagedLayout(pagination = {
        DetailPagination(page, maxOf(page, totalPages), enabled = !loading && !sending, onPage = { target ->
            onPage(target)
            if (listState.firstVisibleItemIndex > tabsIndex) {
                scope.launch { listState.scrollToItem(tabsIndex) }
            }
        })
    }) { footerHeight ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = jasmineGutter, end = jasmineGutter, bottom = footerHeight + 14.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            overview()
            item(key = "comment-input") {
                if (account != null) {
                    Column {
                        reply?.let { item -> TextButton(onClick = { reply = null }) { Text("回复 ${item.user} · 取消") } }
                        OutlinedTextField(draft, { draft = it.take(3000) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("评论内容") }, minLines = 1, maxLines = 3, enabled = !sending)
                        Button(enabled = !sending && draft.isNotBlank(), onClick = ::sendComment) {
                            JasmineActionLabel("提交评论", sending, "正在提交评论")
                        }
                    }
                }
            }
            when {
                loading -> item { DiscussionSkeleton() }
                failed -> item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        JasmineRetryIcon("评论列表加载失败，点击重试") { attempt++ }
                    }
                }
                threads.isEmpty() -> item { Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    Text("暂无评论", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
                else -> {
                    items(threads) { thread ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        var expanded by remember(thread) { mutableStateOf(false) }
                        for (comment in if (expanded) thread else thread.take(1)) {
                            var visible by remember(comment) { mutableStateOf(!comment.spoiler) }
                            Column(Modifier.padding(start = (comment.depth.coerceAtMost(2) * 12).dp, top = 8.dp, bottom = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val avatar by produceState<Bitmap?>(null, gateway, comment.avatar) {
                                        if (comment.avatar.isNotBlank()) {
                                            value = try { gateway.avatar(comment.avatar) }
                                            catch (canceled: CancellationException) { throw canceled }
                                            catch (_: Exception) { null }
                                        }
                                    }
                                    Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                                        contentAlignment = Alignment.Center) {
                                        if (avatar != null) Image(requireNotNull(avatar).asImageBitmap(), null,
                                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        else JasmineIcon(JasmineGlyph.Account, Modifier.size(16.dp),
                                            MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (comment.user.isNotBlank()) Text(comment.user, style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (visible) Text(comment.text, modifier = Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) else TextButton(onClick = { visible = true }) { Text("显示剧透") }
                                if (account != null && comment.id != null) {
                                    TextButton(enabled = !sending, onClick = {
                                        reply = comment
                                        scope.launch { listState.scrollToItem(tabsIndex + 1) }
                                    }) { Text("回复") }
                                }
                            }
                        }
                        if (thread.size > 1) TextButton(onClick = { expanded = !expanded }) {
                            Text(if (expanded) "收起回复" else "查看 ${thread.size - 1} 条回复")
                        }
                    }
                }
            }
        }
    }
}

private fun addComments(item: JSONObject, rows: MutableList<CommentLine>, depth: Int) {
    if (depth > 5) return
    val rawText = item.optString("content", "")
    rows += CommentLine(item.optString("CID").toLongOrNull(), item.optString("nickname").ifBlank { item.optString("username") }, item.optString("username"), item.optString("photo"),
        Html.fromHtml(rawText, Html.FROM_HTML_MODE_LEGACY).toString().trim(), depth,
        item.optString("spoiler") == "2" || item.optBoolean("is_spoiler"))
    val replies = item.optJSONArray("replys") ?: return
    for (index in 0 until replies.length()) replies.optJSONObject(index)?.let { addComments(it, rows, depth + 1) }
}


@Composable
private fun DiscussionSkeleton() {
    JasmineLoadingSurface("正在加载评论", Modifier.fillMaxWidth().height(204.dp)) { brush ->
        for (row in 0 until 3) {
            val y = row * 68.dp.toPx() + 8.dp.toPx()
            drawCircle(brush, radius = 16.dp.toPx(), center = Offset(16.dp.toPx(), y + 16.dp.toPx()))
            drawRoundRect(brush, Offset(40.dp.toPx(), y + 10.dp.toPx()), Size(size.width * 0.24f, 10.dp.toPx()), CornerRadius(4.dp.toPx()))
            drawRoundRect(brush, Offset(0f, y + 40.dp.toPx()), Size(size.width * (0.76f - row * 0.08f), 10.dp.toPx()), CornerRadius(4.dp.toPx()))
        }
    }
}
