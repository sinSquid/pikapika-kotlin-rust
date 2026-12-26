package app.jasmine.nativeclient

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import kotlinx.coroutines.launch
import org.json.JSONObject

private class CommentLine(
    val id: Long, val user: String, val avatar: JSONObject?, val text: String,
    val spoiler: Boolean, val liked: Boolean?, val likes: Int?, val children: Int?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Discussion(
    gateway: ReaderGateway, album: Long, account: AccountSession?, toast: JasmineToastState,
    page: Int, pageSize: Int, totalPages: Int, onPage: (Int) -> Unit,
    onPageInfo: (Int, Int) -> Unit, onPostingChanged: (Boolean) -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState, tabsIndex: Int, overview: LazyListScope.() -> Unit,
) {

    val pageRows = remember(gateway, album) { androidx.compose.runtime.mutableStateMapOf<Int, List<CommentLine>>() }
    val rows = pageRows[page].orEmpty()
    var attempt by remember(album) { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf<CommentLine?>(null) }
    var replyThread by remember { mutableStateOf<Long?>(null) }
    var reopenThread by remember { mutableStateOf<Long?>(null) }
    var replyPage by remember { mutableIntStateOf(1) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focusReply by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun sendComment() {
        if (account == null) return
        if (sending) return
        sending = true
        onPostingChanged(true)
        scope.launch {
            try {
                val target = reply
                val sourcePage = if (target == null) 1 else replyPage
                gateway.publishComment(album, draft, target?.id, sourcePage)
                draft = ""
                reopenThread = if (target != null) replyThread else null
                reply = null
                onPage(sourcePage)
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
            val version = gateway.commentVersion(album, page)
            suspend fun display(data: JSONObject) {
                val (number, parsed) = withContext(Dispatchers.Default) {
                    val parsed = parseComments(data)
                    parsed.size to parsed
                }
                if (gateway.commentVersion(album, page) != version) return
                pageRows[page] = parsed
                pageRows.keys.filter { kotlin.math.abs(it - page) > 1 }.forEach { pageRows.remove(it) }
                val total = data.optString("total").toIntOrNull()?.takeIf { it >= 0 }
                val observedPageSize = if (page == 1 && number > 0) number else pageSize
                val lastPage = data.optInt("pages").takeIf { it > 0 } ?: total?.let { pageCountFor(it, observedPageSize) }
                    ?: (page + if (number == observedPageSize) 1 else 0)
                onPageInfo(observedPageSize, lastPage)
                if (page > lastPage) onPage(lastPage)
            }
            display(gateway.comments(album, page))
            loading = false
            gateway.refreshedComments(album, page)?.let { display(it) }
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    var expanded by rememberSaveable(album, page) { mutableStateOf(longArrayOf()) }
    LaunchedEffect(reopenThread, page, rows) {
        val id = reopenThread ?: return@LaunchedEffect
        if (rows.any { it.id == id }) {
            if (id !in expanded) expanded += id
            reopenThread = null
        }
    }
    val threads = rows.filter { it.id in expanded }.associate { parent ->
        parent.id to androidx.compose.runtime.key(parent.id) {
            rememberReplies(gateway, album, parent.id, attempt)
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
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.ime.exclude(
                WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout))),
            contentPadding = PaddingValues(start = jasmineGutter, end = jasmineGutter, bottom = footerHeight + 14.dp, top = 8.dp),
        ) {
            overview()
            item(key = "comment-input") {
                if (account != null) {
                    Spacer(Modifier.height(5.dp))
                    val editorRegion = remember { BringIntoViewRequester() }
                    val imeHeight = WindowInsets.ime.getBottom(LocalDensity.current)
                    LaunchedEffect(focused, imeHeight) {
                        if (focused && imeHeight > 0) editorRegion.bringIntoView()
                    }
                    Column(Modifier.bringIntoViewRequester(editorRegion)) {
                        val colors = MaterialTheme.colorScheme
                        reply?.let { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("回复 @${item.user}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                ShelfIconButton(JasmineGlyph.Close, "取消回复", !sending) { reply = null }
                            }
                        }
                        BasicTextField(draft, { draft = it.take(3000) },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }
                                .semantics { contentDescription = "评论内容" }, enabled = !sending, maxLines = 3,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            decorationBox = { field ->
                                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp)
                                    .background(colors.surfaceContainerLow, MaterialTheme.shapes.small)
                                    .border(1.dp, colors.outlineVariant.copy(alpha = if (focused) 0.85f else 0.55f), MaterialTheme.shapes.small)
                                    .padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
                                    if (draft.isEmpty()) Text("评论内容", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                    field()
                                }
                            })
                        SettingsGlassButton("提交评论", sending, "正在提交评论", !sending && draft.isNotBlank(),
                            Modifier.width(112.dp), onClick = ::sendComment)
                        LaunchedEffect(focusReply) {
                            if (focusReply) {
                                focus.requestFocus()
                                keyboard?.show()
                                focusReply = false
                            }
                        }
                    }
                }
            }
            if (failed && pageRows.containsKey(page)) item {
                JasmineRetryIcon("评论刷新失败，点击重试") { attempt++ }
            }
            when {
                loading && !pageRows.containsKey(page) -> item {
                    Spacer(Modifier.height(5.dp))
                    DiscussionSkeleton()
                }
                failed && !pageRows.containsKey(page) -> item {
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        JasmineRetryIcon("评论列表加载失败，点击重试") { attempt++ }
                    }
                }
                rows.isEmpty() -> item { Box(Modifier.fillMaxWidth().padding(top = 29.dp, bottom = 24.dp), contentAlignment = Alignment.Center) {
                    Text("暂无评论", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
                else -> {
                    rows.forEach { parent ->
                        val thread = threads[parent.id]
                        val respond: (CommentLine) -> Unit = { target ->
                            reply = target
                            replyThread = parent.id
                            replyPage = page
                            scope.launch { listState.scrollToItem(tabsIndex + 1); focusReply = true }
                        }
                        item(key = "comment:${parent.id}") {
                            Spacer(Modifier.height(5.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            CommentItem(parent, gateway, album, page, account != null, sending, toast, { attempt++ }, respond)
                            if (thread != null || (parent.children ?: 0) > 0) {
                                TextButton(onClick = {
                                    expanded = if (thread == null) expanded + parent.id
                                        else expanded.filterNot { it == parent.id }.toLongArray()
                                }) { Text(if (thread != null) "收起回复" else "查看 ${parent.children} 条回复") }
                            }
                        }
                        if (thread != null) {
                            items(thread.rows, key = { "reply:${parent.id}:${it.id}" }) { child ->
                                Column(Modifier.padding(start = 12.dp)) {
                                    CommentItem(child, gateway, album, page, account != null, sending, toast,
                                        { thread.retry++ }, respond)
                                }
                            }
                            item(key = "replies:${parent.id}") { ReplyNavigation(thread) }
                        }
                    }
                }
            }
        }
    }
}

internal fun validateCommentList(data: JSONObject) {
    val list = data.getJSONArray("list")
    val ids = mutableSetOf<Long>()
    for (index in 0 until list.length()) {
        val row = list.getJSONObject(index)
        val id = row.optString("CID").toLongOrNull()
        if (id == null || !ids.add(id) || row.opt("content") !is String) throw JSONException("Invalid comment")
    }
}

private fun parseComments(data: JSONObject): List<CommentLine> {
    val list = data.getJSONArray("list")
    return List(list.length()) { index ->
        val row = list.getJSONObject(index)
        val avatar = row.optJSONObject("avatar")?.takeIf {
            it.optString("fileServer").isNotBlank() && it.optString("path").isNotBlank()
        }
        CommentLine(row.getLong("CID"), (row.opt("nickname") as? String).orEmpty(), avatar,
            Html.fromHtml(row.getString("content"), Html.FROM_HTML_MODE_LEGACY).toString().trim(),
            row.optString("spoiler") == "2" || row.optBoolean("is_spoiler"),
            row.opt("liked") as? Boolean, row.optInt("likes", -1).takeIf { it >= 0 },
            row.optInt("children", -1).takeIf { it >= 0 })
    }
}

private class Replies {
    var page by mutableIntStateOf(1)
    var pages by mutableIntStateOf(1)
    var rows by mutableStateOf(emptyList<CommentLine>())
    var retry by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
    var failed by mutableStateOf(false)

    fun select(number: Int) {
        rows = emptyList()
        page = number
    }
}

@Composable
private fun rememberReplies(gateway: ReaderGateway, album: Long, parent: Long, revision: Int): Replies {
    val state = remember(gateway, album, parent) { Replies() }
    val page = state.page
    LaunchedEffect(state, page, revision, state.retry) {
        state.loading = true
        state.failed = false
        try {
            val data = gateway.commentReplies(album, parent, page)
            val parsed = withContext(Dispatchers.Default) { parseComments(data) }
            state.pages = data.optInt("pages", 1).coerceAtLeast(1)
            if (page > state.pages) state.select(state.pages) else state.rows = parsed
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state.failed = true
        } finally {
            state.loading = false
        }
    }
    return state
}

@Composable
private fun ReplyNavigation(state: Replies) {
    when {
        state.loading -> JasmineLoadingDots("正在加载回复")
        state.failed -> JasmineRetryIcon("回复加载失败，点击重试") { state.retry++ }
        state.pages > 1 -> Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = state.page > 1, onClick = { state.select(state.page - 1) }) { Text("上一页") }
            Text("${state.page} / ${state.pages}")
            TextButton(enabled = state.page < state.pages, onClick = { state.select(state.page + 1) }) { Text("下一页") }
        }
    }
}

@Composable
private fun CommentItem(
    comment: CommentLine, gateway: ReaderGateway, album: Long, page: Int, signedIn: Boolean,
    sending: Boolean, toast: JasmineToastState, refresh: () -> Unit, onReply: (CommentLine) -> Unit,
) {
    var visible by rememberSaveable(comment.id, comment.spoiler) { mutableStateOf(!comment.spoiler) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var uncertain by remember(comment) { mutableStateOf(false) }
    var liked by remember(comment) { mutableStateOf(comment.liked) }
    var count by remember(comment) { mutableStateOf(comment.likes) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val avatar by produceState<Bitmap?>(null, gateway, comment.avatar?.optString("path")) {
                value = try { comment.avatar?.let { gateway.avatar(it) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center) {
                if (avatar != null) Image(requireNotNull(avatar).asImageBitmap(), null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else JasmineIcon(JasmineGlyph.Account, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(comment.user, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (signedIn && liked != null) TextButton(enabled = !busy && !sending,
                modifier = Modifier.semantics {
                    contentDescription = if (uncertain) "刷新评论点赞状态" else if (liked == true) "取消评论点赞" else "点赞评论"
                }, onClick = {
                if (busy) return@TextButton
                if (uncertain) {
                    refresh()
                    return@TextButton
                }
                busy = true
                scope.launch {
                    try {
                        val updated = gateway.likeComment(album, comment.id, page)
                        if (updated != liked) count = count?.let { (it + if (updated) 1 else -1).coerceAtLeast(0) }
                        liked = updated
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        uncertain = true
                        toast.show("评论点赞结果未确认，正在刷新", ToastTone.Failure)
                        refresh()
                    } finally {
                        busy = false
                    }
                }
            }) {
                if (uncertain) Text("刷新") else {
                    JasmineIcon(if (liked == true) JasmineGlyph.FavoriteFilled else JasmineGlyph.Favorite,
                        Modifier.size(18.dp), if (liked == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    count?.let { Text(" $it") }
                }
            }
            if (signedIn) TextButton(enabled = !sending, onClick = { onReply(comment) }) { Text("回复") }
        }
        if (visible) Text(comment.text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        else TextButton(onClick = { visible = true }) { Text("显示剧透") }
    }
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
