package app.pikapika.nativeclient

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun preference(p: SharedPreferences, key: String, fallback: String): String {
    var value by remember(p, key) { mutableStateOf(p.getString(key, fallback) ?: fallback) }
    DisposableEffect(p, key) {
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
                if (k == key) value = p.getString(key, fallback) ?: fallback
            }
        p.registerOnSharedPreferenceChangeListener(listener)
        onDispose { p.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}

@Composable
internal fun Settings(account: (@Composable () -> Unit)? = null, exit: () -> Unit) {
    BackHandler(enabled = account == null, onBack = exit)
    val c = LocalContext.current
    val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val r = c.getSharedPreferences("reading", Context.MODE_PRIVATE)
    val scope = rememberCoroutineScope()
    var apiIp by remember { mutableStateOf(p.getString("apiIp", "").orEmpty()) }
    var imageIp by remember { mutableStateOf(p.getString("imageIp", "").orEmpty()) }
    var proxy by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val storage = remember { PrivatePreferences(c) }
    LaunchedEffect(Unit) { proxy = storage.load("proxy").orEmpty() }
    LazyColumn(
        Modifier.fillMaxSize()
            .then(if (account == null) Modifier.safeDrawingPadding() else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            if (account == null) {
                TextButton(onClick = exit) { Text("返回") }
                Text("设置", style = MaterialTheme.typography.headlineMedium)
            } else account()
        }
        item {
            val themes = listOf("跟随系统", "浅色", "深色")
            Picker("主题 · " + preference(p, "theme", themes.first()), themes) {
                p.edit().putString("theme", themes[it]).apply()
            }
        }
        item {
            var custom by remember { mutableStateOf(false) }
            TextButton(onClick = { custom = true }) {
                Text("自定义主题色 · " + preference(p, "accent", "#F48FB1"))
            }
            if (custom)
                FormDialog("主题色", listOf("#RRGGBB"), { custom = false }) { v ->
                    require(v[0].matches(Regex("#[0-9A-Fa-f]{6}"))) { "颜色格式应为 #RRGGBB" }
                    p.edit().putString("accent", v[0]).apply()
                    custom = false
                }
        }
        item {
            val rates = listOf("系统默认", "最高刷新率")
            Picker("显示刷新率 · " + preference(p, "refresh", rates.first()), rates) {
                p.edit().putString("refresh", rates[it]).apply()
            }
            val options = listOf("随系统", "横屏", "竖屏")
            Picker("屏幕方向 · " + preference(p, "orientation", "随系统"), options) {
                p.edit().putString("orientation", options[it]).apply()
            }
            val toggle = listOf("关闭", "开启")
            Picker("防截屏 · " + preference(p, "secure", "关闭"), toggle) {
                p.edit().putString("secure", toggle[it]).apply()
            }
            Picker("应用锁 · " + preference(p, "lock", "关闭"), toggle) {
                if (
                    it == 0 ||
                        c.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
                )
                    p.edit().putString("lock", toggle[it]).apply()
                else message = "请先在系统设置中配置锁屏凭据"
            }
            val delays = listOf("0", "30", "60", "300")
            Picker("后台锁定等待秒数 · " + preference(p, "lockDelay", "0"), delays) {
                p.edit().putString("lockDelay", delays[it]).apply()
            }
        }
        item {
            val sizes = listOf("随系统", "小", "中", "大", "特大")
            Picker("字体大小 · " + preference(p, "fontScale", sizes.first()), sizes) {
                p.edit().putString("fontScale", sizes[it]).apply()
            }
            val options = listOf("开启", "关闭")
            Picker("音量键翻页 · " + preference(p, "volume", "开启"), options) {
                p.edit().putString("volume", options[it]).apply()
            }
            Picker("自动全屏 · " + preference(p, "autoFull", "关闭"), options) {
                p.edit().putString("autoFull", options[it]).apply()
            }
            val scales = listOf("1.5", "2", "3", "4")
            Picker("双击缩放倍数 · " + preference(p, "zoom", "2"), scales) {
                p.edit().putString("zoom", scales[it]).apply()
            }
            val colors = listOf("随主题", "黑色", "白色", "护眼色")
            Picker("阅读背景 · " + preference(p, "paper", colors.first()), colors) {
                p.edit().putString("paper", colors[it]).apply()
            }
        }
        item {
            val options = listOf("自动", "2", "3", "4", "5")
            Picker("分类列数 · " + preference(p, "columns", "自动"), options) {
                p.edit().putString("columns", options[it]).apply()
            }
        }
        item {
            val names = listOf("原图", "高", "中", "低")
            val codes = listOf("original", "high", "medium", "low")
            Picker(
                "默认画质 · " +
                    names[codes.indexOf(preference(r, "quality", "original")).coerceAtLeast(0)],
                names,
            ) {
                r.edit().putString("quality", codes[it]).apply()
            }
        }
        item {
            val options = listOf("分页", "连续滚动", "双页")
            Picker("阅读模式 · " + preference(p, "readerMode", "分页"), options) {
                p.edit().putString("readerMode", options[it]).apply()
            }
        }
        item {
            val options = listOf("从左到右", "从右到左")
            Picker("翻页方向 · " + preference(p, "direction", options.first()), options) {
                p.edit().putString("direction", options[it]).apply()
            }
        }
        item {
            val threads = listOf("1", "2", "3", "4")
            Picker("下载并发 · " + preference(p, "threads", "2"), threads) {
                p.edit().putString("threads", threads[it]).apply()
            }
            val toggle = listOf("关闭", "开启")
            Picker("仅非计费网络下载 · " + preference(p, "wifiOnly", "关闭"), toggle) {
                p.edit().putString("wifiOnly", toggle[it]).apply()
            }
        }
        item {
            var cats by remember { mutableStateOf(p.getString("hideCategories", "").orEmpty()) }
            var priority by remember { mutableStateOf(p.getString("categoryOrder", "").orEmpty()) }
            var comments by remember { mutableStateOf(p.getString("hideComments", "").orEmpty()) }
            OutlinedTextField(cats, { cats = it }, label = { Text("隐藏分类，每行一个名称") })
            OutlinedTextField(priority, { priority = it }, label = { Text("优先显示的分类，按行排序") })
            OutlinedTextField(comments, { comments = it }, label = { Text("隐藏评论关键词，每行一个") })
            TextButton(
                onClick = {
                    p.edit()
                        .putString("hideCategories", cats)
                        .putString("categoryOrder", priority)
                        .putString("hideComments", comments)
                        .apply()
                    message = "分类及评论设置已保存"
                }
            ) {
                Text("保存分类及评论设置")
            }
        }
        item {
            var words by remember { mutableStateOf(p.getString("hidden", "").orEmpty()) }
            OutlinedTextField(words, { words = it }, label = { Text("隐藏作品关键词，每行一个") })
            TextButton(
                onClick = {
                    p.edit().putString("hidden", words).apply()
                    message = "屏蔽设置已保存"
                }
            ) {
                Text("保存屏蔽规则")
            }
        }
        item {
            OutlinedTextField(
                apiIp,
                { apiIp = it },
                singleLine = true,
                label = { Text("API 线路 IP，留空自动") },
            )
            OutlinedTextField(
                imageIp,
                { imageIp = it },
                singleLine = true,
                label = { Text("图片线路 IP，留空自动") },
            )
            OutlinedTextField(
                proxy,
                { proxy = it },
                label = { Text("HTTP 或 HTTPS 代理，留空使用默认网络") },
                singleLine = true,
            )
            TextButton(
                onClick = {
                    scope.launch {
                        try {
                            val address = proxy.trim()
                            require(
                                address.isEmpty() ||
                                    address.startsWith("http://") ||
                                    address.startsWith("https://")
                            ) {
                                "请输入有效代理地址"
                            }
                            withContext(Dispatchers.IO) {
                                NativeCore.configureNetwork(address, apiIp.trim(), imageIp.trim())
                            }
                            storage.save("proxy", address)
                            p.edit()
                                .putString("apiIp", apiIp.trim())
                                .putString("imageIp", imageIp.trim())
                                .apply()
                            message = "网络设置已保存"
                        } catch (e: Exception) {
                            message = e.message.orEmpty()
                        }
                    }
                }
            ) {
                Text("应用网络设置")
            }
        }
        item {
            TextButton(
                onClick = {
                    Covers.clear()
                    message = "封面内存缓存已清理"
                }
            ) {
                Text("清理封面缓存")
            }
            Text(message)
        }
    }
}
