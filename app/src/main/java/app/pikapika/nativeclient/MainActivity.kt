package app.pikapika.nativeclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<android.net.Uri?>(null)

    private fun accept(incomingIntent: android.content.Intent?) {
        if (incomingIntent?.action == android.content.Intent.ACTION_VIEW)
            incoming = incomingIntent.data?.takeIf { it.scheme == "content" }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        accept(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("incoming", incoming?.toString())
    }

    private var locked by mutableStateOf(false)
    private var backgroundAt = 0L
    private val unlock =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { r ->
            if (r.resultCode == RESULT_OK) locked = false
        }

    override fun onStop() {
        super.onStop()
        backgroundAt = android.os.SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        val prefs = getSharedPreferences("settings", 0)
        val delay = prefs.getString("lockDelay", "0")?.toLongOrNull() ?: 0L
        if (
            prefs.getString("lock", "关闭") == "开启" &&
                (backgroundAt == 0L ||
                    android.os.SystemClock.elapsedRealtime() - backgroundAt >= delay * 1000)
        )
            locked = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) accept(intent)
        else incoming = savedInstanceState.getString("incoming")?.let(android.net.Uri::parse)
        setContent {
            val prefs = getSharedPreferences("settings", 0)
            val primary = preference(prefs, "accent", "#F48FB1")
            val accent = Color(android.graphics.Color.parseColor(primary))
            val refresh = preference(prefs, "refresh", "系统默认")
            val font = preference(prefs, "fontScale", "随系统")
            val density = androidx.compose.ui.platform.LocalDensity.current
            val adjusted =
                when (font) {
                    "小" -> 0.85f
                    "中" -> 1f
                    "大" -> 1.2f
                    "特大" -> 1.45f
                    else -> density.fontScale
                }
            val secure = preference(prefs, "secure", "关闭")
            val orientation = preference(prefs, "orientation", "随系统")
            SideEffect {
                if (secure == "开启")
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                @Suppress("DEPRECATION") val display = windowManager.defaultDisplay
                val target =
                    if (refresh == "最高刷新率")
                        display.supportedModes
                            .filter {
                                it.physicalWidth == display.mode.physicalWidth &&
                                    it.physicalHeight == display.mode.physicalHeight
                            }
                            .maxByOrNull { it.refreshRate }
                            ?.modeId ?: 0
                    else 0
                if (window.attributes.preferredDisplayModeId != target) {
                    val attrs = window.attributes
                    attrs.preferredDisplayModeId = target
                    window.attributes = attrs
                }
                requestedOrientation =
                    when (orientation) {
                        "竖屏" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        "横屏" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
            }
            val mode = preference(getSharedPreferences("settings", 0), "theme", "跟随系统")
            val colors =
                if (mode == "深色" || mode == "跟随系统" && isSystemInDarkTheme())
                    darkColorScheme(
                        primary = accent,
                        surface = Color(0xFF303030),
                        background = Color(0xFF303030),
                        primaryContainer = Color(0xFF1E1E1E),
                    )
                else
                    lightColorScheme(
                        primary = accent,
                        onPrimary = Color(0xFF381124),
                        surface = Color(0xFFFAFAFA),
                        background = Color(0xFFFAFAFA),
                        primaryContainer = accent,
                        secondary = Color(0xFFF06292),
                    )
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(density.density, adjusted)
            ) {
                MaterialTheme(colorScheme = colors, typography = jasmineTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        if (!locked) {
                            App()
                            incoming?.let { uri ->
                                ImportDialog(uri) {
                                    incoming = null
                                    intent.data = null
                                }
                            }
                        } else
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Button(
                                    onClick = {
                                        val manager =
                                            getSystemService(
                                                android.app.KeyguardManager::class.java
                                            )
                                        val intent =
                                            manager.createConfirmDeviceCredentialIntent(
                                                "解锁 Pikapika",
                                                null,
                                            )
                                        if (intent != null) unlock.launch(intent)
                                        else if (!manager.isDeviceSecure) locked = false
                                    }
                                ) {
                                    Text("解锁")
                                }
                            }
                    }
                }
            }
        }
    }
}

@Composable
private fun App() {
    val context = LocalContext.current
    val storage = remember { PrivatePreferences(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var token by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }
    fun forget(reason: String?) {
        token = null
        message = reason
        scope.launch { storage.save("session", null) }
    }
    LaunchedEffect(revision) {
        loading = true
        message = null
        try {
            val proxy = storage.load("proxy").orEmpty()
            withContext(Dispatchers.IO) {
                val net = context.getSharedPreferences("settings", 0)
                NativeCore.configureNetwork(
                    proxy,
                    net.getString("apiIp", "").orEmpty(),
                    net.getString("imageIp", "").orEmpty(),
                )
            }
            val saved = storage.load("session")
            if (saved != null) withContext(Dispatchers.IO) { NativeCore.validateSession(saved) }
            token = saved
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            forget("会话已失效，请重新登录")
        } catch (e: Exception) {
            message = e.message ?: "无法连接，稍后可重试"
        } finally {
            loading = false
        }
    }
    when {
        settings -> Settings { settings = false }
        offline -> DownloadShelf { offline = false }
        loading ->
            Column(
                Modifier.fillMaxSize().safeDrawingPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
                TextButton(onClick = { offline = true }) { Text("离线下载") }
            }
        token == null ->
            Login(
                message,
                onRetry = { revision++ },
                onSettings = { settings = true },
                onOffline = { offline = true },
            ) { user, pass ->
                val newToken = withContext(Dispatchers.IO) { NativeCore.login(user, pass) }
                storage.save("session", newToken)
                message = null
                token = newToken
            }
        else -> {
            val current = token!!
            val library = remember(current) { Library(current) { forget("会话已失效，请重新登录") } }
            Browser(library) { forget(null) }
        }
    }
}

@Composable
private fun Login(
    message: String?,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    onOffline: () -> Unit,
    login: suspend (String, String) -> Unit,
) {
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Pikapika", style = MaterialTheme.typography.headlineLarge)
        Text("登录", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            user,
            { user = it },
            Modifier.fillMaxWidth(),
            label = { Text("账号") },
            enabled = !busy,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        )
        OutlinedTextField(
            password,
            { password = it },
            Modifier.fillMaxWidth(),
            label = { Text("密码") },
            enabled = !busy,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
        )
        Button(
            enabled = !busy && user.isNotBlank() && password.isNotEmpty(),
            onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        login(user.trim(), password)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "登录失败"
                    } finally {
                        busy = false
                    }
                }
            },
        ) {
            Text(if (busy) "登录中…" else "登录账号")
        }
        (error ?: message)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (message != null) TextButton(onClick = onRetry, enabled = !busy) { Text("重试会话") }
        TextButton(onClick = onSettings) { Text("网络与设置") }
        TextButton(onClick = onOffline) { Text("离线下载") }
        AccountRecovery()
    }
}
