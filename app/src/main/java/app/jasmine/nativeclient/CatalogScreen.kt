package app.jasmine.nativeclient

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import android.database.sqlite.SQLiteException
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random
import org.json.JSONObject
import androidx.compose.runtime.LaunchedEffect

internal data class CatalogItem(val id: Long, val title: String, val author: String, val updated: Long? = null, val published: String? = null)
internal data class CatalogPage(val items: List<CatalogItem>, val total: Long?, val folders: List<Pair<Long, String>>)
internal data class CatalogDirectory(
    val categories: List<Pair<String, String>>,
    val blocks: List<Pair<String, List<String>>>,
)

internal sealed interface CatalogQuery {
    val order: String
    fun payload(): JSONObject

    data class Browse(val category: String = "", override val order: String = "ua") : CatalogQuery {
        override fun payload(): JSONObject = JSONObject().put("kind", "browse").put("category", category)
    }

    data class Search(val query: String, val field: Int, override val order: String) : CatalogQuery {
        override fun payload(): JSONObject = JSONObject().put("kind", "search").put("query", query).put("field", field)
    }

    data class Favorites(val folder: Long = 0, override val order: String = "dd") : CatalogQuery {
        override fun payload(): JSONObject = JSONObject().put("kind", "favorites").put("folder", folder)
    }

    data class Weekly(val category: String, val topic: String, override val order: String = "ua") : CatalogQuery {
        override fun payload(): JSONObject = JSONObject().put("kind", "weekly").put("category", category).put("topic", topic)
    }
}

internal class CatalogState(private val gateway: ReaderGateway, private val scope: CoroutineScope,
    initialQuery: CatalogQuery = CatalogQuery.Browse(),
    private val onError: (String) -> Unit = {},
    private val onSearch: suspend (CatalogQuery.Search) -> Unit) {
    var query by mutableStateOf(initialQuery)
        private set
    var browseQuery = initialQuery as? CatalogQuery.Browse ?: CatalogQuery.Browse()
        private set
    var directory by mutableStateOf<CatalogDirectory?>(null)
        private set
    var directoryFailed by mutableStateOf(false)
        private set
    var directoryLoading by mutableStateOf(false)
        private set
    val gridState = LazyGridState()
    val folderListState = LazyListState()
    private val loadedItems = mutableStateListOf<CatalogItem>()
    private val loadedIds = mutableSetOf<Long>()
    val items: List<CatalogItem> get() = loadedItems
    val folders: List<Pair<Long, String>> get() = gateway.favoriteDirectory.folders.orEmpty()
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loginRequired by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(true)
        private set
    private var page = 1
    private var received = 0L
    private var repeatPages = 0
    private val pages = linkedMapOf<Int, CatalogPage>()
    private val itemIndex = mutableMapOf<Long, CatalogItem>()

    fun item(id: Long): CatalogItem? = itemIndex[id]
    private var generation = 0
    private var job: Job? = null
    private val inFlightBrowse = mutableMapOf<Pair<CatalogQuery.Browse, Int>, Deferred<Result<CatalogPage>>>()
    private var nextScrollFetchAt = 0L
    private var directoryLoadedAt: Long? = null

    val weekly by lazy { DiscoverWeeklyState(gateway, scope) }

    private fun applyDirectory(loaded: CatalogDirectory) {
        directory = loaded
        val fallback = loaded.categories.firstOrNull()?.first
        if (fallback != null && loaded.categories.none { it.first == browseQuery.category }) {
            val next = browseQuery.copy(category = fallback)
            if (query is CatalogQuery.Browse) submit(next)
            else browseQuery = next
        }
    }

    fun refreshDirectory() {
        if (directoryLoading) return
        if (directoryLoadedAt?.let { SystemClock.elapsedRealtime() - it < 86_400_000L } == true) return
        directoryLoading = true
        directoryFailed = false
        scope.launch {
            try {
                if (directory == null) gateway.cachedDirectory()?.let { (savedAt, cached) ->
                    applyDirectory(cached)
                    val age = System.currentTimeMillis() - savedAt
                    if (age in 0 until 86_400_000L) {
                        directoryLoadedAt = SystemClock.elapsedRealtime() - age
                        return@launch
                    }
                }
                val loaded = gateway.catalogDirectory()
                applyDirectory(loaded)
                directoryLoadedAt = SystemClock.elapsedRealtime()

            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                if (directory == null) {
                    directoryFailed = true
                    onError("分类加载失败")
                }
            } finally {
                directoryLoading = false
            }
        }
    }

    suspend fun manageFolder(operation: String, folder: Long?, name: String?): Long? {
        val previous = folders.map { it.first }.toSet()
        gateway.manageFolder(operation, folder, name)
        val current = query as CatalogQuery.Favorites
        if (operation == "delete" && current.folder == folder) submit(current.copy(folder = 0L))
        return if (operation == "add") folders.firstOrNull { it.first > 0 && it.first !in previous && it.second == name }?.first else null
    }

    private data class SavedBrowse(val query: CatalogQuery.Browse, val pages: Map<Int, CatalogPage>,
        val failed: Boolean, val cooldown: Long, val index: Int, val offset: Int)
    private var savedBrowse: SavedBrowse? = null

    private fun resetPages() {
        loadedItems.clear()
        loadedIds.clear()
        itemIndex.clear()
        pages.clear()
        page = 1
        received = 0
        repeatPages = 0
        hasMore = true
    }

    private fun appendPage(number: Int, result: CatalogPage) {
        pages[number] = result
        val added = result.items.filter { loadedIds.add(it.id) }
        loadedItems.addAll(added)
        added.forEach { itemIndex[it.id] = it }
        received += result.items.size
        repeatPages = if (added.isEmpty() && result.items.isNotEmpty()) repeatPages + 1 else 0
        hasMore = hasNextCatalogPage(result, received, repeatPages, query is CatalogQuery.Favorites)
        page = number + 1
    }

    private fun replacePage(number: Int, result: CatalogPage) {
        if (pages[number] == null || pages[number] == result) return
        val index = gridState.firstVisibleItemIndex
        val offset = gridState.firstVisibleItemScrollOffset
        val anchor = loadedItems.getOrNull(index)?.id
        val updated = pages.toMutableMap().apply { put(number, result) }
        resetPages()
        for ((key, data) in updated) {
            if (!hasMore) break
            appendPage(key, data)
        }
        // The grid preserves a surviving keyed item. Clamp the fallback to the remaining results.
        if (anchor != null && anchor !in loadedIds) {
            gridState.requestScrollToItem(index.coerceAtMost(loadedItems.lastIndex.coerceAtLeast(0)), offset)
        }
    }

    private fun watchRefresh(request: CatalogQuery, number: Int, requestGeneration: Int) {
        if (request is CatalogQuery.Favorites) return
        scope.launch {
            try {
                val fresh = gateway.refreshedList(request, number) ?: return@launch
                if (requestGeneration == generation) replacePage(number, fresh)
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                // The visible page is still valid.
            }
        }
    }

    fun exitSearch() {
        val saved = savedBrowse
        if (saved == null || saved.query != browseQuery || saved.pages.isEmpty()) {
            submit(browseQuery)
            return
        }
        generation++
        job?.cancel()
        gateway.releaseCovers(gateway.returnedCovers(this))
        query = saved.query
        resetPages()
        saved.pages.forEach { (number, data) -> appendPage(number, data) }
        saved.pages.keys.forEach { watchRefresh(saved.query, it, generation) }
        failed = saved.failed
        loading = false
        loginRequired = false
        nextScrollFetchAt = saved.cooldown
        gridState.requestScrollToItem(saved.index, saved.offset)
        savedBrowse = null
    }

    fun submit(filter: CatalogQuery) {
        if (filter is CatalogQuery.Browse && filter == query && loading && page == 1) return
        val prior = query
        if (prior is CatalogQuery.Browse && filter is CatalogQuery.Search) {
            savedBrowse = SavedBrowse(prior, pages.toMap(), failed,
                nextScrollFetchAt, gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
        } else if (filter is CatalogQuery.Browse) savedBrowse = null
        gateway.releaseCovers(gateway.returnedCovers(this))
        generation++
        job?.cancel()
        query = filter
        if (filter is CatalogQuery.Browse) browseQuery = filter
        gridState.requestScrollToItem(0)
        resetPages()
        nextScrollFetchAt = 0L
        loading = false
        fetch()
    }

    private suspend fun browsePage(request: CatalogQuery.Browse, page: Int): CatalogPage {
        val key = request to page
        val call = inFlightBrowse.getOrPut(key) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    Result.success(gateway.catalog(request, page))
                } catch (canceled: CancellationException) {
                    throw canceled
                } catch (error: Exception) {
                    Result.failure(error)
                } finally {
                    inFlightBrowse.remove(key)
                }
            }
        }
        return call.await().getOrThrow()
    }

    private suspend fun fetchPage(request: CatalogQuery, page: Int): CatalogPage {
        if (request !is CatalogQuery.Browse) return gateway.catalog(request, page)
        return browsePage(request, page)
    }

    fun refreshRanking() {
        val request = query as? CatalogQuery.Weekly ?: return
        if (loading) return
        if (pages.isEmpty()) {
            fetch()
            return
        }
        val owner = ++generation
        job = scope.launch {
            try {
                val first = gateway.catalog(request, 1)
                if (owner != generation) return@launch
                replacePage(1, first)
                watchRefresh(request, 1, owner)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onError("排行榜刷新失败")
            }
        }
    }

    fun fetch(fromScroll: Boolean = false) {
        if (loading || !hasMore) return
        val requestGeneration = generation
        val request = query
        val folderRevision = gateway.favoriteDirectory.revision
        if (fromScroll && request is CatalogQuery.Browse &&
            (SystemClock.elapsedRealtime() < nextScrollFetchAt || gateway.browseOnCooldown())) return
        loading = true
        failed = false
        loginRequired = false
        job = scope.launch {
            try {
                do {
                    val number = page
                    val result = fetchPage(request, number)
                    if (generation != requestGeneration || number != page || !hasMore) return@launch
                    appendPage(number, result)
                    if (request is CatalogQuery.Favorites && number == 1 &&
                        (request.folder == 0L || result.folders.isNotEmpty())) {
                        gateway.favoriteDirectory.accept(result.folders, folderRevision)
                    }
                    watchRefresh(request, number, requestGeneration)
                    nextScrollFetchAt = 0L
                    if (number == 1 && request is CatalogQuery.Search) {
                        try { onSearch(request) }
                        catch (_: SQLiteException) { onError("搜索记录保存失败") }
                    }
                } while (hasMore && repeatPages > 0 && request !is CatalogQuery.Favorites)
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: FavoriteLoginRequired) {
                if (generation == requestGeneration) {
                    loginRequired = true
                    failed = true
                }
            } catch (error: Exception) {
                if (generation == requestGeneration) {
                    failed = true
                    val failure = (error as? ApiFailure).takeIf { request is CatalogQuery.Browse }
                    if (failure?.retryable == true) nextScrollFetchAt = SystemClock.elapsedRealtime() + 2_000L
                    onError(failure?.userMessage ?: "列表加载失败")
                }
            } finally {
                if (generation == requestGeneration) loading = false
            }
        }
    }
}

internal fun hasNextCatalogPage(result: CatalogPage, received: Long, repeatPages: Int, favorites: Boolean): Boolean =
    result.items.isNotEmpty() && (result.total == null || received < result.total) && (favorites || repeatPages < 3)

internal val catalogOrders = listOf(
    "ua" to "默认", "dd" to "最新", "da" to "最早", "ld" to "最多点赞", "vd" to "最多浏览",
)
private val favoriteOrders = listOf("dd" to "最新", "da" to "最早")

internal fun pikaCatalogOrder(order: String?): String = when (order) {
    "mr", "dd" -> "dd"
    "mv", "vd" -> "vd"
    "tf", "ld" -> "ld"
    "da" -> "da"
    else -> "ua"
}

@Composable
internal fun CatalogScreen(state: CatalogState, gateway: ReaderGateway, canOpen: Boolean,
    onSearch: (() -> Unit)? = null, onReauthenticate: (() -> Unit)? = null, bottomPadding: Dp = 0.dp,
    openingAlbum: Long? = null, statusBarInset: Dp = 0.dp,
    onOpen: (Long, () -> Unit) -> Unit) {
    var showingPika by remember { mutableStateOf(false) }
    if(showingPika) PikaDiscover(gateway,{showingPika=false}) { id ->
        showingPika=false
        onOpen(id) {}
    }
    val weeklyControls = if (onSearch != null) state.weekly else null
    var filterMenu by remember(state) { mutableStateOf<JasmineGlyph?>(null) }
    val search = state.query as? CatalogQuery.Search
    val browse = state.browseQuery
    val favorites = state.query as? CatalogQuery.Favorites
    if (weeklyControls != null) {
        DiscoverWeeklyPanel(weeklyControls, gateway, canOpen, onOpen)
    }

    val blurBackdrop = canBlurBackdrop && filterMenu != null
    val layout = if (blurBackdrop) Modifier.blur(12.dp) else Modifier
    val sortMenu: @Composable (List<Pair<String, String>>, String, (String) -> Unit) -> Unit = { options, order, select ->
        DiscoverFilterMenu(
            JasmineGlyph.SortOrder, "排序方式", options, order,
            expanded = filterMenu == JasmineGlyph.SortOrder,
            onOpen = { filterMenu = JasmineGlyph.SortOrder },
            onDismiss = { filterMenu = null },
            onSelect = select,
        )
    }
    val controls: @Composable () -> Unit = {
        if (favorites == null && onSearch != null) {
            val categoryScroll = rememberScrollState()
            val background = MaterialTheme.colorScheme.surface
            var showCategoryPanel by remember(state) { mutableStateOf(false) }
            val selectedCategory = browse.category.takeIf { state.query is CatalogQuery.Browse }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val panelWidth = maxWidth * 0.85f
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .padding(start = jasmineGutter, end = jasmineGutter - 6.dp),
                    // The search icon's 48 dp target adds 6 dp around its visible button.
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DiscoverControlIcon(JasmineGlyph.CategoryGrid, "选择分类", active = showCategoryPanel) {
                        filterMenu = null
                        showCategoryPanel = !showCategoryPanel
                    }
                    Crossfade(
                        targetState = state.directory == null && !state.directoryFailed,
                        animationSpec = tween(150),
                        modifier = Modifier.weight(1f).drawWithCache {
                            val fadeWidth = 14.dp.toPx().coerceAtMost(size.width)
                            val rtl = layoutDirection == LayoutDirection.Rtl
                            val left = if (rtl) 0f else size.width - fadeWidth
                            val right = left + fadeWidth
                            val tint = background.copy(alpha = 0.93f)
                            val clear = background.copy(alpha = 0f)
                            val fade = Brush.horizontalGradient(
                                colors = if (rtl) listOf(tint, clear) else listOf(clear, tint),
                                startX = left,
                                endX = right,
                            )
                            onDrawWithContent {
                                drawContent()
                                if (categoryScroll.canScrollForward && fadeWidth > 0f) {
                                    drawRect(fade, Offset(left, 0f), Size(fadeWidth, size.height))
                                }
                            }
                        },
                        label = "Category loading",
                    ) { loading ->
                        if (loading) {
                            DiscoverCategorySkeleton()
                        } else if (state.directoryFailed && state.directory?.categories.isNullOrEmpty()) {
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                                JasmineRetryButton("分类", onRetry = state::refreshDirectory)
                            }
                        } else {
                            Row(
                                Modifier.heightIn(min = 48.dp).horizontalScroll(categoryScroll).selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(discoverCategorySpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for ((value, title) in state.directory?.categories.orEmpty()) {
                                    key(value) {
                                        val selected = state.query is CatalogQuery.Browse && browse.category == value
                                        val reveal = remember { BringIntoViewRequester() }
                                        LaunchedEffect(selected) {
                                            if (selected) reveal.bringIntoView()
                                        }
                                        Box(Modifier.bringIntoViewRequester(reveal)) {
                                            DiscoverCategoryTab(categoryId = value, label = title, selected = selected, onClick = {
                                                if (!selected) state.submit(browse.copy(category = value))
                                            })
                                        }
                                    }
                                }
                                if (state.directoryFailed) {
                                    JasmineRetryButton("分类", onRetry = state::refreshDirectory)
                                } else if (state.directoryLoading && !state.directory?.categories.isNullOrEmpty()) {
                                    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 60.dp), contentAlignment = Alignment.Center) {
                                        JasmineLoadingDots("正在刷新分类")
                                    }
                                } else if (state.directory?.categories.isNullOrEmpty()) {
                                    Text("暂无分类")
                                }
                            }
                        }
                    }
                    DiscoverSearchButton(onSearch)
                }
                if (showCategoryPanel) {
                    CategoryPanel(
                        width = panelWidth,
                        categories = state.directory?.categories.orEmpty(),
                        selected = selectedCategory,
                        loading = state.directoryLoading,
                        failed = state.directoryFailed,
                        onRetry = state::refreshDirectory,
                        onDismiss = { showCategoryPanel = false },
                    ) { value ->
                        showCategoryPanel = false
                        if (selectedCategory != value) state.submit(browse.copy(category = value))
                    }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = jasmineGutter), color = MaterialTheme.colorScheme.outlineVariant)
        }

        if (favorites != null) {
            val options = (listOf(0L to "全部收藏") + state.folders).distinctBy { it.first }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    FavoriteFolderTabs(options, favorites.folder, state.folderListState, canOpen) {
                        state.submit(favorites.copy(folder = it))
                    }
                }
                sortMenu(favoriteOrders, favorites.order) { order ->
                    PikaApplication.saveListPreference("favorite_order", order)
                    state.submit(favorites.copy(order = order))
                }
            }
        } else if (search != null) {
            Row(Modifier.fillMaxWidth().padding(start = jasmineGutter, end = jasmineGutter - 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(search.query, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val field = searchFieldLabel(search.field)
                if (field.isNotEmpty()) Text(field, Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                sortMenu(catalogOrders, pikaCatalogOrder(search.order)) { order ->
                    state.submit(search.copy(order = order))
                }
                ShelfIconButton(JasmineGlyph.Close, "清除当前搜索", onClick = state::exitSearch)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = jasmineGutter - 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                sortMenu(catalogOrders, browse.order) { order ->
                    PikaApplication.saveListPreference("browse_order", order)
                    state.submit(browse.copy(order = order))
                }
                Spacer(Modifier.weight(1f))
                if (weeklyControls != null) {
                    DiscoverControlIcon(JasmineGlyph.Star, "排行榜", onClick = weeklyControls::open)
                    DiscoverControlIcon(JasmineGlyph.Discover,"随机、合集与游戏",onClick={showingPika=true})
                }
            }
        }
    }
    if (onSearch != null && favorites == null) {
        val colors = MaterialTheme.colorScheme
        val glassColors = LocalJasmineColors.current.glass
        val scrollingUnderHeader = state.gridState.canScrollBackward
        SubcomposeLayout(layout.fillMaxSize()) { constraints ->
            val header = subcompose("header") {
                val tint = if (canBlurBackdrop) colors.surface.copy(alpha = glassColors.headerAlpha) else colors.surface
                val statusGlass = Modifier.drawWithCache {
                    val statusBottom = statusBarInset.toPx().coerceAtMost(size.height)
                    val fadeBottom = (statusBottom + 8.dp.toPx()).coerceAtMost(size.height)
                    val statusTint = if (scrollingUnderHeader) {
                        colors.background.copy(alpha = glassColors.headerAlpha)
                    } else {
                        colors.background
                    }
                    val protection = Brush.verticalGradient(
                        0f to statusTint.copy(alpha = if (scrollingUnderHeader) 0.86f else 1f),
                        (statusBottom / fadeBottom.coerceAtLeast(1f)) to statusTint,
                        1f to tint,
                        endY = fadeBottom,
                    )
                    onDrawBehind {
                        if (statusBottom > 0f) {
                            drawRect(protection, size = Size(size.width, fadeBottom))
                            drawRect(tint, topLeft = Offset(0f, fadeBottom), size = Size(size.width, size.height - fadeBottom))
                        } else {
                            drawRect(tint)
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().then(statusGlass),
                    color = Color.Transparent,
                    contentColor = colors.onSurface,
                ) {
                    Column(Modifier.padding(top = statusBarInset)) {
                        controls()
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                    }
                }
            }.single().measure(constraints.copy(minHeight = 0))
            val content = subcompose("grid") {
                val topPadding = with(LocalDensity.current) { header.height.toDp() }
                val capture = if (scrollingUnderHeader) topBarBackdrop(topPadding) else Modifier
                CatalogGrid(
                    state, gateway, canOpen, columns = 4, autoLoad = true,
                    modifier = Modifier.fillMaxSize().then(capture), onReauthenticate = onReauthenticate,
                    topPadding = topPadding, bottomPadding = bottomPadding, onOpen = onOpen,
                )
            }.single().measure(constraints)
            layout(constraints.maxWidth, constraints.maxHeight) {
                content.placeRelative(0, 0)
                header.placeRelative(0, 0)
            }
        }
    } else {
        Column(layout) {
            controls()
            CatalogGrid(
                state, gateway, canOpen, columns = 4, autoLoad = false,
                modifier = Modifier.weight(1f), onReauthenticate = onReauthenticate,
                bottomPadding = bottomPadding, openingAlbum = openingAlbum, onOpen = onOpen,
            )
        }
    }
}

@Composable
private fun FavoriteFolderTabs(options: List<Pair<Long, String>>, selected: Long, listState: LazyListState,
    enabled: Boolean, onSelect: (Long) -> Unit,
) {
    LaunchedEffect(selected, options) {
        val index = options.indexOfFirst { it.first == selected }
        if (index >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
    }
    LazyRow(state = listState, modifier = Modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(horizontal = jasmineGutter), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(options, key = { _, item -> item.first }) { _, (id, label) ->
            val active = id == selected
            Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp, max = 190.dp)
                .selectable(active, interactionSource = null, indication = null, enabled = enabled, role = Role.Tab) {
                    if (!active) onSelect(id)
                }.padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun topBarBackdrop(headerHeight: Dp, bottomCorner: Dp = 0.dp): Modifier {
    if (!canBlurBackdrop || headerHeight <= 0.dp) return Modifier
    val content = rememberGraphicsLayer()
    val backdrop = rememberGraphicsLayer()
    val background = MaterialTheme.colorScheme.background
    return Modifier.drawWithCache {
        val clipBottom = headerHeight.toPx().coerceAtMost(size.height)
        val clip = androidx.compose.ui.graphics.Path().apply {
            val corner = CornerRadius(bottomCorner.toPx())
            addRoundRect(androidx.compose.ui.geometry.RoundRect(
                androidx.compose.ui.geometry.Rect(0f, 0f, size.width, clipBottom),
                bottomLeft = corner, bottomRight = corner,
            ))
        }
        val sampleSize = IntSize(size.width.toInt(), minOf(size.height.toInt(), clipBottom.toInt() + 36.dp.roundToPx()))
        val radius = 14.dp.toPx()
        backdrop.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
        onDrawWithContent {
            if (sampleSize.width <= 0 || sampleSize.height <= 0) {
                drawContent()
            } else {
                content.record {
                    drawRect(background)
                    this@onDrawWithContent.drawContent()
                }
                drawLayer(content)
                backdrop.record(size = sampleSize) { drawLayer(content) }
                clipPath(clip) { drawLayer(backdrop) }
            }
        }
    }
}

@Composable
internal fun CatalogGrid(
    state: CatalogState, gateway: ReaderGateway, canOpen: Boolean, columns: Int,
    autoLoad: Boolean, modifier: Modifier = Modifier, horizontalPadding: Dp = jasmineGutter,
    onReauthenticate: (() -> Unit)? = null, bottomPadding: Dp = 0.dp, topPadding: Dp = 0.dp,
    openingAlbum: Long? = null,
    onOpen: (Long, () -> Unit) -> Unit,
) {
    val empty = state.items.isEmpty()
    val weekly = state.query is CatalogQuery.Weekly
    val discover = autoLoad && !weekly
    val listingAlpha = animateFloatAsState(if (empty) 0f else 1f, tween(150), label = "Catalog reveal")
    if (empty) {
        if (!state.failed && (state.loading || (discover && state.hasMore))) {
            CatalogGridSkeleton(columns, modifier, horizontalPadding, topPadding, bottomPadding)
            return
        }
        Box(modifier.fillMaxWidth().fillMaxHeight().padding(top = topPadding, bottom = bottomPadding), contentAlignment = Alignment.Center) {
            if (discover && state.failed && !state.loginRequired) {
                JasmineRetryIcon("列表加载失败，点击重试") { state.fetch() }
            } else {
                CatalogLoadStatus(state, onReauthenticate)
            }
        }
        return
    }
    val boundCovers = remember(state, state.query) { mutableMapOf<Long, Bitmap>() }
    val returned = remember(state, state.query) { gateway.returnedCovers(state) }
    val pagingScroll = remember(state, state.query) {
        object : NestedScrollConnection {
            private var scrolledForward = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    scrolledForward = available.y < 0f
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val shouldCheck = scrolledForward
                scrolledForward = false
                if (shouldCheck && state.items.isNotEmpty()) {
                    val lastVisible = state.gridState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index }
                    if (lastVisible != null && lastVisible >= state.items.size - 8 && !(weekly && state.failed)) {
                        state.fetch(fromScroll = true)
                    }
                }
                return Velocity.Zero
            }
        }
    }
    // The visible cards have taken their bitmap references by the first completed layout.
    val gridModifier = modifier.fillMaxWidth().graphicsLayer { alpha = listingAlpha.value }
        .onGloballyPositioned { if (returned?.images?.isNotEmpty() == true) gateway.releaseCovers(returned) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state.gridState,
        modifier = if (autoLoad) gridModifier.nestedScroll(pagingScroll) else gridModifier,
        contentPadding = PaddingValues(start = horizontalPadding, end = horizontalPadding, top = topPadding + 4.dp, bottom = 18.dp + bottomPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(state.items, key = CatalogItem::id, contentType = { "cover" }) { item ->
            val onImage: (Bitmap?) -> Unit = remember(state, state.query, item.id) {
                { bitmap -> if (bitmap == null) boundCovers.remove(item.id) else boundCovers[item.id] = bitmap }
            }
            CatalogTile(item, gateway, canOpen, openingAlbum == item.id,
                returnedImage = returned?.images?.get(item.id), onImage = onImage) {
                onOpen(item.id) {
                    val visibleCovers = mutableMapOf<Long, Bitmap>()
                    for (visible in state.gridState.layoutInfo.visibleItemsInfo) {
                        val id = visible.key as? Long ?: continue
                        boundCovers[id]?.let { visibleCovers[id] = it }
                    }
                    gateway.retainCovers(state, visibleCovers)
                }
            }
        }
        val retryFooter = state.failed && (!autoLoad || weekly)
        if (state.loading || state.hasMore || retryFooter) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().heightIn(min = 60.dp), contentAlignment = Alignment.Center) {
                    if (discover) {
                        if (state.loading) JasmineLoadingDots("正在加载下一页列表", 24.dp)
                    } else if (state.loading || !autoLoad || retryFooter) {
                        CatalogLoadStatus(state, onReauthenticate)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CatalogGridSkeleton(
    columns: Int, modifier: Modifier, horizontal: Dp, top: Dp, bottom: Dp,
    description: String = "正在加载作品",
) {
    val titleHeight = with(LocalDensity.current) { 18.sp.toDp() }
    JasmineLoadingSurface(description, modifier.fillMaxSize()
        .padding(start = horizontal, end = horizontal, top = top + 4.dp, bottom = bottom + 18.dp)) { brush ->
        val gap = 8.dp.toPx()
        val coverWidth = ((size.width - gap * (columns - 1)) / columns).coerceAtLeast(0f)
        val coverHeight = coverWidth / 0.79f
        val rowHeight = coverHeight + (20.dp + titleHeight).toPx()
        val titleTop = coverHeight + 6.dp.toPx() + (titleHeight.toPx() - 8.dp.toPx()) / 2
        clipRect {
            for (row in 0 until 4) {
                val y = row * rowHeight
                if (y >= size.height) break
                for (column in 0 until columns) {
                    val x = column * (coverWidth + gap)
                    drawRoundRect(brush, Offset(x, y), Size(coverWidth, coverHeight), CornerRadius(CoverFormat.Grid.radius.toPx()))
                    drawRoundRect(brush, Offset(x, y + titleTop), Size(coverWidth * 0.64f, 8.dp.toPx()), CornerRadius(4.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun CatalogLoadStatus(state: CatalogState, onReauthenticate: (() -> Unit)?) {
    when {
        state.loading -> JasmineLoadingDots("正在加载下一页列表")
        state.loginRequired && onReauthenticate != null -> {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("收藏需要重新登录", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onReauthenticate) { Text("重新登录") }
            }
        }
        state.failed -> JasmineRetryButton("列表", onRetry = { state.fetch() })
        state.items.isEmpty() -> Text("暂无结果", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> TextButton(onClick = { state.fetch() }) { Text("加载下一页") }
    }
}

@Composable
internal fun CatalogTile(
    item: CatalogItem, gateway: ReaderGateway, enabled: Boolean, opening: Boolean,
    modifier: Modifier = Modifier, returnedImage: Bitmap? = null, onImage: ((Bitmap?) -> Unit)? = null,
    onOpen: () -> Unit,
) {
    Column(modifier.clickable(interactionSource = null, indication = null, enabled = enabled,
        role = Role.Button, onClickLabel = "查看作品详情", onClick = onOpen)) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(0.79f)) {
            BookCover(item.id, gateway, Modifier.matchParentSize(), fadeIn = true,
                size = IntSize(constraints.maxWidth, constraints.maxHeight), returnedImage = returnedImage, onImage = onImage)
            if (opening && loadingHasWaited(150)) {
                Box(Modifier.matchParentSize().background(FixedColors.black.copy(alpha = 0.16f), RoundedCornerShape(CoverFormat.Grid.radius)),
                    contentAlignment = Alignment.Center) {
                    JasmineLoadingDots("正在打开${item.title}", 24.dp, delayMillis = 0)
                }
            }
        }
        Text(item.title, Modifier.fillMaxWidth().padding(top = 6.dp), style = MaterialTheme.typography.labelLarge,
            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (item.author.isNotBlank()) Text(item.author, Modifier.fillMaxWidth().padding(top = 2.dp),
            style = MaterialTheme.typography.bodySmall, fontSize = 11.sp, lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
