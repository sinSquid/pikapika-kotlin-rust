package app.jasmine.nativeclient

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow


import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.fillMaxHeight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun detailChapterTextStyle(): TextStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp)

internal class EntryChapterFailure(cause: Exception) : Exception(cause)
internal class EntryImageFailure(cause: Exception) : Exception(cause)

private class ChapterOpening(val targetId: Long, val open: suspend () -> Unit)

internal class AuthorLists(val scope: kotlinx.coroutines.CoroutineScope) {
    val entries = mutableMapOf<String, Pair<CatalogState, LazyListState>>()
}

@Composable
internal fun AlbumScreen(
    album: Album,
    observing: Boolean,
    authorLists: AuthorLists,
    onRelated: (CatalogItem) -> Unit,
    progress: ReadingProgress,
    toast: JasmineToastState,
    gateway: ReaderGateway,
    enabled: Boolean,
    account: AccountSession?,
    onResume: (suspend () -> Unit)?,
    onChapter: suspend (ChapterLink) -> Unit,
    onPostingChanged: (Boolean) -> Unit,
    downloading: (Long) -> Boolean,
    onDownload: (ChapterLink) -> Unit,
    onConfirmedDownload: suspend (List<ChapterLink>) -> Unit,
    favoriteBusy: Boolean,
    checkingFavorite: Boolean,
    onFavorite: () -> Unit,
    onMove: () -> Unit,
    onSearchTerm: (String, Int) -> Unit,
    likes: LikeRequests,
    onLikeSynced: (Boolean,Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable(album.id) { mutableStateOf(false) }
    var expandedTerms by rememberSaveable(album.id) { mutableStateOf(emptyList<String>()) }
    var canExpand by remember(album.id) { mutableStateOf(false) }
    var selectedTab by rememberSaveable(album.id) { mutableStateOf(0) }
    val detailTab = if (selectedTab == 2 && album.authors.isEmpty()) 3 else selectedTab
    val comments = detailTab == 1
    var openingRelated by remember(album.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(enabled) { if (enabled) openingRelated = null }
    var recommendations by remember(album.id, gateway) { mutableStateOf<List<CatalogItem>?>(null) }
    var recommendationFailed by remember(album.id, gateway) { mutableStateOf(false) }
    var recommendationRetry by remember(album.id) { mutableStateOf(0) }
    LaunchedEffect(album.id, gateway, detailTab, recommendationRetry) {
        if (detailTab != 3 || recommendations != null) return@LaunchedEffect
        recommendationFailed = false
        try {
            recommendations = gateway.recommendations(album.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            recommendationFailed = true
        }
    }
    val commentScroll = rememberLazyListState()
    val relatedScroll = rememberLazyListState()
    var chapterPage by rememberSaveable(album.id) { mutableStateOf(1) }
    var commentPage by rememberSaveable(album.id) { mutableStateOf(1) }
    var newestFirst by rememberSaveable(album.id) { mutableStateOf(false) }
    var selectedIds by rememberSaveable(album.id) { mutableStateOf(longArrayOf()) }
    val selectedIdSet = remember(selectedIds) { selectedIds.toSet() }
    val selectedChapters = remember(album.chapters, selectedIdSet) { album.chapters.filter { it.id in selectedIdSet } }
    val firstChapter = album.chapters.firstOrNull()
    val chapterPageSize = 30
    var commentPageSize by rememberSaveable(album.id) { mutableStateOf(10) }
    var commentPageCount by rememberSaveable(album.id) { mutableStateOf(1) }
    var posting by remember(album.id) { mutableStateOf(false) }
    val like = likes.action(album, gateway, enabled && !posting && account != null, toast, onLikeSynced)
    val tabsIndex = if (album.description.isBlank()) 1 else 2
    LaunchedEffect(progress,account?.uid,album.id,album.chapters) {
        try { progress.catalog(account?.uid,album) }
        catch(e: CancellationException) {throw e}
        catch(_: Exception) {toast.show("章节目录保存失败",ToastTone.Failure)}
    }
    val recordChanges = remember(observing) {
        if (observing) ReadingProgress.changes else kotlinx.coroutines.flow.emptyFlow()
    }
    val chapterRead = rememberLocalRead(emptyList<ChapterRecord>(), recordChanges, progress, account?.uid, album.id) {
        progress.chapters(account?.uid, album.id)
    }
    val chapterRecords = chapterRead.value
    var readFilter by rememberSaveable(album.id) { mutableStateOf("全部") }
    var batchMark by remember(album.id) { mutableStateOf(false) }
    val markToast = remember(album.id) { JasmineToastState() }
    var marking by remember { mutableStateOf(false) }
    var chapterMenu by remember { mutableStateOf<ChapterLink?>(null) }
    val recordsById = remember(chapterRecords) { chapterRecords.associateBy { it.chapter } }
    val filtered = remember(album.chapters, recordsById, readFilter) {
        when (readFilter) {
            "未读" -> album.chapters.filter { recordsById[it.id]?.read != true }
            "已读" -> album.chapters.filter { recordsById[it.id]?.read == true }
            else -> album.chapters
        }
    }
    val totalPages = pageCountFor(filtered.size, chapterPageSize)
    val page = chapterPage.coerceIn(1, totalPages)
    val start = (page - 1) * chapterPageSize
    val end = minOf(filtered.size, start + chapterPageSize)
    val chapters = if (newestFirst) filtered.asReversed().subList(start, end) else filtered.subList(start, end)
    val chapterListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var pendingChapter by remember(album.id) { mutableStateOf<ChapterOpening?>(null) }
    var chapterJob by remember(album.id) { mutableStateOf<Job?>(null) }

    fun requestChapter(request: ChapterOpening) {
        if (!enabled || pendingChapter?.targetId == request.targetId) return
        chapterJob?.cancel()
        pendingChapter = request
        chapterJob = scope.launch {
            try {
                request.open()
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (error: Exception) {
                if (pendingChapter === request) toast.show(
                    if (error is EntryImageFailure) "页面图片加载失败，可重新点击阅读" else "打开阅读器失败，可重新点击阅读",
                    ToastTone.Failure)
            } finally {
                if (pendingChapter === request) pendingChapter = null
            }
        }
    }

    fun openChapter(chapter: ChapterLink) =
        requestChapter(ChapterOpening(chapter.id) { onChapter(chapter) })

    var downloadRequest by remember(album.id) { mutableStateOf<Pair<Boolean, List<ChapterLink>>?>(null) }
    var confirmingDownload by remember(album.id) { mutableStateOf(false) }
    downloadRequest?.let { (wholeBook, chapters) ->
        JasmineDialog(
            title = if (wholeBook) "下载整本漫画？" else "下载所选章节？",
            onDismissRequest = { downloadRequest = null },
            dismissEnabled = !confirmingDownload,
            actions = { dismiss ->
                TextButton(enabled = !confirmingDownload, onClick = dismiss) { Text("取消") }
                SettingsGlassButton("确认下载", confirmingDownload, "正在加入下载队列",
                    enabled = enabled && !confirmingDownload, modifier = Modifier.width(104.dp)) {
                    if (!confirmingDownload) {
                        confirmingDownload = true
                        scope.launch {
                            try {
                                onConfirmedDownload(chapters)
                                downloadRequest = null
                                toast.show("已加入下载队列", ToastTone.Success)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                downloadRequest = null
                                toast.show("加入下载队列失败，请重试", ToastTone.Failure)
                            } finally {
                                confirmingDownload = false
                            }
                        }
                    }
                }
            },
            content = {
                Text(album.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val count = if (wholeBook) "共" else "已选择"
                Text("$count ${chapters.size} 章，将加入下载队列。")
            },
        )
    }

    fun requestSelected() {
        if (selectedChapters.isNotEmpty() && !confirmingDownload) downloadRequest = false to selectedChapters
    }

    val overview: LazyListScope.() -> Unit = {
        item {
            Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        BookCover(album.id, gateway, format = CoverFormat.Detail)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                val titleStyle = MaterialTheme.typography.headlineSmall
                                Text(
                                    album.title, Modifier.weight(1f),
                                    style = titleStyle.copy(fontSize = 16.sp,
                                        lineHeight = 21.sp),
                                    fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )

                            }
                            if (album.authors.isNotEmpty()) {
                                val open = "作者" in expandedTerms
                                val style = MaterialTheme.typography.bodyMedium
                                val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                                BoxWithConstraints(Modifier.fillMaxWidth()) {
                                    val overflow = measurer.measure(album.authors.joinToString("、"), style,
                                        maxLines = 2, constraints = androidx.compose.ui.unit.Constraints(maxWidth = constraints.maxWidth))
                                        .hasVisualOverflow
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.weight(1f)) {
                                            AlbumSearchTerms(album.authors, "、", style, enabled && !posting,
                                                maxLines = if (open) Int.MAX_VALUE else 2) { onSearchTerm(it, 2) }
                                        }
                                        if (overflow) ExpandDetail("作者", open) {
                                            expandedTerms = if (open) expandedTerms - "作者" else expandedTerms + "作者"
                                        }
                                    }
                                }
                            }
                            val compactDates = LocalDensity.current.fontScale > 1.15f
                            Row(horizontalArrangement = Arrangement.spacedBy(if (compactDates) 4.dp else 12.dp)) {
                                album.published?.let {
                                    Text("发布 $it", fontSize = if (compactDates) 11.sp else 12.sp, color = colors.onSurfaceVariant, maxLines = 1)
                                }
                                album.updated?.let {
                                    val date = remember(it) {
                                        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(it))
                                    }
                                    Text("更新 $date", fontSize = if (compactDates) 11.sp else 12.sp, color = colors.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }

                }
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    val actionColors = LocalActionIconColors.current
                    AlbumActionIcon(
                        JasmineGlyph.ReadBeginning, "从零开始",
                        enabled && firstChapter != null && pendingChapter?.targetId != firstChapter.id,
                        actionColors.read, emphasized = onResume == null,
                        waiting = firstChapter != null && pendingChapter?.targetId == firstChapter.id,
                    ) { firstChapter?.let { chapter -> requestChapter(ChapterOpening(chapter.id) { onChapter(chapter) }) } }
                    AlbumActionIcon(
                        JasmineGlyph.Play, "继续阅读",
                        enabled && onResume != null && pendingChapter?.targetId != 0L,
                        actionColors.continueRead, emphasized = true, waiting = pendingChapter?.targetId == 0L,
                    ) { onResume?.let { requestChapter(ChapterOpening(0L, it)) } }
                    Spacer(Modifier.weight(1f))
                    AlbumDownloadIcon(JasmineGlyph.Download, "下载本书", enabled && album.chapters.isNotEmpty(), iconSize = 24.dp) {
                        downloadRequest = true to album.chapters
                    }
                    AlbumDownloadIcon(JasmineGlyph.DownloadBatch, "下载所选章节", enabled && selectedChapters.isNotEmpty(), count = selectedChapters.size, iconSize = 24.dp) {
                        requestSelected()
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(48.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val actionColors = LocalActionIconColors.current
                    Box(Modifier.weight(1f)) { AlbumStatistics(album, like) }
                    key(account?.uid) {
                        PikaSubscriptionIcon(album, account, enabled && !posting, toast)
                    }
                    val favorite = album.favorite == true
                    val canFavorite = enabled && account != null && album.favorite != null && !favoriteBusy
                    AlbumActionIcon(
                        JasmineGlyph.FolderMove, if (favorite) "移动收藏夹" else "收藏后可移动收藏夹",
                        canFavorite && favorite && !checkingFavorite, actionColors.moveFavorite, onClick = onMove,
                    )
                    AlbumActionIcon(
                        if (checkingFavorite) JasmineGlyph.Refresh else if (favorite) JasmineGlyph.StarFilled else JasmineGlyph.Star,
                        if (checkingFavorite) "核对收藏状态" else if (favorite) "取消收藏" else "收藏", canFavorite,
                        if (favorite) LocalJasmineColors.current.status.starred else colors.onSurfaceVariant,
                        waiting = favoriteBusy, onClick = onFavorite,
                    )

                }
                AlbumTerms(album, enabled && !posting, expandedTerms, account?.uid, toast, { label ->
                    expandedTerms = if (label in expandedTerms) expandedTerms - label else expandedTerms + label
                }, onSearchTerm)
            }
        }
        if (album.description.isNotBlank()) item {
            Column(Modifier.padding(top = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("简介", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row {
                    Text(album.description, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant, maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) canExpand = it.hasVisualOverflow })
                    if (canExpand || expanded) ExpandDetail("简介", expanded) { expanded = !expanded }
                }
            }
        }
        stickyHeader(key = "detail-tabs") {
            JasmineGlass(Modifier.fillMaxWidth(), RectangleShape, fillOpacity = 0.9f, framed = false) {
                Row(Modifier.fillMaxWidth().height(40.dp).selectableGroup()) {
                    val labels = listOfNotNull("章节" to album.chapters.size.toLong(), "评论" to album.commentCount,
                        if (album.authors.isEmpty()) null else "同作者" to null, "推荐" to null)
                    labels.forEachIndexed { index, (label, count) ->
                        val tab = if (index == 2 && album.authors.isEmpty()) 3 else index
                        val selected = tab == detailTab
                        val showCount = LocalDensity.current.fontScale <= 1.15f
                        Box(Modifier.weight(1f).height(40.dp).semantics {
                            count?.let { stateDescription = it.toString() }
                        }.selectable(selected, enabled = !posting, role = Role.Tab) {
                            if (!selected) {
                                chapterJob?.cancel()
                                pendingChapter = null
                                selectedTab = tab
                            }
                        }, contentAlignment = Alignment.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(label, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                    color = if (selected) colors.primary else colors.onSurfaceVariant)
                                if (showCount) count?.let { Text(compactCount(it), Modifier.padding(start = 3.dp), fontSize = 11.sp,
                                    color = colors.onSurfaceVariant, maxLines = 1) }
                            }
                            if (selected) Box(Modifier.align(Alignment.BottomCenter).size(24.dp, 3.dp)
                                .background(colors.primary, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
                        }
                    }
                }
            }
        }
    }
    var selectedAuthor by rememberSaveable(album.id) { mutableStateOf<String?>(null) }
    if (detailTab >= 2) {
        val author = if (detailTab == 2) {
            selectedAuthor?.takeIf { it in album.authors } ?: album.authors.firstOrNull()
        } else null
        val entry = author?.let { name ->
            authorLists.entries.getOrPut(name) {
                CatalogState(gateway, authorLists.scope, CatalogQuery.Search(name, 2, "ua"),
                    onError = { toast.show(it, ToastTone.Failure) }, onSearch = {}) to LazyListState()
            }
        }
        val state = entry?.first
        val scroll = entry?.second ?: relatedScroll
        val results = state?.items?.filter { it.id != album.id } ?: recommendations.orEmpty()
        LaunchedEffect(state) {
            if (state == null) return@LaunchedEffect
            if (state.items.isEmpty() && !state.failed) state.fetch()
            var retryArmed = !scroll.isScrollInProgress
            snapshotFlow {
                val info = scroll.layoutInfo
                val nearEnd = (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 3
                Triple(nearEnd && !state.loading && state.hasMore && (!state.failed || scroll.lastScrolledForward),
                    scroll.isScrollInProgress, state.items.size)
            }.collect { (ready, scrolling, size) ->
                if (!scrolling) retryArmed = true
                if (ready && (!state.failed || (size > 0 && scrolling && retryArmed))) {
                    retryArmed = false
                    state.fetch(fromScroll = true)
                }
            }
        }
        LazyColumn(state = scroll, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = jasmineGutter, end = jasmineGutter, top = 8.dp, bottom = 14.dp),
        ) {
            overview()
            if (author != null && album.authors.size > 1) item {
                Spacer(Modifier.height(14.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(album.authors.size) { i ->
                        val name = album.authors[i]
                        val selected = author == name
                        Text(name, Modifier.selectable(selected, role = Role.Tab) { selectedAuthor = name }.padding(vertical = 10.dp),
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            color = if (selected) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
            if (state == null && recommendations == null) item {
                if (recommendationFailed) JasmineRetryIcon("重新加载推荐") { recommendationRetry++ }
                else JasmineLoadingDots("加载推荐")
            } else if (state != null && results.isEmpty() && (state.loading || state.hasMore)) item {
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    if (state.failed) JasmineRetryIcon("重新加载同作者作品") { state.fetch() }
                    else JasmineLoadingDots("加载同作者作品")
                }
            } else if (results.isEmpty()) item {
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) { Text(if (state == null) "暂无推荐" else "暂无其他作品") }
            }
            items(results.chunked(4), key = { row -> row.first().id }) { row ->
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { related ->
                        CatalogTile(related, gateway, enabled && !posting, openingRelated == related.id && !enabled,
                            modifier = Modifier.weight(1f)) {
                            openingRelated = related.id
                            onRelated(related)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (results.isNotEmpty() && state?.loading == true) item {
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                    JasmineLoadingDots("加载下一页")
                }
            }
        }
        return
    }
    if (comments) {
        Discussion(
            gateway, album.id, account, toast,
            page = commentPage, pageSize = commentPageSize, totalPages = commentPageCount,
            onPage = { commentPage = it },
            onPageInfo = { size, total -> commentPageSize = size; commentPageCount = total },
            onPostingChanged = { posting = it; onPostingChanged(it) },
            listState = commentScroll, tabsIndex = tabsIndex, overview = overview,
        )
        return
    }
    fun mark(ids: List<Long>, read: Boolean) {
        if(marking)return
        marking=true
        scope.launch {
            try {
                progress.mark(account?.uid, album.id, ids, read)
                chapterMenu = null
                batchMark = false
            }
            catch(e: CancellationException){throw e}
            catch (_: Exception) { markToast.show("标记失败，请重试", ToastTone.Failure) }
            finally{marking=false}
        }
    }
    chapterMenu?.let { chapter ->
        JasmineDialog(chapter.title, { chapterMenu = null }, toast = markToast, dismissEnabled = !marking, actions = {
            TextButton(enabled=!marking,onClick={mark(listOf(chapter.id),true)}){Text("标为已读")}
            TextButton(enabled=!marking,onClick={mark(listOf(chapter.id),false)}){Text("标为未读")}
        })
    }
    if (batchMark && selectedChapters.isNotEmpty()) {
        val ids = selectedChapters.map { it.id }
        JasmineDialog("已选 ${ids.size} 话", { batchMark = false }, toast = markToast, dismissEnabled = !marking, actions = {
            TextButton(enabled = !marking, onClick = { mark(ids, true) }) { Text("标为已读") }
            TextButton(enabled = !marking, onClick = { mark(ids, false) }) { Text("标为未读") }
        })
    }
    fun resetChapterPage() {
        chapterPage = 1
        if (chapterListState.firstVisibleItemIndex >= tabsIndex) chapterListState.requestScrollToItem(tabsIndex)
    }
    DetailPagedLayout(pagination = {
        DetailPagination(page, totalPages, enabled = enabled, selection = if (selectedChapters.isEmpty()) null else ({
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                val active = enabled && !marking && !confirmingDownload
                Text("已选 ${selectedChapters.size} 话", Modifier.weight(1f), color = colors.primary,
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(enabled = active, onClick = { selectedIds = longArrayOf() }) { Text("清除") }
                TextButton(enabled = active, onClick = { batchMark = true }) { Text("标记") }
                SettingsGlassButton("下载", false, "下载所选章节", active, Modifier.width(72.dp), onClick = ::requestSelected)
            }
        }), onPage = {
            chapterPage = it
            if (chapterListState.firstVisibleItemIndex > tabsIndex) {
                scope.launch { chapterListState.scrollToItem(tabsIndex) }
            }
        })
    }) { footerHeight ->
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = chapterListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = jasmineGutter, end = jasmineGutter, top = 8.dp, bottom = footerHeight + 14.dp),
            ) {
                overview()
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        JasmineSelect(listOf("全部", "未读", "已读").map { it to it }, readFilter, plain = true) {
                            if (readFilter != it) {
                                readFilter = it
                                resetChapterPage()
                            }
                        }
                        val range = when {
                            readFilter != "全部" -> "匹配 ${filtered.size} 话"
                            chapters.isEmpty() -> "暂无章节"
                            newestFirst -> "${filtered.size - start}–${filtered.size - end + 1} / ${filtered.size}"
                            else -> "${start + 1}–$end / ${filtered.size}"
                        }
                        Text(range, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        TextButton(enabled = filtered.isNotEmpty(), onClick = {
                            newestFirst = !newestFirst
                            resetChapterPage()
                        }) {
                            Text(if (newestFirst) "倒序" else "正序")
                            Spacer(Modifier.width(4.dp))
                            JasmineIcon(JasmineGlyph.SortOrder, Modifier.size(16.dp), colors.primary)
                        }
                    }
                }
                if (chapterRead.failed) item {
                    JasmineRetryIcon("章节记录读取失败，点击重试") { chapterRead.retry() }
                }
                items(chapters,key={it.id}) { chapter ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 1.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            JasmineCheckbox(chapter.id in selectedIdSet, enabled, "选择 ${chapter.title}") { checked ->
                                selectedIds = if (checked) selectedIds + chapter.id
                                    else selectedIds.filterNot { it == chapter.id }.toLongArray()
                            }
                            Box(
                                Modifier.weight(1f).heightIn(min = 48.dp)
                                    .combinedClickable(enabled = enabled && pendingChapter?.targetId != chapter.id,
                                        role = Role.Button, onLongClick = {chapterMenu=chapter}) { openChapter(chapter) }.padding(horizontal = 4.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                val record = recordsById[chapter.id]
                                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                                    stateDescription = when {
                                        record?.read == true -> "已读"
                                        record != null && !record.explicitlyUnread -> "阅读中"
                                        else -> "未读"
                                    }
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(18.dp), contentAlignment = Alignment.CenterStart) {
                                        if (record?.read == true) JasmineIcon(JasmineGlyph.Check, Modifier.size(14.dp),
                                            LocalActionIconColors.current.read)
                                        else if (record != null && !record.explicitlyUnread) Box(Modifier.size(6.dp)
                                            .background(colors.primary, androidx.compose.foundation.shape.CircleShape))
                                    }
                                    Text(chapter.title, Modifier.weight(1f), style = detailChapterTextStyle(),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            val submitting = downloading(chapter.id)
                            AlbumDownloadIcon(JasmineGlyph.Download, "下载章节 ${chapter.title}", enabled && !submitting,
                                waiting = submitting) {
                                onDownload(chapter)
                            }
                        }
                        if (chapter.id != chapters.last().id) JasmineRowDivider(start = 70.dp)
                    }
                }
            }

        }
    }
}

@Composable
private fun AlbumSearchTerms(
    terms: List<String>, separator: String, style: TextStyle, enabled: Boolean,
    maxLines: Int = Int.MAX_VALUE, onSearch: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val link = TextLinkStyles(style = SpanStyle(color = colors.primary),
        pressedStyle = SpanStyle(color = colors.onPrimaryContainer, background = colors.primaryContainer))
    val text = buildAnnotatedString {
        terms.forEachIndexed { index, term ->
            if (index > 0) append(separator)
            if (enabled && term.isNotBlank()) {
                withLink(LinkAnnotation.Clickable(term, link, linkInteractionListener = { onSearch(term) })) { append(term) }
            } else append(term)
        }
    }
    Text(text, color = colors.onSurfaceVariant, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun AlbumDownloadIcon(icon: JasmineGlyph, description: String, enabled: Boolean, count: Int = 0,
    iconSize: androidx.compose.ui.unit.Dp = 20.dp, waiting: Boolean = false, onClick: () -> Unit) {
    val colors = LocalActionIconColors.current
    AlbumActionIcon(icon, description, enabled,
        if (icon == JasmineGlyph.DownloadBatch) colors.downloadBatch else colors.download,
        count = count, iconSize = iconSize, waiting = waiting, onClick = onClick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlbumActionIcon(
    icon: JasmineGlyph, description: String, enabled: Boolean, tint: Color,
    waiting: Boolean = false, emphasized: Boolean = false, count: Int = 0,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp, onClick: () -> Unit,
) {
    val label = if (count > 0) "$description，已选 $count 话" else description
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, enabled = enabled,
            modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
            if (waiting && loadingHasWaited(150)) {
                JasmineLoadingDots("正在$description", delayMillis = 0)
            } else {
                BadgedBox(badge = { if (count > 0) Badge { Text(count.toString()) } }) {
                    val base = if (enabled && emphasized) Modifier.size(32.dp)
                        .background(LocalActionIconColors.current.continueRead.copy(alpha = 0.15f), RoundedCornerShape(10.dp)) else Modifier
                    Box(base, contentAlignment = Alignment.Center) {
                        JasmineIcon(icon, Modifier.size(iconSize),
                            color = if (enabled) tint else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun JasmineCheckbox(checked: Boolean, enabled: Boolean, description: String, onChecked: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val outline = when {
        !enabled -> colors.onSurface.copy(alpha = 0.38f)
        checked -> colors.primary
        else -> colors.outline
    }
    val shape = RoundedCornerShape(2.dp)
    Box(
        Modifier.size(48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox,
                interactionSource = interaction, indication = null, onValueChange = onChecked)
            .clearAndSetSemantics {
                role = Role.Checkbox
                contentDescription = description
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                if (enabled) onClick {
                    onChecked(!checked)
                    true
                } else disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(18.dp).background(if (checked) outline else Color.Transparent, shape)
            .border(1.5.dp, outline, shape), contentAlignment = Alignment.Center) {
            if (pressed && enabled) {
                val tint = if (checked) colors.onPrimary else colors.primary
                Box(Modifier.size(14.dp).background(tint.copy(alpha = 0.20f), RoundedCornerShape(1.dp)))
            }
            if (checked) JasmineIcon(JasmineGlyph.Check, Modifier.size(16.dp), color = colors.onPrimary)
        }
    }
}
private fun compactCount(value: Long): String =
    if (value < 10000) value.toString() else String.format(java.util.Locale.ROOT, "%.1f万", value / 10000.0)

@Composable
private fun AlbumStatistics(album: Album, like: LikeAction) {
    val colors = MaterialTheme.colorScheme
    val status = LocalJasmineColors.current.status
    if (album.views == null && album.likes == null && album.photos == null) return
    val compact = LocalDensity.current.fontScale > 1.15f
    Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun Stat(label: String, value: Long?, glyph: JasmineGlyph, tint: Color, action: LikeAction? = null) {
            if (value == null) return
            val slot = Modifier.weight(when {
                action != null -> 1.2f
                compact && value >= 1_000_000 -> 1.3f
                else -> 1f
            }, fill = false)
            val modifier = if (action == null) slot else slot.height(48.dp).clickable(
                enabled = action.enabled, role = Role.Button, onClickLabel = action.label, onClick = action.click)
            Row(modifier.semantics(mergeDescendants = true) { contentDescription = "$label $value" },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                JasmineIcon(glyph, Modifier.size(if (action == null) 16.dp else 24.dp), tint)
                Text(compactCount(value), Modifier.padding(start = if (compact) 2.dp else 4.dp),
                    color = colors.onSurfaceVariant, fontSize = if (compact) 11.sp else if (action == null) 12.sp else 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Stat("观看", album.views, JasmineGlyph.Eye, status.views)
        Stat("点赞", album.likes, if (album.liked == true) JasmineGlyph.FavoriteFilled else JasmineGlyph.Favorite,
            if (album.liked == true) colors.primary else colors.onSurfaceVariant, like)
        Stat("图片", album.photos, JasmineGlyph.Photo, status.photos)
    }
}

@Composable
private fun ExpandDetail(label: String, open: Boolean, toggle: () -> Unit) {
    Box(Modifier.size(48.dp, 32.dp).clickable(onClickLabel = if (open) "收起$label" else "展开$label",
        onClick = toggle), contentAlignment = Alignment.Center) {
        SettingsExpandArrow(open)
    }
}

@Composable
private fun AlbumTerms(album: Album, enabled: Boolean, expanded: List<String>, owner: Long?,
    toast: JasmineToastState, toggle: (String) -> Unit,
    search: (String, Int) -> Unit) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 26.sp)
    val separator = "    "
    var selectedTag by remember(owner, album.id) { mutableStateOf<String?>(null) }
    selectedTag?.let { tag ->
        JasmineDialog("收藏标签", { selectedTag = null }, actions = { dismiss ->
            TextButton(onClick = dismiss) { Text("取消") }
            TextButton(onClick = {
                if (owner != null) {
                    val tags = PikaApplication.shelf(owner, "tags")
                    if (!tags.has(tag)) {
                        PikaApplication.saveShelf(owner, "tags", tags.put(tag, true))
                        toast.show("已收藏标签", ToastTone.Success)
                    } else toast.show("已收藏此标签")
                }
                selectedTag = null
            }) { Text("收藏") }
        }) { Text(tag) }
    }
    @Composable
    fun Group(label: String, values: List<String>, field: Int) {
        if (values.isEmpty()) return
        val open = label in expanded
        val terms = remember(values) { values.joinToString(separator) }
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(if (label.length > 2) 48.dp else 36.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BoxWithConstraints(Modifier.weight(1f)) {
                val overflow = if (field == 3 && owner != null) {
                    val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
                    remember(values, style, measurer, constraints.maxWidth, gap) {
                        values.distinct().sumOf { measurer.measure(it, style, maxLines = 1).size.width + gap } - gap > constraints.maxWidth
                    }
                } else measurer.measure(terms, style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = constraints.maxWidth)).hasVisualOverflow
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (field == 3 && owner != null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp),
                                maxLines = if (open) Int.MAX_VALUE else 1) {
                                for (tag in values.distinct()) {
                                    Text(tag, Modifier.combinedClickable(enabled = enabled, role = Role.Button,
                                        onClickLabel = "搜索标签", onLongClickLabel = "收藏标签",
                                        onLongClick = { selectedTag = tag }, onClick = { search(tag, field) }),
                                        color = MaterialTheme.colorScheme.primary, style = style,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            AlbumSearchTerms(values, separator, style, enabled,
                                maxLines = if (open) Int.MAX_VALUE else 1) { search(it, field) }
                        }
                    }
                    if (overflow) ExpandDetail(label, open) { toggle(label) }
                }
            }
        }
    }
    Group("标签", album.tags, 3)
    album.chineseTeam?.let { Group("汉化组", listOf(it), 5) }
    album.creatorId?.let { id ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("上传者", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(album.creatorName?.takeIf { it.isNotBlank() } ?: id, Modifier.padding(start = 8.dp)
                .clickable(enabled = enabled, role = Role.Button) { search(id, 6) },
                color = MaterialTheme.colorScheme.primary, style = style)
        }
    }
}
