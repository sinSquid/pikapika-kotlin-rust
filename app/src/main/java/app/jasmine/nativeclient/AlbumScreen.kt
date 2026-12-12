package app.jasmine.nativeclient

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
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

private class ChapterOpening(val targetId: Long, val open: suspend () -> Unit)

@Composable
internal fun AlbumScreen(
    album: Album,
    toast: JasmineToastState,
    gateway: ReaderGateway,
    enabled: Boolean,
    account: AccountSession?,
    onResume: (suspend () -> Unit)?,
    onChapter: suspend (ChapterLink) -> Unit,
    onPostingChanged: (Boolean) -> Unit,
    onDownload: (List<ChapterLink>) -> Unit,
    onFavorite: () -> Unit,
    onMove: () -> Unit,
    onSearchTerm: (String, Int) -> Unit,
    onRelated: (Long) -> Unit,
    onLikeSynced: (Boolean,Long) -> Unit,
) {
    var showingRelated by remember(album.id) { mutableStateOf(false) }
    if(showingRelated) PikaDiscover(gateway,{showingRelated=false},related=album.id) {
        showingRelated=false
        onRelated(it)
    }
    val colors = MaterialTheme.colorScheme
    var expanded by remember(album.id) { mutableStateOf(false) }
    var canExpand by remember(album.id) { mutableStateOf(false) }
    var comments by rememberSaveable(album.id) { mutableStateOf(false) }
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
    val tabsIndex = if (album.description.isBlank()) 1 else 2
    val totalPages = pageCountFor(album.chapters.size, chapterPageSize)
    val page = chapterPage.coerceIn(1, totalPages)
    val start = (page - 1) * chapterPageSize
    val end = minOf(album.chapters.size, start + chapterPageSize)
    val chapters = if (newestFirst) album.chapters.asReversed().subList(start, end) else album.chapters.subList(start, end)
    val chapterListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var pendingChapter by remember(album.id) { mutableStateOf<ChapterOpening?>(null) }
    var retryChapter by remember(album.id) { mutableStateOf<ChapterOpening?>(null) }
    var chapterJob by remember(album.id) { mutableStateOf<Job?>(null) }

    fun requestChapter(request: ChapterOpening) {
        if (!enabled || pendingChapter?.targetId == request.targetId) return
        chapterJob?.cancel()
        pendingChapter = request
        retryChapter = null
        chapterJob = scope.launch {
            try {
                request.open()
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                if (pendingChapter === request) retryChapter = request
            } finally {
                if (pendingChapter === request) pendingChapter = null
            }
        }
    }

    fun openChapter(chapter: ChapterLink) =
        requestChapter(ChapterOpening(chapter.id) { onChapter(chapter) })

    val overview: LazyListScope.() -> Unit = {
        item {
            Column(Modifier.fillMaxWidth().padding(bottom = if (comments) 0.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                        BookCover(album.id, gateway, format = CoverFormat.Detail)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth().heightIn(min = if (account != null && album.favorite != null) 48.dp else 0.dp), verticalAlignment = Alignment.Top) {
                                val titleStyle = MaterialTheme.typography.headlineSmall
                                Text(
                                    album.title, Modifier.weight(1f).padding(end = if (account != null && album.favorite != null) 48.dp else 0.dp),
                                    style = titleStyle.copy(fontSize = (titleStyle.fontSize.value - 4).sp,
                                        lineHeight = (titleStyle.lineHeight.value - 4).sp),
                                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )

                            }
                            if (album.authors.isNotEmpty()) AlbumSearchTerms(
                                album.authors, "、", MaterialTheme.typography.bodyMedium, enabled && !posting,
                            ) { onSearchTerm(it, 2) }
                            if (album.tags.isNotEmpty()) AlbumSearchTerms(
                                album.tags, " · ", MaterialTheme.typography.labelMedium, enabled && !posting, maxLines = 3,
                            ) { onSearchTerm(it, 3) }
                            if (account != null && album.favorite == true) {
                                TextButton(enabled = enabled, onClick = onMove) { Text("移动收藏") }
                            }
                        }
                    }
                    val favorite = album.favorite
                    if (account != null && favorite != null) {
                        IconButton(
                            onClick = onFavorite,
                            enabled = enabled,
                            modifier = Modifier.align(Alignment.TopEnd).size(48.dp).semantics {
                                contentDescription = if (favorite) "取消收藏" else "加入收藏"
                            },
                        ) {
                            JasmineIcon(
                                if (favorite) JasmineGlyph.FavoriteFilled else JasmineGlyph.Favorite,
                                color = when {
                                    !enabled -> colors.onSurface.copy(alpha = 0.38f)
                                    favorite -> LocalActionIconColors.current.favorite
                                    else -> colors.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                TextButton(enabled=enabled,onClick={showingRelated=true}) { Text("相关推荐") }
                key(account?.uid) {
                    PikaShelfActions(album,account)
                    PikaLike(album,gateway,enabled && account!=null,onLikeSynced)
                }
                val compactPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { firstChapter?.let(::openChapter) },
                        enabled = enabled && firstChapter != null && pendingChapter?.targetId != firstChapter.id,
                        modifier = Modifier.width(80.dp).height(36.dp),
                        contentPadding = compactPadding,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.secondaryContainer,
                            contentColor = colors.onSecondaryContainer,
                        ),
                    ) {
                        Text("从零开始")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onResume?.let { requestChapter(ChapterOpening(0L, it)) } },
                        enabled = enabled && onResume != null && pendingChapter?.targetId != 0L,
                        modifier = Modifier.width(80.dp).height(36.dp),
                        contentPadding = compactPadding,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("继续阅读")
                    }
                    Spacer(Modifier.weight(1f))
                    AlbumDownloadIcon(JasmineGlyph.Download, "下载本书", enabled && album.chapters.isNotEmpty()) {
                        onDownload(album.chapters)
                    }
                    AlbumDownloadIcon(JasmineGlyph.DownloadBatch, "批量下载", enabled && selectedChapters.isNotEmpty(), count = selectedChapters.size) {
                        onDownload(selectedChapters)
                    }
                }
            }
        }
        if (album.description.isNotBlank()) item {
            Column(Modifier.padding(bottom = if (comments) 0.dp else 6.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("简介", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(album.description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!expanded) canExpand = it.hasVisualOverflow })
                if (canExpand || expanded) {
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开简介") }
                }
            }
        }
        item(key = "detail-tabs") {
            Column {
                Row(Modifier.height(40.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JasmineTab("章节 ${album.chapters.size}", !comments, onClick = { comments = false }, enabled = !posting)
                    JasmineTab("评论", comments, onClick = {
                        chapterJob?.cancel()
                        pendingChapter = null
                        comments = true
                    })
                }
                HorizontalDivider(color = colors.outlineVariant)
            }
        }
    }
    if (comments) {
        Discussion(
            gateway, album.id, account, toast,
            page = commentPage, pageSize = commentPageSize, totalPages = commentPageCount,
            onPage = { commentPage = it },
            onPageInfo = { size, total -> commentPageSize = size; commentPageCount = total },
            onPostingChanged = { posting = it; onPostingChanged(it) },
            tabsIndex = tabsIndex, overview = overview,
        )
        return
    }
    DetailPagedLayout(pagination = {
        DetailPagination(page, totalPages, enabled = enabled, onPage = {
            chapterPage = it
            if (chapterListState.firstVisibleItemIndex > tabsIndex) {
                scope.launch { chapterListState.scrollToItem(tabsIndex) }
            }
        })
    }) { footerHeight ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            LazyColumn(
                state = chapterListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = jasmineGutter, end = jasmineGutter, top = 8.dp, bottom = footerHeight + 14.dp),
            ) {
                overview()
                item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        if (chapters.isNotEmpty()) {
                            val first = if (newestFirst) album.chapters.size - start else start + 1
                            val last = if (newestFirst) album.chapters.size - end + 1 else end
                            Text("第 $first–$last 话", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                        } else Text("暂无章节", color = colors.onSurfaceVariant)
                        TextButton(onClick = {
                            newestFirst = !newestFirst
                            chapterPage = 1
                            scope.launch { chapterListState.scrollToItem(0) }
                        }, enabled = chapters.isNotEmpty()) { Text(if (newestFirst) "倒序" else "正序") }
                    }
                }
                items(chapters) { chapter ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 1.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ChapterCheckbox(chapter.id in selectedIdSet, enabled, "选择 ${chapter.title}") { checked ->
                                selectedIds = if (checked) selectedIds + chapter.id
                                    else selectedIds.filterNot { it == chapter.id }.toLongArray()
                            }
                            Box(
                                Modifier.weight(1f).heightIn(min = 48.dp)
                                    .clickable(enabled = enabled && pendingChapter?.targetId != chapter.id,
                                        role = Role.Button) { openChapter(chapter) }.padding(horizontal = 4.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(chapter.title, style = detailChapterTextStyle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            AlbumDownloadIcon(JasmineGlyph.Download, "下载章节", enabled) { onDownload(listOf(chapter)) }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
            }
            val retry = retryChapter
            if (pendingChapter != null || retry != null) {
                val layout = chapterListState.layoutInfo
                val chapterHeader = layout.visibleItemsInfo.firstOrNull { it.index == tabsIndex + 1 }
                val headerBottom = chapterHeader?.let { it.offset + it.size - layout.viewportStartOffset } ?: 0
                val top = with(LocalDensity.current) { headerBottom.coerceAtLeast(0).toDp() }
                    .coerceAtMost((maxHeight - 48.dp).coerceAtLeast(0.dp))
                Box(Modifier.matchParentSize().padding(top = top), contentAlignment = Alignment.Center) {
                    if (pendingChapter != null) JasmineLoadingLine("正在打开章节", width = 22.dp)
                    else if (retry != null) JasmineRetryButton("章节", enabled = enabled) { requestChapter(retry) }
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
private fun AlbumDownloadIcon(icon: JasmineGlyph, description: String, enabled: Boolean, count: Int = 0, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    IconButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = if (count > 0) "$description，已选 ${count} 话" else description }) {
        BadgedBox(badge = { if (count > 0) Badge { Text(count.toString()) } }) {
            JasmineIcon(icon, Modifier.size(20.dp),
                color = if (enabled) LocalActionIconColors.current.download else colors.onSurface.copy(alpha = 0.38f))
        }
    }
}

@Composable
private fun ChapterCheckbox(checked: Boolean, enabled: Boolean, description: String, onChecked: (Boolean) -> Unit) {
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
