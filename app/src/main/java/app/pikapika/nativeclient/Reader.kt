package app.pikapika.nativeclient

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun Reader(
    api: Library?,
    comic: Book,
    chapter: Chapter,
    store: android.content.SharedPreferences,
    local: List<Download> = emptyList(),
    select: (Chapter) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val saved = local.firstOrNull { it.chapter.id == chapter.id }
    val recordKey = "book:" + comic.id
    var index by rememberSaveable {
        mutableIntStateOf(
            store
                .getString(recordKey, null)
                ?.let { org.json.JSONObject(it) }
                ?.takeIf { it.getLong("order") == chapter.order }
                ?.getInt("page") ?: 0
        )
    }
    var quality by remember { mutableStateOf(store.getString("quality", "original") ?: "original") }
    var images by remember { mutableStateOf(emptyList<Cover>()) }
    var directory by remember { mutableStateOf(emptyList<Chapter>()) }
    var partner by remember { mutableStateOf<Bitmap?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(quality, retry) {
        error = null
        bitmap = null
        images = emptyList()
        if (saved != null) {
            directory = local.map { it.chapter }.sortedBy { it.order }
            index = index.coerceIn(0, saved.count - 1)
            return@LaunchedEffect
        }
        try {
            checkNotNull(api)
            if (directory.isEmpty()) {
                val all = mutableListOf<Chapter>()
                var page = 1
                do {
                    val result = api.chapters(comic.id, page)
                    all.addAll(result.items)
                    page++
                } while (page <= result.pages)
                directory = all.sortedBy { it.order }
            }
            val loaded = api.pictures(comic.id, chapter, quality)
            check(loaded.isNotEmpty()) { "章节暂无图片" }
            index = index.coerceIn(0, loaded.lastIndex)
            images = loaded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        }
    }
    val count = saved?.count ?: images.size
    val settings = context.getSharedPreferences("settings", 0)
    val mode = preference(settings, "readerMode", "分页")
    val reverse = preference(settings, "direction", "从左到右") == "从右到左"
    var fullscreen by remember { mutableStateOf(settings.getString("autoFull", "关闭") == "开启") }
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(fullscreen) {
        val activity = context as? android.app.Activity
        val controller =
            activity?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, view) }
        if (fullscreen) controller?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose {
            if (fullscreen)
                controller?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }
    fun savePage(position: Int) {
        val record =
            org.json
                .JSONObject()
                .put("id", comic.id)
                .put("title", comic.title)
                .put("ep", chapter.id)
                .put("name", chapter.name)
                .put("order", chapter.order)
                .put("page", position)
                .put("time", System.currentTimeMillis())
        store.edit().putString(recordKey, record.toString()).apply()
    }
    suspend fun loadPage(position: Int): Bitmap =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val file =
                saved?.let { java.io.File(Downloads.directory(context, it.key), "$position.img") }
            val bytes =
                if (file == null) {
                    val m = images[position]
                    NativeCore.cover(m.server, m.path)
                } else null
            fun decode(options: android.graphics.BitmapFactory.Options): Bitmap? =
                if (file != null) android.graphics.BitmapFactory.decodeFile(file.path, options)
                else android.graphics.BitmapFactory.decodeByteArray(bytes!!, 0, bytes.size, options)
            val options =
                android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            decode(options)
            check(options.outWidth > 0 && options.outHeight > 0) { "图片解码失败" }
            var sample = 1
            while (
                options.outWidth.toLong() * options.outHeight / (sample.toLong() * sample) >
                    4_000_000 || maxOf(options.outWidth, options.outHeight) / sample > 8192
            ) sample *= 2
            options.inSampleSize = sample
            options.inJustDecodeBounds = false
            decode(options) ?: error("图片解码失败")
        }
    LaunchedEffect(images, index, retry, saved, mode) {
        if (index !in 0 until count || mode == "连续滚动") return@LaunchedEffect
        bitmap = null
        error = null
        try {
            partner = null
            bitmap = loadPage(index)
            if (mode == "双页" && index + 1 < count) partner = loadPage(index + 1)
            savePage(index)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        }
    }
    val scroll = key(quality, mode, count) { rememberLazyListState(index) }
    val scope = rememberCoroutineScope()
    fun jump(i: Int) {
        if (i !in 0 until count) return
        index = i
        if (mode == "连续滚动") scope.launch { scroll.scrollToItem(i) }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val qualities = mapOf("original" to "原图", "high" to "高", "medium" to "中", "low" to "低")
    val paper =
        when (settings.getString("paper", "随主题")) {
            "黑色" -> androidx.compose.ui.graphics.Color.Black
            "白色" -> androidx.compose.ui.graphics.Color.White
            "护眼色" -> androidx.compose.ui.graphics.Color(0xFFE4EAD7)
            else -> MaterialTheme.colorScheme.surface
        }
    Column(
        Modifier.fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                if (
                    settings.getString("volume", "开启") == "关闭" ||
                        event.key !in listOf(Key.VolumeDown, Key.VolumeUp)
                )
                    false
                else {
                    if (event.type == KeyEventType.KeyDown)
                        jump(index + if (event.key == Key.VolumeDown) 1 else -1)
                    true
                }
            }
            .focusable()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (saved == null)
                Picker("画质 · " + qualities[quality], qualities.values.toList()) {
                    quality = qualities.keys.elementAt(it)
                    store.edit().putString("quality", quality).apply()
                }
            TextButton(onClick = { fullscreen = !fullscreen }) {
                Text(if (fullscreen) "退出全屏" else "全屏")
            }
            if (count > 0) Text("第 " + (index + 1) + " / " + count + " 页")
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().background(paper),
            contentAlignment = Alignment.Center,
        ) {
            val shown = bitmap
            when {
                error != null -> Notice(error!!) { retry++ }
                mode == "连续滚动" && count > 0 -> {
                    LaunchedEffect(scroll, count) {
                        snapshotFlow { scroll.firstVisibleItemIndex }
                            .collect { n ->
                                index = n
                                savePage(n)
                            }
                    }
                    LazyColumn(state = scroll) {
                        items(count) { n ->
                            var page by remember(images, saved) { mutableStateOf<Bitmap?>(null) }
                            var failure by remember { mutableStateOf<String?>(null) }
                            var again by remember { mutableIntStateOf(0) }
                            LaunchedEffect(images, saved, again) {
                                try {
                                    failure = null
                                    page = loadPage(n)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    failure = e.message
                                }
                            }
                            val img = page
                            if (failure != null) Notice(failure!!) { again++ }
                            else if (img != null)
                                Image(
                                    img.asImageBitmap(),
                                    "漫画正文第" + (n + 1) + "页",
                                    Modifier.fillMaxWidth()
                                        .aspectRatio(img.width.toFloat() / img.height),
                                )
                            else
                                Box(
                                    Modifier.fillMaxWidth().height(350.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator()
                                }
                        }
                    }
                }
                mode == "双页" && shown != null ->
                    Row(Modifier.fillMaxSize()) {
                        val pair = listOfNotNull(shown, partner)
                        (if (reverse) pair.reversed() else pair).forEach { img ->
                            Image(img.asImageBitmap(), "双页正文", Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                shown != null ->
                    key(index) {
                        var zoom by remember { mutableFloatStateOf(1f) }
                        var pan by remember { mutableStateOf(Offset.Zero) }
                        var drag by remember { mutableFloatStateOf(0f) }
                        Image(
                            shown.asImageBitmap(),
                            "漫画正文第" + (index + 1) + "页",
                            Modifier.fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            zoom =
                                                if (zoom > 1f) 1f
                                                else
                                                    (settings
                                                        .getString("zoom", "2")
                                                        ?.toFloatOrNull() ?: 2f)
                                            pan = Offset.Zero
                                        }
                                    )
                                }
                                .pointerInput(index, reverse) {
                                    detectTransformGestures { _, delta, factor, _ ->
                                        zoom = (zoom * factor).coerceIn(1f, 4f)
                                        if (zoom > 1f) pan += delta
                                        else {
                                            pan = Offset.Zero
                                            drag += delta.x
                                            if (kotlin.math.abs(drag) > size.width * .24f) {
                                                jump(index + if ((drag < 0) xor reverse) 1 else -1)
                                                drag = 0f
                                            }
                                        }
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = zoom
                                    scaleY = zoom
                                    translationX = pan.x
                                    translationY = pan.y
                                },
                        )
                    }
                else -> CircularProgressIndicator()
            }
        }
        if (count > 1)
            Slider(
                value = index.toFloat(),
                onValueChange = { jump(it.toInt()) },
                valueRange = 0f..(count - 1).toFloat(),
            )
        val ep = directory.indexOfFirst { it.order == chapter.order }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(enabled = ep > 0, onClick = { select(directory[ep - 1]) }) { Text("上一章") }
            TextButton(
                enabled = index > 0,
                onClick = { jump((index - if (mode == "双页") 2 else 1).coerceAtLeast(0)) },
            ) {
                Text("上一页")
            }
            TextButton(
                enabled = index < count - 1,
                onClick = { jump((index + if (mode == "双页") 2 else 1).coerceAtMost(count - 1)) },
            ) {
                Text("下一页")
            }
            TextButton(
                enabled = ep >= 0 && ep < directory.lastIndex,
                onClick = { select(directory[ep + 1]) },
            ) {
                Text("下一章")
            }
        }
    }
}
