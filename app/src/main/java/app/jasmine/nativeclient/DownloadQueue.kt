package app.jasmine.nativeclient

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DownloadQueue(entries: List<DownloadEntry>, close: () -> Unit,
    pause: suspend (List<DownloadKey>) -> Unit, resume: suspend (List<DownloadKey>) -> Unit,
    cancel: suspend (List<DownloadKey>) -> Unit) {
    var filter by remember { mutableStateOf("全部") }
    var removing by remember { mutableStateOf<List<DownloadEntry>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var collapsed by remember { mutableStateOf(emptySet<Pair<Long, Long>>()) }
    val toast = remember { JasmineToastState() }
    fun act(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() }
            catch(e: CancellationException) { throw e }
            catch(_: Exception) { toast.show("队列操作失败，请重试", ToastTone.Failure) }
            finally { busy = false }
        }
    }
    val tasks = entries.filter { it.state != "ready" }
    val active = tasks.filter { it.state == "queued" || it.state == "running" }
    val paused = tasks.filter { it.state == "paused" }
    val colors = MaterialTheme.colorScheme
    val palette = LocalActionIconColors.current
    val status = LocalJasmineColors.current.status
    val pauseColor = status.paused
    val retryColor = status.retry
    val pauseAll = active.isNotEmpty()
    JasmineModal(onDismissRequest = close,
        layout = ModalLayout(width = ModalSize.Fraction(.85f), height = ModalSize.Fixed(580.dp), maxHeight = null,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)),
        dismissEnabled = !busy,
        dismissLabel = "关闭下载队列",
        header = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ShelfSelect("下载状态", JasmineGlyph.Download, listOf("全部", "进行中", "已暂停", "失败"),
                    filter, enabled = !busy, compact = true) { filter = it; listState.requestScrollToItem(0) }
                Spacer(Modifier.weight(1f))
                val count = if (pauseAll) active.size else paused.size
                TextButton(enabled = !busy && count > 0, onClick = {
                    act { if (pauseAll) pause(active.map { it.key }) else resume(paused.map { it.key }) }
                }) {
                    JasmineIcon(if (pauseAll) JasmineGlyph.Pause else JasmineGlyph.Play, Modifier.size(16.dp),
                        if (!busy && count > 0) (if (pauseAll) pauseColor else palette.read) else colors.onSurface.copy(alpha = .38f))
                    Spacer(Modifier.width(4.dp))
                    Text(if (pauseAll) "全部暂停 · $count" else "全部继续 · $count", style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        overlay = { JasmineToastHost(toast, abovePanel = true) },
    ) {
        val visible = tasks.filter { when (filter) {
            "进行中" -> it.state == "queued" || it.state == "running"
            "已暂停" -> it.state == "paused"
            "失败" -> it.state in setOf("failed", "account", "damaged")
            else -> true
        } }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (visible.isEmpty()) item {
                    Text(if (tasks.isEmpty()) "暂无待处理任务" else "没有符合条件的任务",
                        Modifier.padding(vertical = 16.dp), color = colors.onSurfaceVariant)
                }
                for ((index, group) in visible.groupBy { it.key.account to it.key.album }.entries.withIndex()) {
                    val (book, chapters) = group
                    val expanded = book !in collapsed
                    if (index > 0) item(key = "divider:${book.first}:${book.second}") {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = colors.outlineVariant)
                    }
                    item(key = "book:${book.first}:${book.second}") {
                        val title = chapters.first().albumTitle
                        val running = chapters.filter { it.state == "queued" || it.state == "running" }
                        val waiting = chapters.filter { it.state == "paused" }
                        val failed = chapters.filter { it.state in setOf("failed", "account", "damaged") }
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).heightIn(min = 48.dp)
                                .clickable(interactionSource = null, indication = null, role = Role.Button,
                                    onClickLabel = if (expanded) "收起章节" else "展开章节") {
                                    collapsed = if (expanded) collapsed + book else collapsed - book
                                }.semantics { stateDescription = if (expanded) "已展开" else "已折叠" },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                JasmineIcon(JasmineGlyph.Next, Modifier.size(16.dp).rotate(if (expanded) 90f else 0f),
                                    color = colors.onSurfaceVariant)
                                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (running.isNotEmpty()) ShelfIconButton(JasmineGlyph.Pause, "暂停 $title 的 ${running.size} 个可见任务", !busy, pauseColor) {
                                act { pause(running.map { it.key }) }
                            }
                            if (waiting.isNotEmpty()) ShelfIconButton(JasmineGlyph.Play, "继续 $title 的 ${waiting.size} 个可见任务", !busy, palette.read) {
                                act { resume(waiting.map { it.key }) }
                            }
                            if (failed.isNotEmpty()) ShelfIconButton(JasmineGlyph.Refresh, "重试 $title 的 ${failed.size} 个可见失败任务", !busy, retryColor) {
                                act { resume(failed.map { it.key }) }
                            }
                            ShelfIconButton(JasmineGlyph.Trash, "取消 $title 的 ${chapters.size} 个可见任务", !busy, palette.delete) { removing = chapters }
                        }
                    }
                    if (expanded) items(chapters, key = { it.key.workName }) { entry ->
                        val (status, stateIcon) = when (entry.state) {
                            "paused" -> "已暂停" to JasmineGlyph.Pause
                            "running" -> "下载中" to JasmineGlyph.Download
                            "queued" -> "排队中" to JasmineGlyph.Clock
                            "account" -> "账号或线路不匹配" to JasmineGlyph.Lock
                            "damaged" -> "离线文件损坏" to JasmineGlyph.Warning
                            "deleting" -> "删除未完成" to JasmineGlyph.Warning
                            else -> "下载失败" to JasmineGlyph.Warning
                        }
                        val canPause = entry.state == "running" || entry.state == "queued"
                        val canResume = entry.state == "paused"
                        val progressLabel = when {
                            entry.total > 0 -> "${entry.downloadedPages}/${entry.total} 页"
                            entry.downloadedPages > 0 -> "已下 ${entry.downloadedPages} 页"
                            entry.state == "running" -> "准备中"
                            else -> ""
                        }
                        val summary = when (entry.state) {
                            "account" -> "请切回任务所属账号和线路"
                            "running" -> progressLabel
                            else -> listOf(status, progressLabel).filter { it.isNotEmpty() }.joinToString(" · ")
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 4.dp, horizontal = 2.dp).semantics(mergeDescendants = true) {
                                stateDescription = "$status，$progressLabel"
                            }) {
                                Text(entry.chapterTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    val tint = if (entry.state == "failed" || entry.state == "account") retryColor else colors.onSurfaceVariant
                                    JasmineIcon(stateIcon, Modifier.size(14.dp), tint)
                                    Text(summary, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = tint)
                                    if (entry.total > 0 && entry.state == "running") LinearProgressIndicator(
                                        progress = { (entry.downloadedPages.toFloat() / entry.total).coerceIn(0f, 1f) },
                                        modifier = Modifier.weight(1f).height(3.dp), drawStopIndicator = {},
                                    )
                                }
                            }
                            val action = if (canPause) "暂停" else if (canResume) "继续" else "重试"
                            val glyph = if (canPause) JasmineGlyph.Pause else if (canResume) JasmineGlyph.Play else JasmineGlyph.Refresh
                            val tint = if (canPause) pauseColor else if (canResume) palette.read else retryColor
                            if (entry.state != "deleting") ShelfIconButton(glyph, "$action ${entry.chapterTitle}", !busy, tint) {
                                act { if (canPause) pause(listOf(entry.key)) else resume(listOf(entry.key)) }
                            }
                            ShelfIconButton(JasmineGlyph.Trash, "取消下载 ${entry.chapterTitle}", !busy, palette.delete) {
                                removing = listOf(entry)
                            }
                        }
                    }
                }
            }
        }
    }
    removing?.let { selected ->
        JasmineDialog("取消未完成下载？", { if(!busy) removing=null }, dismissEnabled=!busy, toast=toast,
            actions={ dismiss ->
                TextButton(enabled=!busy,onClick=dismiss){Text("保留任务")}
                Button(enabled=!busy,onClick={act {cancel(selected.map{it.key});removing=null}},
                    colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error)) {Text("取消下载")}
            }) {
            val target = if (selected.size == 1) "「${selected.first().chapterTitle}」"
                else "「${selected.first().albumTitle}」所选的 ${selected.size} 个未完成章节"
            Text("取消下载$target，移除已下载的部分文件。完整章节保留。")
        }
    }
}
