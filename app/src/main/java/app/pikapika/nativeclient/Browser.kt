package app.pikapika.nativeclient

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val sorts =
    linkedMapOf(
        "newest" to "最新",
        "default" to "默认",
        "oldest" to "最早",
        "most_liked" to "最多点赞",
        "most_viewed" to "最多浏览",
    )

@Composable
internal fun Browser(api: Library, logout: () -> Unit) {
    val store = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("reading", 0)
    var extra by remember { mutableStateOf<ExtraPage?>(null) }
    var localShelf by remember { mutableStateOf(false) }
    var favourites by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(MainTab.Discover) }
    var query by remember { mutableStateOf<Query?>(null) }
    var book by remember { mutableStateOf<Book?>(null) }
    var chapter by remember { mutableStateOf<Chapter?>(null) }
    var categories by remember { mutableStateOf<List<Category>?>(null) }
    var categoryAttempt by remember { mutableIntStateOf(0) }
    var categoryError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api, categoryAttempt) {
        try {
            categoryError = null
            categories = api.categories()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            categoryError = e.message ?: "分类加载失败"
        }
    }
    var discovery by remember { mutableStateOf(Query()) }
    var showCategories by remember { mutableStateOf(false) }
    val discovered = remember(discovery) { Pages<Book>() }
    val results = remember(query) { Pages<Book>() }
    val chapters = remember(book?.id) { Pages<Chapter>() }
    val positions = rememberSaveableStateHolder()
    fun back() {
        when {
            chapter != null -> chapter = null
            book != null -> {
                book = null
                positions.removeState("detail")
            }
            query != null -> {
                query = null
                positions.removeState("results")
            }
            extra != null -> extra = null
            localShelf -> localShelf = false
            favourites -> favourites = false
            else -> tab = MainTab.Discover
        }
    }
    fun open(q: Query) {
        positions.removeState("results")
        query = q
    }
    val canBack =
        localShelf ||
            extra != null ||
            favourites ||
            chapter != null ||
            book != null ||
            query != null
    BackHandler(enabled = canBack || tab != MainTab.Discover) { back() }
    val title =
        chapter?.name
            ?: book?.title
            ?: query?.let { it.keyword ?: it.category ?: "全部漫画" }
            ?: if (favourites) "账号收藏" else tab.label
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp)
                .heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canBack)
                IconButton(
                    onClick = { back() },
                    modifier = Modifier.semantics { contentDescription = "返回" },
                ) {
                    JasmineIcon(JasmineGlyph.Back)
                }
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val selectedBook = book
            val selectedChapter = chapter
            val selectedQuery = query
            when {
                selectedChapter != null && selectedBook != null ->
                    key(selectedBook.id, selectedChapter.order) {
                        Reader(api, selectedBook, selectedChapter, store) { chapter = it }
                    }
                selectedBook != null ->
                    positions.SaveableStateProvider("detail") {
                        key(selectedBook.id) {
                            DetailScreen(
                                api,
                                selectedBook,
                                chapters,
                                { book = it },
                                { q ->
                                    book = null
                                    open(q)
                                },
                            ) {
                                chapter = it
                            }
                        }
                    }
                selectedQuery != null ->
                    key(selectedQuery) {
                        positions.SaveableStateProvider("results") {
                            ResultScreen(
                                api,
                                selectedQuery,
                                results,
                                categories.orEmpty(),
                                ::open,
                            ) {
                                book = it
                            }
                        }
                    }
                extra != null -> RemoteScreen(api, extra!!, { book = it }, { extra = null })
                localShelf ->
                    LocalShelf(
                        api,
                        { book = it },
                        { open(Query(category = it, field = "t")) },
                        { localShelf = false },
                    )
                favourites -> {
                    val feed = remember { Pages<Book>() }
                    val scope = rememberCoroutineScope()
                    LaunchedEffect(feed) { feed.next(api::favourites) }
                    LazyColumn {
                        items(feed.items) { item ->
                            TextButton(onClick = { book = item }) { Text(item.title) }
                        }
                        item { More(feed) { scope.launch { feed.next(api::favourites) } } }
                    }
                }
                tab == MainTab.Library ->
                    Column(Modifier.padding(horizontal = 18.dp)) {
                        Row {
                            TextButton(onClick = { favourites = true }) { Text("账号收藏") }
                            TextButton(onClick = { localShelf = true }) { Text("本地收藏") }
                        }
                        DownloadShelf(embedded = true) { tab = MainTab.Discover }
                    }
                tab == MainTab.History ->
                    Column(Modifier.padding(horizontal = 18.dp)) {
                        History(store) { h ->
                            book = Book(h.getString("id"), h.getString("title"), "", null)
                            chapter =
                                Chapter(h.getString("ep"), h.getString("name"), h.getLong("order"))
                        }
                    }
                tab == MainTab.Settings ->
                    Settings(
                        account = {
                            SettingsGroup("账号") {
                                ShelfRow("账号资料", JasmineGlyph.Account) {
                                    extra = ExtraPage("account", "账号资料")
                                }
                                ShelfRow("退出登录", JasmineGlyph.Lock, logout)
                            }
                        }
                    ) {
                        tab = MainTab.Discover
                    }
                else ->
                    key(discovery) {
                        positions.SaveableStateProvider("home") {
                            ResultScreen(
                                api,
                                discovery,
                                discovered,
                                categories.orEmpty(),
                                { q ->
                                    if (q.keyword != null) open(q)
                                    else {
                                        positions.removeState("home")
                                        discovery = q
                                    }
                                },
                                discoverControls = {
                                    Row(Modifier.padding(horizontal = 12.dp)) {
                                        TextButton(onClick = { showCategories = true }) {
                                            Text(discovery.category ?: "全部分类")
                                        }
                                        Picker("发现栏目", listOf("随机", "排行", "推荐", "游戏")) {
                                            extra =
                                                ExtraPage(
                                                    listOf(
                                                        "random",
                                                        "ranking",
                                                        "collections",
                                                        "games",
                                                    )[it],
                                                    listOf("随机", "排行", "推荐", "游戏")[it],
                                                )
                                        }
                                    }
                                },
                            ) {
                                book = it
                            }
                        }
                    }
            }
        }
        if (showCategories)
            AlertDialog(
                onDismissRequest = { showCategories = false },
                title = { Text("选择分类") },
                text = {
                    Box(Modifier.heightIn(max = 420.dp)) {
                        Categories(api, categories, categoryError, { categoryAttempt++ }) { q ->
                            showCategories = false
                            if (q.keyword != null) open(q)
                            else {
                                if (discovery != q) positions.removeState("home")
                                discovery = q
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showCategories = false }) { Text("关闭") } },
            )
        if (!canBack) MainNavigation(tab) { tab = it }
    }
}

@Composable
private fun ShelfRow(label: String, icon: JasmineGlyph, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        JasmineIcon(icon)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        JasmineIcon(JasmineGlyph.Next, Modifier.size(18.dp))
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SearchBox(initial: String, submit: (String) -> Unit) {
    var text by rememberSaveable(initial) { mutableStateOf(initial) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        SearchInput(text, { text = it }) {
            if (text.isNotBlank()) {
                keyboard?.hide()
                submit(text.trim())
            }
        }
    }
}

@Composable
internal fun CoverImage(cover: Cover?, modifier: Modifier) {
    val bitmap by
        produceState<Bitmap?>(null, cover) {
            value = null
            if (cover != null)
                try {
                    value = Covers.load(cover)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    /* The title and navigation remain available. */
                }
        }
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
internal fun Notice(error: String, retry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(error, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = retry) { Text("重试") }
    }
}

@Composable
private fun Categories(
    api: Library,
    categories: List<Category>?,
    error: String?,
    retry: () -> Unit,
    open: (Query) -> Unit,
) {
    val appPrefs =
        androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("settings", 0)
    val blocked = preference(appPrefs, "hideCategories", "").lines().map { it.trim() }.toSet()
    val order = preference(appPrefs, "categoryOrder", "").lines().map { it.trim() }
    val visibleCategories =
        categories
            ?.filterNot { it.name in blocked }
            ?.sortedBy { order.indexOf(it.name).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    val columnPreference =
        preference(
            androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("settings", 0),
            "columns",
            "自动",
        )
    Column {
        var keywords by remember { mutableStateOf(emptyList<String>()) }
        var showing by remember { mutableStateOf(false) }
        var hotError by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        TextButton(
            onClick = {
                scope.launch {
                    try {
                        val data = api.extra("keywords") as org.json.JSONArray
                        keywords = List(data.length()) { data.getString(it) }
                        showing = true
                        hotError = ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        hotError = e.message.orEmpty()
                    }
                }
            }
        ) {
            Text("热门搜索")
        }
        if (hotError.isNotEmpty()) Text(hotError)
        if (showing)
            AlertDialog(
                onDismissRequest = { showing = false },
                title = { Text("热门搜索") },
                text = {
                    LazyColumn {
                        items(keywords) { word ->
                            TextButton(
                                onClick = {
                                    showing = false
                                    open(Query(keyword = word))
                                }
                            ) {
                                Text(word)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showing = false }) { Text("关闭") } },
            )
        TextButton(onClick = { open(Query()) }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text("全部漫画")
        }
        when {
            error != null -> Notice(error, retry)
            categories == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            visibleCategories.isNullOrEmpty() -> Text("暂无分类", Modifier.padding(16.dp))
            else ->
                LazyVerticalGrid(
                    columns =
                        columnPreference.toIntOrNull()?.let { GridCells.Fixed(it.coerceIn(2, 5)) }
                            ?: GridCells.Adaptive(
                                (108 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
                            ),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visibleCategories.orEmpty(), key = { it.name }) { category ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                open(Query(category = category.name))
                            }
                        ) {
                            CoverImage(category.cover, Modifier.fillMaxWidth().height(64.dp))
                            Text(
                                category.name,
                                Modifier.padding(4.dp),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
        }
    }
}

@Composable
internal fun Picker(label: String, choices: List<String>, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text(label) }
        DropdownMenu(
            expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 360.dp),
        ) {
            choices.forEachIndexed { index, name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        expanded = false
                        select(index)
                    },
                )
            }
        }
    }
}

@Composable
private fun <T> More(pages: Pages<T>, load: () -> Unit) {
    when {
        pages.error != null -> Notice(pages.error!!, load)
        pages.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
        pages.page > 0 && pages.items.isEmpty() -> Text("暂无结果", Modifier.padding(16.dp))
        pages.more ->
            TextButton(onClick = load, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
    }
}

@Composable
private fun ResultScreen(
    api: Library,
    q: Query,
    pages: Pages<Book>,
    categories: List<Category>,
    open: (Query) -> Unit,
    discoverControls: (@Composable () -> Unit)? = null,
    select: (Book) -> Unit,
) {
    val hidden =
        preference(
                androidx.compose.ui.platform.LocalContext.current.getSharedPreferences(
                    "settings",
                    0,
                ),
                "hidden",
                "",
            )
            .lines()
            .filter { it.isNotBlank() }
    val scope = rememberCoroutineScope()
    suspend fun load() = pages.next { api.books(q, it) }
    LaunchedEffect(pages) { if (pages.page == 0) load() }
    Column {
        discoverControls?.invoke()
        SearchBox(q.keyword.orEmpty()) {
            open(
                Query(
                    category = if (q.field == "c") q.category else null,
                    keyword = it,
                    sort = q.sort,
                )
            )
        }
        Row {
            Picker("排序 · ${sorts[q.sort]}", sorts.values.toList()) {
                open(q.copy(sort = sorts.keys.elementAt(it)))
            }
            if (q.keyword != null)
                Picker(q.category ?: "全部分类", listOf("全部分类") + categories.map { it.name }) {
                    open(q.copy(category = categories.getOrNull(it - 1)?.name))
                }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(105.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(pages.items.filterNot { b -> hidden.any { b.title.contains(it, true) } }) { comic
                ->
                Card(
                    onClick = { select(comic) },
                    shape = RoundedCornerShape(8.dp),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.background
                        ),
                ) {
                    CoverImage(comic.cover, Modifier.fillMaxWidth().aspectRatio(0.79f))
                    Column(
                        Modifier.padding(top = 6.dp, bottom = 3.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            comic.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (comic.author.isNotBlank())
                            Text(
                                comic.author,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { More(pages) { scope.launch { load() } } }
        }
    }
}

@Composable
private fun DetailScreen(
    api: Library,
    comic: Book,
    chapters: Pages<Chapter>,
    openBook: (Book) -> Unit,
    filter: (Query) -> Unit,
    select: (Chapter) -> Unit,
) {
    var extra by remember { mutableStateOf<ExtraPage?>(null) }
    val explore: (ExtraPage) -> Unit = { extra = it }
    if (extra != null) {
        RemoteScreen(api, extra!!, openBook) { extra = null }
        return
    }
    var detail by remember { mutableStateOf<Details?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var choosing by remember { mutableStateOf(false) }
    val chosen = remember { mutableStateListOf<Chapter>() }
    var queued by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(comic, attempt) {
        try {
            error = null
            detail = api.details(comic.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "详情加载失败"
        }
    }
    suspend fun load() = chapters.next { api.chapters(comic.id, it) }
    LaunchedEffect(chapters) { if (chapters.page == 0) load() }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                CoverImage(detail?.book?.cover ?: comic.cover, Modifier.size(108.dp, 144.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        comic.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (comic.author.isNotBlank())
                        Text(comic.author, style = MaterialTheme.typography.bodyMedium)
                    detail
                        ?.tags
                        ?.takeIf { it.isNotEmpty() }
                        ?.let {
                            Text(
                                it.joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                }
            }
        }
        item {
            error?.let { Notice(it) { attempt++ } }
                ?: detail?.let { Text(it.description) }
                ?: LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        item {
            val pref =
                androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("reading", 0)
            pref.getString("book:" + comic.id, null)?.let { raw ->
                val h = org.json.JSONObject(raw)
                TextButton(
                    onClick = {
                        select(Chapter(h.getString("ep"), h.getString("name"), h.getLong("order")))
                    }
                ) {
                    Text("继续阅读 · 第" + (h.getInt("page") + 1) + "页")
                }
            }
        }
        item {
            detail?.let { current ->
                TextButton(
                    enabled = !writing && error == null,
                    onClick = {
                        writing = true
                        scope.launch {
                            try {
                                detail = current.copy(favourite = api.toggleFavourite(comic.id))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = "收藏结果未确认，请刷新详情"
                            } finally {
                                writing = false
                            }
                        }
                    },
                ) {
                    Text(if (current.favourite) "取消收藏" else "加入收藏")
                }
            }
        }
        item {
            if (detail != null)
                Row {
                    TextButton(
                        onClick = {
                            choosing = !choosing
                            chosen.clear()
                            queued = false
                        }
                    ) {
                        Text(if (choosing) "取消选择" else "下载章节")
                    }
                    if (choosing)
                        TextButton(
                            enabled = chosen.isNotEmpty(),
                            onClick = {
                                Downloads.add(
                                    context,
                                    comic,
                                    chosen.toList(),
                                    context
                                        .getSharedPreferences("reading", 0)
                                        .getString("quality", "original") ?: "original",
                                )
                                chosen.clear()
                                choosing = false
                                queued = true
                            },
                        ) {
                            Text("加入下载 (" + chosen.size + ")")
                        }
                }
            if (queued) Text("已加入下载列表")
        }
        item {
            Row {
                TextButton(onClick = { explore(ExtraPage("comments", "漫画评论", comic.id)) }) {
                    Text("评论")
                }
                TextButton(onClick = { explore(ExtraPage("recommendations", "相关推荐", comic.id)) }) {
                    Text("相关推荐")
                }
                TextButton(
                    enabled = !writing,
                    onClick = {
                        writing = true
                        scope.launch {
                            try {
                                api.extra("like_comic", "id" to comic.id)
                                attempt++
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message
                            } finally {
                                writing = false
                            }
                        }
                    },
                ) {
                    Text(if (detail?.liked == true) "取消点赞" else "点赞")
                }
            }
        }
        item {
            detail?.let { info ->
                if (info.book.author.isNotBlank())
                    TextButton(
                        onClick = { filter(Query(category = info.book.author, field = "a")) }
                    ) {
                        Text("查看作者作品")
                    }
                if (info.tags.isNotEmpty())
                    Picker("按标签浏览", info.tags) { i ->
                        filter(Query(category = info.tags[i], field = "t"))
                    }
                if (info.creator.isNotBlank())
                    TextButton(onClick = { filter(Query(category = info.creator, field = "ca")) }) {
                        Text("查看上传者作品")
                    }
                if (info.team.isNotBlank())
                    TextButton(onClick = { filter(Query(category = info.team, field = "ct")) }) {
                        Text("汉化组 · " + info.team)
                    }
                ShelfActions(info)
            }
        }
        item { Text("章节", style = MaterialTheme.typography.titleLarge) }
        items(chapters.items) { chapter ->
            if (choosing)
                Row(
                    Modifier.fillMaxWidth()
                        .semantics { contentDescription = "选择下载章节：" + chapter.name }
                        .clickable { if (!chosen.remove(chapter)) chosen.add(chapter) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = chapter in chosen, onCheckedChange = null)
                    Text(chapter.name)
                }
            else ShelfRow(chapter.name, JasmineGlyph.Book) { select(chapter) }
        }
        item { More(chapters) { scope.launch { load() } } }
    }
}
