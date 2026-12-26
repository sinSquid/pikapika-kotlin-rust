package app.jasmine.nativeclient

import kotlin.math.roundToInt
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.draw.blur
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

class MainActivity : ComponentActivity() {
    private lateinit var readerCache: ReaderCache

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::readerCache.isInitialized && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            readerCache.setBudget(ReaderBudget.Tight)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val retained = androidx.lifecycle.ViewModelProvider(this)[NavigationRetention::class.java]
        val preferences = PrivatePreferences(this)
        readerCache = ReaderCache(cacheDir.resolve("reader"))
        val maintenance = CacheMaintenance(readerCache, preferences)
        val progress = ReadingProgress(this)
        val offlineStore = OfflineStore(this)
        val connectivity = getSystemService(android.net.ConnectivityManager::class.java)
        val fixtureApi = if (BuildConfig.DEBUG) intent.getStringExtra("jasmine_fixture_api") else null
        val fixtureImages = if (BuildConfig.DEBUG) intent.getStringExtra("jasmine_fixture_images") else null

        fun gateway(settings: NetworkSettings, session: AccountSession? = null, useFixtures: Boolean = true) = ReaderGateway(
            readerCache,
            fixtureApi.takeIf { useFixtures } ?: settings.api.ifEmpty { null },
            fixtureImages.takeIf { useFixtures } ?: settings.images.ifEmpty { null },
            settings.proxy.takeIf { it.isNotEmpty() },
            session, preferences, fixtureFallback = if (BuildConfig.DEBUG && fixtureApi != null) intent.getStringExtra("jasmine_fixture_fallback") else null, network = { connectivity?.activeNetwork },
        )
        setContent {
            var settings by remember { mutableStateOf<NetworkSettings?>(null) }
            var account by remember { mutableStateOf<AccountSession?>(null) }
            var loginStatus by remember { mutableStateOf(LoginStatus.Checking) }
            var accountLoaded by remember { mutableStateOf(false) }
            var restoreAttempt by remember { mutableIntStateOf(0) }
            var showNetwork by remember { mutableStateOf(false) }
            var showAccount by remember { mutableStateOf(false) }
            var reauthenticateFavorites by remember { mutableStateOf(false) }
            var reopenFavorites by remember { mutableStateOf(false) }
            var display by remember { mutableStateOf(DisplaySettings()) }
            var downloadLimit by remember { mutableIntStateOf(2) }
            var showDisplay by remember { mutableStateOf(false) }
            var readerVisible by remember { mutableStateOf(false) }
            var splash by remember { mutableStateOf<Bitmap?>(null) }
            val accountScope = rememberCoroutineScope()
            val latestPreloadCount by rememberUpdatedState(display.preloadCount)
            LaunchedEffect(readerVisible) {
                val memory = getSystemService(android.app.ActivityManager::class.java)
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    readerCache.foreground = true
                    try {
                        if (!readerVisible || memory == null) {
                            readerCache.setBudget(ReaderBudget.Tight)
                            kotlinx.coroutines.awaitCancellation()
                        }
                        var first = true
                        while (true) {
                            val target = withContext(Dispatchers.IO) { ReaderBudget.sample(memory, latestPreloadCount) }
                            readerCache.setBudget(if (first && target == ReaderBudget.Flagship) ReaderBudget.High else target, first)
                            first = false
                            delay(3000)
                        }
                    } finally {
                        readerCache.foreground = false
                        readerCache.setBudget(ReaderBudget.Tight)
                    }
                }
            }
            DisposableEffect(lifecycle) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME && !readerVisible) accountScope.launch { maintenance.automatic() }
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            LaunchedEffect(readerVisible) { if (!readerVisible) maintenance.automatic() }

            val optimizer = remember { RouteOptimizer(accountScope) { network, route ->
                gateway(network, useFixtures = false).probeRoute(route)
            } }
            DisposableEffect(optimizer) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) optimizer.cancelBackgroundWork()
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            var manualRouteRevision by remember { mutableIntStateOf(0) }
            var routeRecommendation by remember { mutableStateOf<String?>(null) }
            var validationJob by remember { mutableStateOf<Job?>(null) }
            var validationDetail by remember { mutableStateOf<String?>(null) }
            var validationCooldown by remember { mutableLongStateOf(0L) }
            DisposableEffect(lifecycle) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) validationJob?.cancel()
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer); validationJob?.cancel() }
            }
            val launchedAt = remember { SystemClock.elapsedRealtime() }
            LaunchedEffect(settings?.periodic, settings?.minutes) {
                val configured = settings ?: return@LaunchedEffect
                if (!configured.periodic || fixtureApi != null) return@LaunchedEffect
                val interval = configured.minutes * 60_000L
                var due = launchedAt + interval
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        delay((due - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                        val base = settings ?: break
                        try {
                            val directory = RouteDirectory.decode(preferences.load(RouteDirectory.key), base)
                            val choice = optimizer.choose(base, directory)
                            if (settings == base && !showNetwork && !showAccount) {
                                val blockedApi = account != null || loginStatus != LoginStatus.SignedOut || readerVisible ||
                                    withContext(Dispatchers.IO) { offlineStore.list(0L).any { it.state in setOf("queued", "running") } }
                                val next = choice.forAutomaticUse(base, !blockedApi)
                                routeRecommendation = choice.settings.origin(NetworkRoute.Api).takeIf { blockedApi && it != base.origin(NetworkRoute.Api) }
                                if (next != base && settings == base && !showNetwork && !showAccount &&
                                    (next.api == base.api || (account == null && loginStatus == LoginStatus.SignedOut && !readerVisible))) {
                                    preferences.save(NetworkSettings.key, next.encode())
                                    settings = next
                                }
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { Log.w("JasmineApi", "Periodic route check failed") }
                        due = SystemClock.elapsedRealtime() + interval
                    }
                }
            }

            suspend fun validateLogin(reader: ReaderGateway, checkedAccount: AccountSession, coldRoute: String? = null) {
                if (validationJob?.isActive == true) return
                if (SystemClock.elapsedRealtime() < validationCooldown) {
                    if (account === checkedAccount) loginStatus = LoginStatus.Unverified
                    return
                }
                val owner = coroutineContext.job
                validationJob = owner
                validationDetail = null
                try {
                    lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                    val failure = LoginValidation.run { reader.validateSession() }
                    coroutineContext.ensureActive()
                    if (account !== checkedAccount) return
                    if (coldRoute != null && failure != null && failure.confirmsExpiry()) {
                        val restored = try {
                            SessionVault.recoverLogin(reader, coldRoute, checkedAccount)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        if (account !== checkedAccount) return
                        if (restored != null) {
                            account = restored
                            loginStatus = LoginStatus.Authenticated
                            validationCooldown = 0L
                            return
                        }
                    }
                    loginStatus = when {
                        failure == null -> LoginStatus.Authenticated
                        failure.loginRejected -> LoginStatus.Expired
                        else -> LoginStatus.Unverified
                    }
                    if (failure != null && !failure.loginRejected) {
                        validationDetail = LoginValidation.description(failure)
                        validationCooldown = SystemClock.elapsedRealtime() + 30_000L
                        if (fixtureApi == null && failure.retryable) {
                            routeRecommendation = null
                            val network = settings ?: return
                            val routes = RouteDirectory.decode(preferences.load(RouteDirectory.key), network)
                            val current = network.origin(NetworkRoute.Api)
                            val results = kotlinx.coroutines.coroutineScope {
                                routes.hosts(NetworkRoute.Api, current).filter { it != current }.take(3).map { host ->
                                    async { host to optimizer.measure(network, NetworkRoute.Api, host) }
                                }.awaitAll()
                            }
                            if (account === checkedAccount && settings == network) {
                                routeRecommendation = results.filter { (it.second?.milliseconds ?: -1L) >= 0 }
                                    .minByOrNull { it.second!!.milliseconds }?.first
                            }
                        }
                    } else {
                        validationCooldown = 0L
                        validationDetail = null
                    }
                } catch (e: CancellationException) {
                    if (account === checkedAccount && loginStatus == LoginStatus.Checking) {
                        loginStatus = LoginStatus.Unverified
                        validationDetail = "校验已暂停，点击重试"
                    }
                    throw e
                } catch (_: Exception) {
                    if (account === checkedAccount) {
                        loginStatus = LoginStatus.Unverified
                        validationDetail = "登录校验暂不可用，点击重试"
                        validationCooldown = SystemClock.elapsedRealtime() + 30_000L
                    }
                } finally {
                    if (validationJob === owner) validationJob = null
                }
            }

            LaunchedEffect(Unit) {
                SessionVault.verification.collect { result ->
                    if (validationJob?.isActive != true && result != null && result.owner === account && SessionVault.isCurrent(result)) loginStatus = result.status
                }
            }

            LaunchedEffect(Unit) {
                display = DisplaySettings.decode(preferences.load(DisplaySettings.key))
                downloadLimit = DownloadConcurrency.load(preferences)
                splash = display.startupImage?.let { loadStartupImage(it) }
                if (splash != null) delay(220)
                val network = NetworkSettings.decode(preferences.load(NetworkSettings.key))
                settings = network
            }

            LaunchedEffect(settings?.origin(NetworkRoute.Api), restoreAttempt) {
                val network = settings ?: return@LaunchedEffect
                loginStatus = LoginStatus.Checking
                val cold = SessionVault.claimColdStart()
                val cachedAccount = try { SessionVault.load(preferences) } catch (_: SessionVault.ReadFailure) {
                    account = null
                    accountLoaded = true
                    loginStatus = LoginStatus.ReadFailed
                    return@LaunchedEffect
                }
                val matchesRoute = !cachedAccount?.payload?.optString("pica_token").isNullOrEmpty() ||
                    cachedAccount?.payload?.optString("origin")?.trimEnd('/') ==
                    (fixtureApi ?: network.origin(NetworkRoute.Api)).trimEnd('/')
                account = cachedAccount.takeIf { matchesRoute }
                accountLoaded = true
                loginStatus = when {
                    cachedAccount == null -> LoginStatus.SignedOut
                    !matchesRoute -> LoginStatus.OtherRoute
                    else -> LoginStatus.Checking
                }
                if (matchesRoute) validateLogin(gateway(network, cachedAccount), cachedAccount,
                    (fixtureApi ?: network.origin(NetworkRoute.Api)).takeIf { cold })
            }
            val dark = when (display.theme) {
                AppTheme.Auto -> isSystemInDarkTheme()
                AppTheme.Light -> false
                AppTheme.Dark -> true
            }
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark && !readerVisible
                bars.isAppearanceLightNavigationBars = !dark && !readerVisible
            }
            LaunchedEffect(readerVisible) {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                if (readerVisible) {
                    bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    bars.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    bars.show(WindowInsetsCompat.Type.systemBars())
                }
            }
            JasmineTheme(dark) {
                Scaffold { insets ->
                    val saved = settings
                    if (saved == null || !accountLoaded) {
                        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
                            val bitmap = splash
                            if (bitmap == null) JasmineLoadingDots("正在启动", width = 44.dp)
                            else Image(bitmap.asImageBitmap(), contentDescription = "启动图", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                    } else {
                        val currentAccount = account
                        val reader = remember(saved.api, saved.proxy, currentAccount) { gateway(saved, currentAccount) }
                        SideEffect { reader.updateImages(fixtureImages ?: saved.images.ifEmpty { null }) }
                        val downloads = remember(saved) { OfflineDownloads(this, offlineStore, saved, fixtureApi, fixtureImages) }
                        LaunchedEffect(downloads, currentAccount?.uid) {
                            try { downloads.recover(currentAccount?.uid ?: 0L) }
                            catch (canceled: CancellationException) { throw canceled }
                            catch (_: Exception) { Log.w("JasmineDownload", "Recovery failed") }
                        }
                        key(currentAccount, manualRouteRevision) {
                            val restored = remember {
                                retained.saved?.takeIf {
                                    it.account == currentAccount?.uid && it.api == saved.origin(NetworkRoute.Api)
                                }
                            }
                            SideEffect { retained.saved = null }
                            DisposableEffect(reader) { onDispose { reader.releaseCovers() } }
                            ReaderScreen(reader, progress, offlineStore, downloads, display, saved,
                                restored = restored, retain = { snapshot ->
                                    if (isChangingConfigurations) retained.saved = snapshot
                                },
                                downloadLimit = downloadLimit, onDownloadLimitChanged = { downloadLimit = it },
                                onReadingChanged = { readerVisible = it },
                                account = currentAccount, loginStatus = loginStatus,
                                preferences = preferences, maintenance = maintenance, lifecycle = lifecycle,
                                onNetworkSettings = { showNetwork = true }, validationDetail = validationDetail, recommendedRoute = routeRecommendation,
                                onAccount = {
                                    if (loginStatus == LoginStatus.ReadFailed) {
                                        restoreAttempt++
                                    } else if (loginStatus == LoginStatus.Unverified && currentAccount != null) {
                                        if (validationJob?.isActive != true) {
                                            loginStatus = LoginStatus.Checking
                                            accountScope.launch { validateLogin(reader, currentAccount) }
                                        }
                                    } else {
                                        reauthenticateFavorites = false
                                        showAccount = true
                                    }
                                },
                                onSessionValidated = {
                                    if (account === currentAccount && loginStatus == LoginStatus.Unverified) {
                                        loginStatus = LoginStatus.Authenticated
                                    }
                                },
                                onLocalRelogin = { reauthenticateFavorites = false; showAccount = true },
                                onReauthenticateFavorites = { reauthenticateFavorites = true; showAccount = true },
                                reopenFavorites = reopenFavorites,
                                onFavoritesReopened = { reopenFavorites = false },
                                settingsOpen = showDisplay, onDisplaySettings = { showDisplay = true })
                        }
                        if (showDisplay) DisplaySettingsDialog(display, inReader = readerVisible, close = { showDisplay = false }) {
                            preferences.save(DisplaySettings.key, it.encode())
                            display = it
                            showDisplay = false
                        }
                        if (showNetwork) NetworkDialog(
                            saved = saved,
                            onClose = { showNetwork = false },
                            loadDirectory = { RouteDirectory.decode(preferences.load(RouteDirectory.key), saved) },
                            saveDirectory = { preferences.save(RouteDirectory.key, it.encode()) },
                            optimizer = optimizer, recommendation = routeRecommendation,

                        ) {
                            val changedApi = saved.origin(NetworkRoute.Api) != it.origin(NetworkRoute.Api)
                            preferences.save(NetworkSettings.key, it.encode())
                            if (changedApi) {
                                manualRouteRevision++
                                account = null
                                loginStatus = LoginStatus.Checking
                            }
                            settings = it
                            showNetwork = false
                        }
                        if (showAccount) AccountDialog(account, loginStatus, fixtureApi ?: saved.origin(NetworkRoute.Api),
                            onClose = { showAccount = false }, login = { username, password, remember, expected ->
                            val session = SessionVault.signIn(reader, username, password, remember, expected)
                            validationJob?.cancel()
                            validationCooldown = 0L
                            validationDetail = null
                            reopenFavorites = reauthenticateFavorites
                            account = session
                            loginStatus = LoginStatus.Authenticated
                            showAccount = false
                        }, logout = {
                            SessionVault.logout()
                            validationJob?.cancel()
                            validationCooldown = 0L
                            validationDetail = null
                            account = null
                            loginStatus = LoginStatus.SignedOut
                            showAccount = false
                        }, reauthenticate = reauthenticateFavorites || loginStatus == LoginStatus.Expired, gateway=reader)
                    }
                }
            }
        }
    }

    private suspend fun loadStartupImage(raw: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(raw)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 1536 || bounds.outHeight / sample > 2048) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }
}

private enum class ReaderTransition { Entering, Reading, Exiting }

internal sealed interface ReadingSource {
    val pageCount: Int

    data class Online(val album: Album, val chapterId: Long, val chapter: Chapter) : ReadingSource {
        override val pageCount get() = chapter.pageCount
    }

    data class Offline(val entry: DownloadEntry, val chapter: OfflineChapter) : ReadingSource {
        override val pageCount get() = chapter.files.size
    }
}

internal data class ReaderAnchor(
    val fraction: Float, val stripScale: Float, val pan: Float, val zoom: ZoomSnapshot?, val controls: Boolean,
)
internal data class ReaderSnapshot(val source: ReadingSource, val page: Int, val anchor: ReaderAnchor)
internal data class NavigationSnapshot(
    val account: Long?, val api: String, val tab: MainTab, val favorites: Boolean, val subscriptions: Boolean,
    val album: Album?, val stack: List<Album>, val reader: ReaderSnapshot?,
)

// Configuration changes retain metadata only. No Activity, bitmap, or page cache is retained.
internal class NavigationRetention : androidx.lifecycle.ViewModel() {
    var saved: NavigationSnapshot? = null
}

private class ReaderPart(val data: ReadingSource, val cache: ChapterPageCache) {
    val id = when (data) {
        is ReadingSource.Online -> data.chapterId
        is ReadingSource.Offline -> data.entry.key.chapter
    }
    val title = when (data) {
        is ReadingSource.Online -> data.chapter.title
        is ReadingSource.Offline -> data.chapter.title
    }
    val sizes = cache.sizes
    var hasVisibleImage by mutableStateOf(false)
    var lastDrawn by mutableStateOf(false)
    var markedAtEnd = false
    fun size(i: Int) = sizes[i] ?: (data as? ReadingSource.Offline)?.chapter?.files?.getOrNull(i)?.let { IntSize(it.width, it.height) }
}

private enum class PreloadStep { File, Spare, Near, Next }

private data class StripPage(val part: ReaderPart, val index: Int) {
    val key get() = "${part.id}:$index"
}

private class ChapterWindow(val origin: ReaderPart) {
    var parts by mutableStateOf(listOf(origin))
    var current by mutableStateOf(origin)
    val failures = mutableStateMapOf<Long, Boolean>()
    val retries = mutableStateMapOf<Long, Int>()
    fun trim(keep: List<ReaderPart>) {
        if (current !in keep || parts == keep) return
        for (part in parts - keep.toSet()) {
            if (part !== origin) part.cache.release() else part.cache.clearPreferred()
        }
        parts = keep
    }
    fun dispose() { parts.filter { it !== origin }.forEach { it.cache.release() } }
}

private fun reversePreload(count: Int) = when (count) {
    2 -> 1
    4, 8 -> 2
    12 -> 3
    16 -> 4
    else -> 0
}

private class PageSequence(val parts: List<ReaderPart>) {
    val count = parts.sumOf { it.data.pageCount }
    fun start(part: ReaderPart): Int = parts.takeWhile { it !== part }.sumOf { it.data.pageCount }
    fun page(position: Int): StripPage {
        var i = position
        for (part in parts) {
            if (i in 0 until part.data.pageCount) return StripPage(part, i)
            i -= part.data.pageCount
        }
        error("Invalid reader position")
    }
    fun range(keys: List<Any?>): IntRange {
        val visible = keys.mapNotNull(::locate).map { start(it.part) + it.index }
        return if (visible.isEmpty()) IntRange.EMPTY else visible.min()..visible.max()
    }
    // Only whole chapters can be removed. Never trim a partially visible chapter.
    fun retained(visible: IntRange, previous: Int, next: Int): List<ReaderPart> {
        val first = page((visible.first - previous).coerceAtLeast(0)).part
        val last = page((visible.last + next).coerceAtMost(count - 1)).part
        return parts.slice(parts.indexOf(first)..parts.indexOf(last))
    }
    fun locate(key: Any?): StripPage? {
        val value = key as? String ?: return null
        val id = value.substringBefore(':').toLongOrNull() ?: return null
        val part = parts.firstOrNull { it.id == id } ?: return null
        val index = value.substringAfter(':').toIntOrNull() ?: return null
        return if (index in 0 until part.data.pageCount) StripPage(part, index) else null
    }
}

private class ReadingEntry(val source: ReadingSource, val page: Int, val openedAt: Long, val pages: ChapterPageCache, image: ReaderPage) {
    var firstImage by mutableStateOf<ReaderPage?>(image)
    var anchor: ReaderAnchor? = null
    var snapshot: (() -> ReaderSnapshot)? = null
    val firstFrame = CompletableDeferred<Unit>()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderScreen(gateway: ReaderGateway, progress: ReadingProgress, offlineStore: OfflineStore, downloads: OfflineDownloads,
    display: DisplaySettings, network: NetworkSettings,
    restored: NavigationSnapshot?, retain: (NavigationSnapshot) -> Unit,
    downloadLimit: Int, onDownloadLimitChanged: (Int) -> Unit,
    onReadingChanged: (Boolean) -> Unit, account: AccountSession?, loginStatus: LoginStatus,
    preferences: PrivatePreferences, maintenance: CacheMaintenance,
    lifecycle: Lifecycle, onNetworkSettings: () -> Unit, validationDetail: String?, recommendedRoute: String?,
    onAccount: () -> Unit, onSessionValidated: () -> Unit,
    onLocalRelogin: () -> Unit, onReauthenticateFavorites: () -> Unit, reopenFavorites: Boolean,
    onFavoritesReopened: () -> Unit, settingsOpen: Boolean, onDisplaySettings: () -> Unit) {
    var album by remember { mutableStateOf(restored?.album) }
    val detailStack = remember { restored?.stack.orEmpty().toMutableList() }
    val authorLists = remember(gateway) { mutableMapOf<Long, AuthorLists>() }
    var readerEntry by remember { mutableStateOf<ReadingEntry?>(null) }
    LaunchedEffect(readerEntry == null) { if (readerEntry == null) maintenance.automatic() }
    var transition by remember { mutableStateOf<ReaderTransition?>(null) }
    var readerJob by remember { mutableStateOf<Job?>(null) }
    var entryLoadingFrame by remember { mutableStateOf<CompletableDeferred<Long>?>(null) }
    var awaitingReaderDraw by remember { mutableStateOf<ReadingEntry?>(null) }
    var browserFrame by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var viewportWidth by remember { mutableIntStateOf(0) }
    val entryEdges = display.readerEdges(viewportWidth)
    val entryCrop = (-display.horizontalMargin(viewportWidth, LocalDensity.current.density)).coerceAtLeast(0)
    var openingOffline by remember { mutableStateOf<DownloadKey?>(null) }
    var openingPosition by remember { mutableStateOf<ReadingPosition?>(null) }
    var historyRefresh by remember { mutableIntStateOf(0) }
    val outgoingOpacity = remember { Animatable(1f) }
    val entryLoadingOpacity = remember { Animatable(1f) }
    var recent by remember { mutableStateOf<ReadingPosition?>(null) }
    var albumPosition by remember(album?.id) { mutableStateOf<ReadingPosition?>(null) }
    var recentRetry by remember { mutableIntStateOf(0) }
    var positionRetry by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showBusy by remember { mutableStateOf(false) }
    var showingPikaShelf by remember { mutableStateOf(false) }
    var showSubscriptionUpdates by remember(account?.uid) { mutableStateOf(restored?.subscriptions == true) }
    LaunchedEffect(account?.uid) { account?.uid?.let { Subscriptions.load(it) } }
    val subscriptions = account?.uid?.let(Subscriptions::entries).orEmpty()
    val unreadChapters = remember(subscriptions) { subscriptions.values.sumOf { it.count } }

    var tab by remember { mutableStateOf(restored?.tab ?: if (reopenFavorites) MainTab.Library else MainTab.Discover) }
    LaunchedEffect(tab, account?.uid, gateway) {
        val owner = account?.uid
        if (tab == MainTab.Library && owner != null) Subscriptions.check(owner, gateway, manual = false)
    }
    val checkIn = rememberDailyCheckIn(gateway, account.takeIf { loginStatus == LoginStatus.Authenticated },
        preferences, lifecycle, tab == MainTab.Settings)
    var showFavorites by remember { mutableStateOf(restored?.favorites ?: reopenFavorites) }
    var manageFolders by remember { mutableStateOf(false) }
    var openingAlbum by remember { mutableStateOf<Long?>(null) }
    var weeklyOpening by remember { mutableStateOf(false) }
    var moveFolders by remember { mutableStateOf<Long?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var postingComment by remember { mutableStateOf(false) }
    val albumUiState = rememberSaveableStateHolder()
    val historyUiState = rememberSaveableStateHolder()
    val historySnapshot = remember(account?.uid) { mutableStateOf<HistorySnapshot?>(null) }
    val offlineShelfUiState = rememberSaveableStateHolder()
    var showShelfSearch by rememberSaveable(account?.uid) { mutableStateOf(false) }
    var showDownloadQueue by remember(account?.uid, tab, album?.id, showFavorites, showSubscriptionUpdates) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toast = remember { JasmineToastState() }
    LaunchedEffect(downloads, showDownloadQueue) {
        if (showDownloadQueue) {
            try { downloads.recover(account?.uid ?: 0L) }
            catch (canceled: CancellationException) { throw canceled }
            catch (_: Exception) { toast.show("下载队列恢复失败，重新打开队列可重试", ToastTone.Failure) }
        }
    }
    val savingSettings = remember { mutableStateMapOf<NumberSetting, Boolean>() }
    fun saveNumber(setting: NumberSetting, value: Int) {
        if (savingSettings.put(setting, true) == true) return
        scope.launch {
            try {
                when (setting) {
                    NumberSetting.Downloads -> {
                        DownloadConcurrency.save(preferences, value)
                        onDownloadLimitChanged(value)
                    }
                }
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                toast.show("设置保存失败，请重试", ToastTone.Failure)
            } finally { savingSettings.remove(setting) }
        }
    }

    val favoriteRequests = remember(gateway) { mutableStateMapOf<Long, Boolean>() }
    val recentFavoriteTaps = remember(gateway) { mutableMapOf<Long, Long>() }
    var favoritesNeedRefresh by remember(gateway) { mutableStateOf(false) }
    val catalogScope = key(gateway) { rememberCoroutineScope() }
    val likes = remember(catalogScope) { LikeRequests(catalogScope) }
    val catalog = remember(gateway, catalogScope) {
        CatalogState(
            gateway, catalogScope, CatalogQuery.Browse(order = pikaCatalogOrder(PikaApplication.listPreference("browse_order"))),
            onError = { toast.show(it, ToastTone.Failure) },
        ) { search ->
            progress.searched(account?.uid, search)
        }
    }
    val favorites = remember(gateway, catalogScope) {
        CatalogState(
            gateway, catalogScope,
            CatalogQuery.Favorites(order = PikaApplication.listPreference("favorite_order").takeIf { it == "da" } ?: "dd"),
            onError = { toast.show(it, ToastTone.Failure) },
        ) {}
    }
    LaunchedEffect(favorites) {
        if (showFavorites) {
            favorites.fetch()
            onFavoritesReopened()
        }
    }
    LaunchedEffect(tab, showFavorites, album?.id, transition, favoritesNeedRefresh) {
        if (tab == MainTab.Library && showFavorites && album == null && transition == null && favoritesNeedRefresh) {
            favoritesNeedRefresh = false
            favorites.submit(favorites.query)
        }
    }
    LaunchedEffect(catalog) { catalog.fetch() }
    LaunchedEffect(catalog, tab) {
        if (tab == MainTab.Discover) catalog.refreshDirectory()
    }
    LaunchedEffect(transition == null, tab, account?.uid, recentRetry, historyRefresh) {
        if (transition == null && tab == MainTab.Library) {
            try { recent = progress.recent(account?.uid) }
            catch (_: SQLiteException) {
                toast.show("最近阅读读取失败，点击重试", ToastTone.Failure, actionLabel = "重试") { recentRetry++ }
            }
        }
    }
    LaunchedEffect(album?.id, transition == null, account?.uid, positionRetry, historyRefresh) {
        val currentAlbum = album
        if (currentAlbum != null && transition == null) {
            try { albumPosition = progress.forAlbum(account?.uid, currentAlbum.id) }
            catch (_: SQLiteException) {
                toast.show("续读记录读取失败，点击重试", ToastTone.Failure, actionLabel = "重试") { positionRetry++ }
            }
        }
    }
    DisposableEffect(network.api) {
        onDispose {
            val snapshot = readerEntry?.takeIf { transition == ReaderTransition.Reading }?.snapshot?.invoke()
            retain(NavigationSnapshot(account?.uid, network.origin(NetworkRoute.Api), tab, showFavorites, showSubscriptionUpdates,
                album, detailStack.toList(), snapshot))
            onReadingChanged(false)
        }
    }
    LaunchedEffect(busy) {
        showBusy = false
        if (busy) {
            delay(150)
            showBusy = true
        }
    }

    fun load(onFailure: (() -> Unit)? = null, action: suspend () -> Unit) {
        val previous = job
        if (previous?.isActive == true) return
        busy = true
        job = scope.launch {
            try {
                action()
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                if (onFailure == null) toast.show("加载失败，请重试", ToastTone.Failure) else onFailure()
            } finally {
                busy = false
                openingAlbum = null
                weeklyOpening = false
            }
        }
    }

    val pendingFavorites = remember(gateway) { mutableStateMapOf<Long, Boolean>() }
    fun updateDetails(id: Long, update: (Album) -> Album) {
        gateway.discardAlbumRefresh(id)
        album?.takeIf { it.id == id }?.let { album = update(it) }
        for (index in detailStack.indices) {
            val saved = detailStack[index]
            if (saved.id == id) detailStack[index] = update(saved)
        }
    }

    fun toggleFavorite(albumId: Long) {
        val current = album?.takeIf { it.id == albumId }?.favorite ?: return
        val target = pendingFavorites[albumId] ?: !current
        if (loginStatus == LoginStatus.Expired || loginStatus == LoginStatus.Checking) {
            if (loginStatus == LoginStatus.Expired) toast.show("登录已失效，请重新登录")
            return
        }
        val now = SystemClock.elapsedRealtime()
        recentFavoriteTaps.entries.removeAll { now - it.value >= 400L }
        if (albumId in recentFavoriteTaps || favoriteRequests.put(albumId, true) == true) return
        recentFavoriteTaps[albumId] = now
        scope.launch {
            try {
                val checking = albumId in pendingFavorites
                pendingFavorites[albumId] = target
                val favorite = gateway.setFavorite(albumId, target, verifyOnly = checking)
                pendingFavorites.remove(albumId)
                if (favorite != target) toast.show("已核对，当前" + if (favorite) "已收藏" else "未收藏", ToastTone.Failure)
                updateDetails(albumId) { it.copy(favorite = favorite) }
                favoritesNeedRefresh = true
                onSessionValidated()
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (failure: ApiFailure) {
                val message = when {
                    failure.loginRejected -> "登录已失效，请重新登录"
                    failure.kind == "session_updated" -> "登录状态已确认，请重新点击收藏"
                    failure.rateLimited -> "收藏操作过于频繁，请稍后再试"
                    failure.kind == "timeout" -> "收藏请求超时，再次点击核对状态"
                    failure.kind == "connection" || failure.kind == "network" -> "收藏失败，API 线路连接异常"
                    failure.kind == "response" -> "收藏接口返回异常"
                    failure.kind == "http" && failure.code != null && failure.code in 500L..599L -> "收藏服务暂不可用"
                    else -> failure.code?.let { "收藏失败（错误码 $it）" } ?: "收藏失败，请重试"
                }
                toast.show(message, ToastTone.Failure)
            } catch (_: Exception) {
                toast.show("收藏失败，请重试", ToastTone.Failure)
            } finally {
                if (albumId in pendingFavorites) favoritesNeedRefresh = true
                favoriteRequests.remove(albumId)
            }
        }
    }

    val submitting = remember(gateway) { mutableStateMapOf<DownloadKey, Boolean>() }
    fun submitDownload(key: DownloadKey, action: suspend () -> Unit) {
        if (submitting.put(key, true) == true) return
        scope.launch {
            try {
                action()
                toast.show("已加入下载队列", ToastTone.Success)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast.show("加入下载队列失败，请重试", ToastTone.Failure)
            } finally {
                submitting.remove(key)
            }
        }
    }

    fun returnFromReader() {
        transition = ReaderTransition.Exiting
        scope.launch {
            val drawn = CompletableDeferred<Unit>()
            browserFrame = drawn
            // The browser is still composed, with its original scroll state and cover bitmaps.
            if (withTimeoutOrNull(2500) { drawn.await() } == null) {
                browserFrame = null
                outgoingOpacity.snapTo(0f)
                transition = ReaderTransition.Reading
                return@launch
            }
            withFrameNanos { }
            onReadingChanged(false)
            outgoingOpacity.animateTo(1f, tween(readerTransitionMillis))
            readerEntry = null
            browserFrame = null
            transition = null
            historyRefresh++
        }
    }

    fun back() {
        if (postingComment) return
        val opening = readerJob
        if (opening?.isActive == true) {
            if (transition == ReaderTransition.Entering && outgoingOpacity.value < 1f) returnFromReader()
            opening.cancel()
            return
        }
        if (transition == ReaderTransition.Reading) {
            returnFromReader()
            return
        }
        if (transition != null) return
        job?.cancel()
        if (!busy) {
            if (album != null) {
                album?.let { current ->
                    albumUiState.removeState(current.id)
                    if (detailStack.none { it.id == current.id }) authorLists.remove(current.id)
                }
                album = detailStack.removeLastOrNull()
            } else {
                tab = MainTab.Discover
            }
        }
    }

    suspend fun prepareEntry(source: ReadingSource, page: Int, width: Int, openedAt: Long, refresh: Boolean = false): ReadingEntry {
        val index = page.coerceIn(0, source.pageCount - 1)
        var openedPages: ChapterPageCache? = null
        try {
            val pages = withContext(Dispatchers.IO) {
                when (source) {
                    is ReadingSource.Online -> gateway.onlinePages(source.chapter)
                    is ReadingSource.Offline -> gateway.offlinePages(source.chapter) { offlineStore.flagDamage(source.entry.key, it) }
                }.also { openedPages = it }
            }
            val warmNext = !refresh && source is ReadingSource.Online && display.preloadCount > 0 &&
                index + 1 < source.pageCount && display.direction == ReaderDirection.Vertical &&
                display.layout != ReaderLayout.Gallery
            val image = try {
                if (refresh && source is ReadingSource.Online) {
                    gateway.refreshPage(pages, source.chapter, index, width)
                } else pages.entryPage(index, width, if (warmNext) scope else null)
            }
            catch (canceled: CancellationException) { throw canceled }
            catch (error: Exception) { throw EntryImageFailure(error) }
            coroutineContext.ensureActive()
            return ReadingEntry(source, index, openedAt, pages, image)
        } catch (error: Throwable) {
            openedPages?.release()
            throw error
        }
    }

    suspend fun withReaderWait(action: suspend () -> Unit) {
        if (readerJob?.isActive == true) return
        val owner = coroutineContext.job
        readerJob = owner
        val before = readerEntry
        try {
            action()
            if (readerEntry !== before) awaitingReaderDraw = readerEntry
        } finally { if (readerJob === owner) readerJob = null }
    }

    suspend fun openLocal(entry: DownloadEntry, start: Int = 0): OfflineChapter = try {
        offlineStore.open(entry, start)
    } catch (unavailable: OfflineUnavailable) {
        scope.launch(Dispatchers.IO) {
            try {
                offlineStore.validateDamaged(entry.key)
            } catch (e: SQLiteException) {
                Log.w("JasmineReader", "Unable to validate remaining offline pages", e)
            }
        }
        throw unavailable
    }

    suspend fun refreshReader(entry: ReadingEntry, activeSource: ReadingSource, index: Int, width: Int, anchor: ReaderAnchor, stillCurrent: () -> Boolean) {
        val source = when (val old = activeSource) {
            is ReadingSource.Online -> old.copy(chapter = gateway.chapter(old.album.id, old.chapterId, refresh = true))
            is ReadingSource.Offline -> old.copy(chapter = withContext(Dispatchers.IO) { openLocal(old.entry, index) })
        }
        val target = when {
            activeSource is ReadingSource.Online && source is ReadingSource.Online -> {
                val name = activeSource.chapter.payload.getJSONArray("pages").getJSONObject(index).getString("path")
                val names = source.chapter.payload.getJSONArray("pages")
                (0 until names.length()).firstOrNull { names.getJSONObject(it).getString("path") == name } ?: index
            }
            else -> index
        }.coerceIn(0, source.pageCount - 1)
        val next = prepareEntry(source, target, width, SystemClock.elapsedRealtime(), refresh = true)
        next.anchor = anchor
        try {
            coroutineContext.ensureActive()
            if (readerEntry !== entry || !stillCurrent()) { next.pages.release(); return }
            readerEntry = next
        } catch (error: Throwable) { next.pages.release(); throw error }
    }

    suspend fun enterReader(
        anchor: ReaderAnchor? = null,
        resolve: suspend () -> Pair<ReadingSource, Int>,
    ) {
        if (readerJob?.isActive == true || transition != null || viewportWidth <= 0) return
        val owner = coroutineContext.job
        readerJob = owner
        try {
            coroutineScope {
                val loadingFrame = CompletableDeferred<Long>()
                val showLoading = launch {
                    delay(readerEntryLoadingDelayMillis)
                    entryLoadingFrame = loadingFrame
                }
                val openedAt = SystemClock.elapsedRealtime()
                outgoingOpacity.snapTo(1f)
                entryLoadingOpacity.snapTo(1f)
                val (source, page) = resolve()
                val width = (viewportWidth - entryEdges.first - entryEdges.second + 2 * entryCrop).coerceAtLeast(1)
                val entry = try {
                    prepareEntry(source, page, width, openedAt)
                } catch (error: EntryImageFailure) {
                    if (source !is ReadingSource.Offline) throw error
                    withContext(Dispatchers.IO) { offlineStore.flagDamage(source.entry.key, page.coerceIn(0, source.pageCount - 1)) }
                    throw OfflineUnavailable()
                }
                entry.anchor = anchor
                transition = ReaderTransition.Entering
                readerEntry = entry
                if (withTimeoutOrNull(2500) { entry.firstFrame.await() } == null) error("Reader did not draw its first page")
                showLoading.cancel()
                if (loadingFrame.isCompleted) {
                    val elapsed = SystemClock.elapsedRealtime() - loadingFrame.await()
                    delay((readerEntryLoadingMinimumMillis - elapsed).coerceAtLeast(0L))
                } else {
                    entryLoadingFrame = null
                }
                withFrameNanos { }
                onReadingChanged(true)
                if (entryLoadingFrame != null) launch {
                    entryLoadingOpacity.animateTo(0f, tween(readerEntryLoadingFadeMillis))
                    entryLoadingFrame = null
                }
                outgoingOpacity.animateTo(0f, tween(readerTransitionMillis))
                transition = ReaderTransition.Reading
            }
        } finally {
            entryLoadingFrame = null
            if (transition == ReaderTransition.Entering) {
                readerEntry = null
                transition = null
                onReadingChanged(false)
            }
            if (readerJob === owner) readerJob = null
        }
    }

    val hasViewport = viewportWidth > 0
    LaunchedEffect(hasViewport) {
        val saved = restored?.reader ?: return@LaunchedEffect
        if (!hasViewport) return@LaunchedEffect
        try {
            enterReader(anchor = saved.anchor) { saved.source to saved.page }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            toast.show("恢复阅读失败，请重新打开章节", ToastTone.Failure)
        }
    }

    suspend fun fetchEntryChapter(work: Long, chapter: Long): Chapter = try {
        gateway.chapter(work, chapter)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (error: ApiFailure) {
        if (error.stage == "chapter_data") throw EntryChapterFailure(error)
        throw error
    }

    var onlineOffer by remember(gateway) { mutableStateOf<ReadingPosition?>(null) }
    suspend fun openReadingPosition(saved: ReadingPosition, openedAlbum: Album? = null, onlineOnly: Boolean = false) {
        try {
            enterReader {
                val key = DownloadKey(account?.uid ?: 0L, saved.albumId, saved.chapterId)
                val downloaded = if (onlineOnly) null else withContext(Dispatchers.IO) {
                    if (offlineStore.currentState(key) == "damaged") throw OfflineUnavailable()
                    offlineStore.readyEntry(key)?.let { ReadingSource.Offline(it, openLocal(it, saved.page)) }
                }
                val source = downloaded ?: ReadingSource.Online(openedAlbum ?: gateway.album(saved.albumId),
                    saved.chapterId, fetchEntryChapter(saved.albumId, saved.chapterId))
                source to saved.page
            }
        } catch (_: OfflineUnavailable) {
            onlineOffer = saved
        }
    }

    onlineOffer?.let { position ->
        JasmineDialog("离线章节损坏", { onlineOffer = null }, actions = { dismiss ->
            TextButton(onClick = dismiss) { Text("取消") }
            TextButton(onClick = {
                onlineOffer = null
                scope.launch {
                    try { openReadingPosition(position, onlineOnly = true) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { toast.show("在线续读失败", ToastTone.Failure) }
                }
            }) { Text("在线续读") }
        }) { Text("可在离线书架修复本章，或联网从原进度继续阅读。") }
    }

    fun resume(saved: ReadingPosition) {
        if (readerJob?.isActive == true || openingPosition != null || transition != null || busy) return
        openingPosition = saved
        scope.launch {
            try {
                openReadingPosition(saved)
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                toast.show("打开阅读失败，点击原入口重试", ToastTone.Failure)
            } finally {
                openingPosition = null
            }
        }
    }

    fun openOffline(entry: DownloadEntry) {
        if (readerJob?.isActive == true || openingOffline != null || transition != null || busy) return
        openingOffline = entry.key
        scope.launch {
            try {
                enterReader {
                    val key = entry.key
                    val page = progress.forChapter(key.account, key.album, key.chapter) ?: 0
                    ReadingSource.Offline(entry, withContext(Dispatchers.IO) { openLocal(entry, page) }) to page
                }
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: OfflineUnavailable) {
                toast.show("离线章节无法打开，请修复后重试", ToastTone.Failure)
            } catch (_: Exception) {
                toast.show("打开离线阅读失败，点击原入口重试", ToastTone.Failure)
            } finally {
                openingOffline = null
            }
        }
    }

    suspend fun showWork(id: Long, beforeOpen: () -> Unit) {
        val item = gateway.album(id).let { loaded ->
            val listed = catalog.item(id)
            val saved = favorites.item(id)
            loaded.copy(published = loaded.published ?: listed?.published ?: saved?.published,
                updated = loaded.updated ?: listed?.updated ?: saved?.updated)
        }
        coroutineContext.ensureActive()
        if (weeklyOpening && !catalog.weekly.isOpen) return
        beforeOpen()
        album = item
        try { progress.viewed(account?.uid, item) }
        catch (_: SQLiteException) { toast.show("浏览记录保存失败", ToastTone.Failure) }
    }

    fun openWork(id: Long, beforeOpen: () -> Unit = {}) = load { showWork(id, beforeOpen) }

    suspend fun openChapter(work: Album, target: ChapterLink) {
        enterReader { ReadingSource.Online(work, target.id, fetchEntryChapter(work.id, target.id)) to 0 }
    }

    moveFolders?.let { albumId ->
        FavoriteMoveDialog(gateway.favoriteDirectory, gateway::loadFavoriteDirectory, { moveFolders = null }) { folder ->
            gateway.manageFolder("move", folder = folder, album = albumId)
            favoritesNeedRefresh = true
            toast.show("已移动收藏", ToastTone.Success)
        }
    }
    if (manageFolders) {
        FavoriteFolderManager(gateway.favoriteDirectory, gateway::loadFavoriteDirectory,
            { manageFolders = false }, favorites::manageFolder)
    }

    if(showingPikaShelf && account!=null) PikaShelf(account.uid,{showingPikaShelf=false}, search={tag->
            tab=MainTab.Discover
            catalog.submit(CatalogQuery.Search(tag,3,catalog.query.order))
        })
    BackHandler(readerJob != null || transition != null || album != null || tab != MainTab.Discover || busy, onBack = ::back)
    val selectedAlbum = album
    LaunchedEffect(gateway, selectedAlbum?.id) {
        val shown = selectedAlbum ?: return@LaunchedEffect
        val latest = gateway.refreshedAlbum(shown.id) ?: run {
            // A new Activity has a new gateway, so an old in-flight refresh cannot be awaited.
            val fromRestore = restored?.album === shown || restored?.stack?.any { it === shown } == true
            if (!fromRestore || account == null || (shown.favorite != null && shown.liked != null)) return@LaunchedEffect
            try {
                val cached = gateway.album(shown.id)
                gateway.refreshedAlbum(shown.id) ?: cached
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@LaunchedEffect
            }
        }
        if (album === shown && shown.id !in favoriteRequests && shown.id !in likes.pending) {
            album = latest.copy(published = latest.published ?: shown.published, updated = latest.updated ?: shown.updated)
        }
    }
    val overview = selectedAlbum == null
    val loadingVisible = busy && showBusy && openingAlbum == null
    val discoverUnderStatusBar = overview && tab == MainTab.Discover
    // The covered browser keeps its normal safe area when the reader hides the system bars.
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
        .union(WindowInsets.ime).asPaddingValues()
    val topInset = insets.calculateTopPadding()
    val bottomInset = insets.calculateBottomPadding()
    val direction = LocalLayoutDirection.current
    val density = LocalDensity.current
    var navigationHeight by remember(bottomInset, density) { mutableStateOf(mainNavigationRowHeight + 1.dp + bottomInset) }
    val navigationGlass = rememberNavigationGlassBackdrop()
    val modalBlur = LocalJasmineModalBackdrop.current?.radius ?: 0.dp
    val screen: @Composable () -> Unit = {
        val blurRadius = maxOf(modalBlur, if (loadingVisible) 18.dp else 0.dp)
        val blur = if (canBlurBackdrop && blurRadius > 0.dp) Modifier.blur(blurRadius) else Modifier
        val pageInsets = Modifier.padding(
            start = insets.calculateStartPadding(direction), top = if (discoverUnderStatusBar) 0.dp else topInset,
            end = insets.calculateEndPadding(direction),
        )
        Box(Modifier.fillMaxSize().then(pageInsets).then(blur)) {
            val contentBottom = if (overview) navigationBackdrop(navigationHeight, navigationGlass)
                else Modifier.padding(bottom = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).asPaddingValues().calculateBottomPadding())
            Column(Modifier.fillMaxSize().then(contentBottom)) {
                if (selectedAlbum != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        Text(selectedAlbum.title, Modifier.align(Alignment.Center).fillMaxWidth(0.70f),
                            style = detailChapterTextStyle(), textAlign = TextAlign.Center,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BackIcon(::back)
                    }
                }
                when {
                    overview && tab == MainTab.Library -> {
                        recent?.let { saved ->
                            val colors = MaterialTheme.colorScheme
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = jasmineGutter, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerLow,
                                contentColor = colors.onSurface) {
                                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(48.dp).height(CoverFormat.Small.height)
                                        .clickable(enabled = !busy, role = Role.Button) { openWork(saved.albumId) }
                                        .semantics { contentDescription = "查看 ${saved.albumTitle} 详情" },
                                        contentAlignment = Alignment.Center) {
                                        BookCover(saved.albumId, gateway, Modifier, format = CoverFormat.Small, size = IntSize(160, 204))
                                    }
                                    Box(
                                        Modifier.weight(1f).heightIn(min = CoverFormat.Small.height)
                                            .clickable(enabled = !busy, role = Role.Button, onClickLabel = "继续阅读") { resume(saved) }.padding(horizontal = 8.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Text(saved.albumTitle, Modifier.weight(1f), maxLines = 1,
                                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                            Text("第 ${saved.page + 1} 页", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
                                        }
                                    }
                                }
                            }
                        }
                        val compactTabs = with(density) { viewportWidth.toDp() < 400.dp || fontScale > 1.1f }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = jasmineGutter - 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(if (compactTabs) 2.dp else 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                JasmineTab("离线书架", !showFavorites && !showSubscriptionUpdates, compact = compactTabs, onClick = {
                                    showSubscriptionUpdates = false
                                    showFavorites = false
                                })
                                JasmineTab("收藏", showFavorites && !showSubscriptionUpdates, compact = compactTabs, onClick = {
                                    showSubscriptionUpdates = false
                                    if (account == null) onAccount()
                                    else if (loginStatus == LoginStatus.Expired) onReauthenticateFavorites()
                                    else if (loginStatus != LoginStatus.Checking) {
                                        showFavorites = true
                                        if (favorites.items.isEmpty() && !favoritesNeedRefresh) favorites.fetch()
                                    }
                                })
                                if (account != null) {
                                    val label = if (unreadChapters > 0) "订阅更新（$unreadChapters）" else "订阅更新"
                                    JasmineTab(label, showSubscriptionUpdates, compact = compactTabs, onClick = { showSubscriptionUpdates = true })
                                }
                            }
                            if (showFavorites && !showSubscriptionUpdates) {
                                ShelfIconButton(JasmineGlyph.FolderManage, "管理收藏夹", !busy && !favorites.loginRequired) {
                                    manageFolders = true
                                }
                            }
                            if (!showFavorites && !showSubscriptionUpdates) {
                                ShelfIconButton(JasmineGlyph.Search, if (showShelfSearch) "收起书架搜索" else "搜索离线书架",
                                    tint = if (showShelfSearch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) {
                                    showShelfSearch = !showShelfSearch
                                }
                                ShelfIconButton(JasmineGlyph.Download, "下载队列", tint = LocalActionIconColors.current.download) {
                                    showDownloadQueue = true
                                }
                            }
                            if (account != null) {
                                ShelfIconButton(JasmineGlyph.Bookmark, "收藏标签", !busy) { showingPikaShelf = true }
                            }
                        }
                        HorizontalDivider(Modifier.padding(horizontal = jasmineGutter), color = MaterialTheme.colorScheme.outlineVariant)
                        if (showSubscriptionUpdates && account!=null) {
                            key(account.uid) { SubscriptionUpdates(account.uid, gateway, toast, navigationHeight) { id -> openWork(id) } }
                        } else if (showFavorites) {
                            CatalogScreen(favorites, gateway, canOpen = !busy, bottomPadding = navigationHeight,
                                openingAlbum = openingAlbum, onOpen = { id, beforeOpen ->
                                    if (!busy) {
                                        load {
                                            openingAlbum = id
                                            favorites.openFromList { showWork(id, beforeOpen) }
                                        }
                                    }
                                },
                                onReauthenticate = onReauthenticateFavorites)
                        } else {
                            val shelfAccount = account?.uid ?: 0L
                            offlineShelfUiState.SaveableStateProvider(shelfAccount) {
                                OfflineShelf(offlineStore, gateway, shelfAccount, busy, observing = readerEntry == null, open = ::openOffline,
                                    showSearch = showShelfSearch, editSearch = { showShelfSearch = true },
                                    showQueue = showDownloadQueue, closeQueue = { showDownloadQueue = false },
                                    openDetails = { openWork(it) },
                                    retry = { key ->
                                        if (key.account != 0L && (account?.uid != key.account || loginStatus != LoginStatus.Authenticated)) {
                                            toast.show("请切回任务所属账号和 API 线路后再恢复下载", ToastTone.Failure)
                                        } else submitDownload(key) { downloads.retry(key) }
                                    }, delete = downloads::delete,
                                    bottomPadding = navigationHeight, progress = progress, preferences = preferences, pause = downloads::pause, resume = downloads::resume, cancel = downloads::cancelIncomplete)
                            }
                        }
                    }
                    overview && tab == MainTab.History -> {
                        historyUiState.SaveableStateProvider(account?.uid ?: 0L) {
                            HistoryScreen(gateway, progress, account?.uid, historySnapshot, onAlbum = { openWork(it) }, onSearch = { entry ->
                                catalog.submit(CatalogQuery.Search(entry.query, entry.field, pikaCatalogOrder(entry.order)))
                                tab = MainTab.Discover
                            }, onResume = ::resume, bottomPadding = navigationHeight,
                                toast = toast, onCleared = { batch ->
                                    toast.show("已清空 ${batch.rows.size} 条${batch.group.records}", ToastTone.Success) {
                                        scope.launch {
                                            try {
                                                progress.restoreGroup(batch)
                                                historyRefresh++
                                            } catch (_: SQLiteException) { toast.show("恢复失败，请重试", ToastTone.Failure) }
                                        }
                                    }
                                }, refreshKey = historyRefresh)
                        }
                    }
                    selectedAlbum != null -> albumUiState.SaveableStateProvider(selectedAlbum.id) {
                        val saved = albumPosition?.takeIf { position ->
                            position.albumId == selectedAlbum.id && selectedAlbum.chapters.any { it.id == position.chapterId }
                        }
                        AlbumScreen(selectedAlbum, authorLists = authorLists.getOrPut(selectedAlbum.id) { AuthorLists(catalogScope) },
                            observing = transition == null, onRelated = { item -> load {
                            openingAlbum = item.id
                            val target = gateway.album(item.id)
                            detailStack.add(album ?: selectedAlbum)
                            album = target.copy(published = target.published ?: item.published, updated = target.updated ?: item.updated)
                            try { progress.viewed(account?.uid, target) }
                            catch (_: SQLiteException) { toast.show("浏览记录保存失败", ToastTone.Failure) }
                        } }, progress = progress, gateway = gateway, toast = toast, enabled = !busy, account = account,
                        onResume = saved?.let { position -> { openReadingPosition(position, selectedAlbum) } },
                        onPostingChanged = { postingComment = it },
                        onChapter = { openChapter(selectedAlbum, it) }, downloading = { id ->
                            DownloadKey(account?.uid ?: 0L, selectedAlbum.id, id) in submitting
                        }, onDownload = { chapter ->
                            val key = DownloadKey(account?.uid ?: 0L, selectedAlbum.id, chapter.id)
                            submitDownload(key) { downloads.enqueue(account?.uid, selectedAlbum, listOf(chapter)) }
                        }, onConfirmedDownload = { chapters ->
                            downloads.enqueue(account?.uid, selectedAlbum, chapters)
                        }, favoriteBusy = favoriteRequests[selectedAlbum.id] == true,
                        checkingFavorite = selectedAlbum.id in pendingFavorites, onFavorite = { toggleFavorite(selectedAlbum.id) }, onMove = {
                            moveFolders = selectedAlbum.id
                        }, likes = likes, onLikeSynced = { liked, count ->
                            updateDetails(selectedAlbum.id) { it.copy(liked = liked, likesCount = count, likes = count) }
                        }, onSearchTerm = { term, field ->
                            albumUiState.removeState(selectedAlbum.id)
                            album = null
                            detailStack.clear()
                            authorLists.clear()
                            tab = MainTab.Discover
                            catalog.submit(CatalogQuery.Search(term.trim().take(200), field, catalog.query.order))
                        })
                    }
                    tab == MainTab.Settings -> {
                        LazyColumn(contentPadding = PaddingValues(start = jasmineGutter, end = jasmineGutter,
                            top = 6.dp, bottom = 6.dp + navigationHeight),
                            verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            item {
                                SettingsGroup("账号") {
                                    val signedIn = loginStatus == LoginStatus.Authenticated
                                    val title = if (signedIn) account?.username.orEmpty().ifBlank { loginStatus.label } else loginStatus.label
                                    val detail = when (loginStatus) {
                                        LoginStatus.Authenticated -> "已登录"
                                        LoginStatus.Unverified -> account?.username.orEmpty()
                                        LoginStatus.Expired -> account?.username.orEmpty()
                                        else -> ""
                                    }
                                    SettingsRow(title, detail, JasmineGlyph.Account, !busy && loginStatus != LoginStatus.Checking,
                                        waiting = "正在验证登录".takeIf { loginStatus == LoginStatus.Checking },
                                        trailing = if (loginStatus == LoginStatus.Unverified || loginStatus == LoginStatus.ReadFailed) JasmineGlyph.Refresh else JasmineGlyph.Next,
                                        onClick = onAccount)
                                    if (loginStatus == LoginStatus.Unverified && validationDetail != null) {
                                        Text(validationDetail, Modifier.padding(horizontal = 12.dp),
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        TextButton(onClick = onNetworkSettings) {
                                            Text(if (recommendedRoute == null) "查看网络线路" else "可用线路：" + recommendedRoute.removePrefix("https://"))
                                        }
                                    }
                                    if (loginStatus == LoginStatus.Unverified) {
                                        TextButton(onClick = onLocalRelogin) { Text("管理账号") }
                                    }
                                    if (loginStatus == LoginStatus.ReadFailed) {
                                        TextButton(onClick = onLocalRelogin) { Text("重新登录") }
                                    }
                                    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                                    DailyCheckInCard(checkIn)
                                }
                            }
                            item {
                                SettingsGroup("阅读与外观") {
                                    var quality by remember { mutableStateOf(PikaApplication.quality()) }
                                    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp), verticalAlignment=Alignment.CenterVertically) {
                                        Text("Pika 图片画质",Modifier.weight(1f))
                                        JasmineSelect(listOf("original" to "原图","high" to "高","medium" to "中","low" to "低"),
                                            quality,plain=true,enabled=!busy,spacing=JasmineSelectSpacing.Compact) {
                                            quality=it
                                            PikaApplication.setQuality(it)
                                        }
                                    }
                                    SettingsRow("外观与阅读偏好", "${display.theme.label} · ${display.layout.label}",
                                        JasmineGlyph.Settings, !busy, onClick = onDisplaySettings)

                                }
                            }
                            item { CacheSettings(maintenance, toast) }
                            item {
                                SettingsGroup("下载与网络") {
                                    SettingsNumberSelect("同时下载章节数", DownloadConcurrency.options, downloadLimit,
                                        !busy, "章", NumberSetting.Downloads in savingSettings) { saveNumber(NumberSetting.Downloads, it) }
                                    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                                    val networkSummary = if (network.periodic) "定时寻优 · ${network.minutes} 分钟"
                                        else network.origin(NetworkRoute.Api).removePrefix("https://")
                                    SettingsRow("网络线路", networkSummary, JasmineGlyph.Network, !busy, onClick = onNetworkSettings)
                                }
                            }
                        }
                    }
                    else -> {
                        CatalogScreen(catalog, gateway, canOpen = !busy, bottomPadding = navigationHeight,
                            statusBarInset = topInset, onSearch = { searchOpen = true }, openingAlbum = openingAlbum,
                            cancelWeeklyOpen = { if (weeklyOpening) job?.cancel() },
                            onOpen = { id, beforeOpen ->
                                if (!busy) {
                                    val source = if (catalog.weekly.isOpen) catalog.weekly.catalog else catalog
                                    if (source != null) load {
                                        weeklyOpening = source !== catalog
                                        openingAlbum = id
                                        source.openFromList { showWork(id, beforeOpen) }
                                    }
                                }
                            })
                    }
                }
            }
            if (overview) MainNavigation(
                tab, enabled = !busy, bottomInset = bottomInset, backdrop = navigationGlass,
                modifier = Modifier.align(Alignment.BottomCenter),
                onSizeChanged = { navigationHeight = with(density) { it.height.toDp() } },
            ) { selected ->
                tab = selected
            }
        }
    }
    val background = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().onSizeChanged { viewportWidth = it.width }) {
        val coverBrowser = transition == ReaderTransition.Reading || transition == ReaderTransition.Exiting
        Box(Modifier.fillMaxSize().zIndex(if (transition == ReaderTransition.Entering) 1f else 0f)
            .graphicsLayer {
                alpha = when (transition) {
                    ReaderTransition.Entering -> outgoingOpacity.value
                    ReaderTransition.Reading -> 0f
                    else -> 1f
                }
            }
            .background(background)
            .then(if (coverBrowser) Modifier.semantics { hideFromAccessibility() } else Modifier)
            .drawWithContent {
                drawContent()
                browserFrame?.complete(Unit)
            }) {
            screen()
            if (loadingVisible) JasmineLoadingOverlay()
            JasmineToastHost(toast)
        }
        readerEntry?.let { entry ->
            DisposableEffect(entry) { onDispose { entry.pages.release() } }
            LaunchedEffect(entry, account?.uid) {
                val drawn = withTimeoutOrNull(2500) { entry.firstFrame.await() } != null
                withFrameNanos { }
                if (awaitingReaderDraw === entry) {
                    awaitingReaderDraw = null
                    if (!drawn) toast.show("阅读画面准备超时", ToastTone.Failure)
                }
                entry.firstImage = null
            }
            val interactive = transition == ReaderTransition.Reading
            JasmineTheme(true) {
                Surface(
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        alpha = if (transition == ReaderTransition.Exiting) 1f - outgoingOpacity.value else 1f
                    }.then(if (!interactive) Modifier.semantics { hideFromAccessibility() } else Modifier),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val onFirstFrame = { entry.firstFrame.complete(Unit); Unit }
                    when (val source = entry.source) {
                        is ReadingSource.Offline -> {
                            val (download, local) = source
                            val catalogRead = rememberLocalRead(emptyList<Long>(), remember { kotlinx.coroutines.flow.flowOf(Unit) },
                                download.key.account, download.key.album) {
                                progress.catalogs(download.key.account, download.key.album)[download.key.album].orEmpty()
                            }
                            val savedOrder = catalogRead.value
                            LaunchedEffect(catalogRead.failed, catalogRead.revision) {
                                if (catalogRead.failed) toast.show("章节顺序读取失败", ToastTone.Failure, actionLabel = "重试") { catalogRead.retry() }
                            }
                            val siblingRead = rememberLocalRead(emptyList<DownloadEntry>(), OfflineStore.changes,
                                download.key.account, download.key.album) {
                                withContext(Dispatchers.IO) {
                                    offlineStore.readyChapters(download.key.account, download.key.album)
                                }
                            }
                            val siblings = remember(savedOrder, siblingRead.value) {
                                val order = savedOrder.withIndex().associate { it.value to it.index }
                                siblingRead.value.sortedBy { order[it.key.chapter] ?: Int.MAX_VALUE }
                            }
                            LaunchedEffect(siblingRead.failed, siblingRead.revision) {
                                if (siblingRead.failed) toast.show("离线目录读取失败", ToastTone.Failure, actionLabel = "重试") { siblingRead.retry() }
                            }
                            val chapters = remember(siblings) { siblings.map { ChapterLink(it.key.chapter, it.chapterTitle) } }
                            val directory = remember(savedOrder, chapters) {
                                val available = chapters.associateBy { it.id }
                                savedOrder.map { available[it] ?: ChapterLink(it, "") }
                            }
                            ChapterPages(entry, gateway.cache,
                                adjacent = { part, ahead ->
                                    val position = savedOrder.indexOf(part.id)
                                    val id = if (position >= 0) savedOrder.getOrNull(position + if (ahead) 1 else -1)
                                        else if (ahead) (part.data as ReadingSource.Offline).chapter.next?.id
                                        else siblings.firstOrNull { it.nextId == part.id }?.key?.chapter
                                    chapters.firstOrNull { it.id == id }
                                },
                                loadPart = { link, _ ->
                                    val target = siblings.first { it.key.chapter == link.id }
                                    val localChapter = withContext(Dispatchers.IO) { openLocal(target) }
                                    ReaderPart(ReadingSource.Offline(target, localChapter), gateway.offlinePages(localChapter) { offlineStore.flagDamage(target.key, it) })
                                },
                                progress = progress, accountId = account?.uid, albumId = download.key.album, offlineStore = offlineStore,
                                onBookmark = { mark, width ->
                                    withReaderWait {
                                        val next = siblings.first { it.key.chapter == mark.chapter }
                                        val loaded = withContext(Dispatchers.IO) { openLocal(next, mark.page) }
                                        readerEntry = prepareEntry(ReadingSource.Offline(next,loaded),mark.page,width,SystemClock.elapsedRealtime())

                                    }
                                }, openedAt = entry.openedAt, startPage = entry.page, display = display,
                                onBack = ::back, onSettings = onDisplaySettings, settingsOpen = settingsOpen, interactive = interactive,
                                firstImage = entry.firstImage, onFirstFrame = onFirstFrame,
                                restoreAnchor = entry.anchor, onRefresh = { active, index, width, anchor, current -> refreshReader(entry, active, index, width, anchor, current) },
                                fullCatalog = album?.id == download.key.album,
                                endCatalog = album?.takeIf { it.id == download.key.album }?.chapters
                                    ?: directory.takeIf { it.any { link -> link.id == download.key.chapter } }
                                    ?: listOfNotNull(ChapterLink(download.key.chapter, local.title), local.next),
                                onEndReturn = ::back, returnLabel = if (album?.id == download.key.album) "返回详情" else "返回书架",
                                chapters = chapters, canSwitch = interactive,
                                onChapter = { target, width ->
                                    withReaderWait {
                                        val next = siblings.first { it.key.chapter == target.id }
                                        val openedAt = SystemClock.elapsedRealtime()
                                        val loaded = withContext(Dispatchers.IO) { openLocal(next) }
                                        readerEntry = prepareEntry(ReadingSource.Offline(next, loaded), 0, width, openedAt)

                                    }
                                },
                            ) { id, page ->
                                progress.save(account?.uid, ReadingPosition(download.key.album, download.albumTitle, id, page))
                            }
                        }
                        is ReadingSource.Online -> {
                            val work = source.album
                            val chapterIndex = remember(entry) { work.chapters.withIndex().associate { it.value.id to it.index } }
                            // Keep a full reversal of the largest window without retaining its bitmaps.
                            val manifests = remember(entry) {
                                object : android.util.LruCache<Long, Chapter>(64) {
                                    override fun sizeOf(key: Long, value: Chapter) = value.pageCount.coerceAtLeast(1)
                                }
                            }
                            ChapterPages(entry, gateway.cache,
                                adjacent = { part, ahead ->
                                    val i = chapterIndex[part.id] ?: -1
                                    if (i < 0) null else work.chapters.getOrNull(i + if (ahead) 1 else -1)
                                },
                                loadPart = { link, priority ->
                                    val loaded = manifests.get(link.id) ?: gateway.backgroundChapter(work.id, link.id, priority).also {
                                        require(it.pageCount > 0)
                                        if (it.pageCount <= manifests.maxSize()) manifests.put(link.id, it)
                                    }
                                    var opened: ChapterPageCache? = null
                                    try {
                                        val cache = withContext(Dispatchers.IO) {
                                            gateway.onlinePages(loaded).also { opened = it }
                                        }
                                        ReaderPart(ReadingSource.Online(work, link.id, loaded), cache)
                                    } catch (e: Throwable) {
                                        opened?.release()
                                        throw e
                                    }
                                },
                                progress = progress, accountId = account?.uid, albumId = work.id,
                                onBookmark = { mark, width ->
                                    withReaderWait {
                                        val target = gateway.chapter(work.id,mark.chapter)
                                        require(mark.page in 0 until target.pageCount)
                                        readerEntry = prepareEntry(ReadingSource.Online(work,mark.chapter,target),mark.page,width,SystemClock.elapsedRealtime())

                                    }
                                }, openedAt = entry.openedAt, startPage = entry.page, display = display,
                                onBack = ::back, onSettings = onDisplaySettings, settingsOpen = settingsOpen, interactive = interactive,
                                firstImage = entry.firstImage, onFirstFrame = onFirstFrame,
                                restoreAnchor = entry.anchor, onRefresh = { active, index, width, anchor, current -> refreshReader(entry, active, index, width, anchor, current) },
                                endCatalog = work.chapters, onEndReturn = { if (album?.id != work.id) album = work; back() }, returnLabel = "返回详情", chapters = work.chapters, canSwitch = interactive,
                                onChapter = { target, width ->
                                    withReaderWait {
                                        val openedAt = SystemClock.elapsedRealtime()
                                        val next = ReadingSource.Online(work, target.id, gateway.chapter(work.id, target.id))
                                        readerEntry = prepareEntry(next, 0, width, openedAt)

                                    }
                                },
                            ) { id, page ->
                                progress.save(account?.uid, ReadingPosition(work.id, work.title, id, page))
                            }
                        }
                    }
                }
            }
        }
        val loadingFrame = entryLoadingFrame
        val waitingInReader = transition == ReaderTransition.Reading &&
            (readerJob != null || awaitingReaderDraw != null)
        if (loadingFrame != null) {
            JasminePageLoading(
                Modifier.graphicsLayer { alpha = entryLoadingOpacity.value }.drawWithContent {
                    drawContent()
                    loadingFrame.complete(SystemClock.elapsedRealtime())
                },
            )
        } else if (waitingInReader && loadingHasWaited(150)) {
            JasminePageLoading()
        }
        if (readerJob != null || awaitingReaderDraw != null || transition == ReaderTransition.Exiting) {
            Box(Modifier.fillMaxSize().zIndex(2f).pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            })
        }
    }

    DiscoverSearch(searchOpen, progress, account?.uid, catalog.query as? CatalogQuery.Search,
        onDismiss = { searchOpen = false }, onSearch = {
            catalog.submit(it)
            searchOpen = false
        })
}

private const val readerTransitionMillis = 140
private const val readerEntryLoadingDelayMillis = 120L
private const val readerEntryLoadingMinimumMillis = 240L
private const val readerEntryLoadingFadeMillis = 120

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChapterPages(source: ReadingEntry, readerCache: ReaderCache, adjacent: (ReaderPart, Boolean) -> ChapterLink?, loadPart: suspend (ChapterLink, ReadQueue.Priority) -> ReaderPart,
    progress: ReadingProgress, accountId: Long?, albumId: Long,
    onBookmark: suspend (PageBookmark,Int)->Unit, openedAt: Long, startPage: Int,
    display: DisplaySettings, onBack: () -> Unit, onSettings: () -> Unit,
    interactive: Boolean, settingsOpen: Boolean, firstImage: ReaderPage?, onFirstFrame: () -> Unit,
    restoreAnchor: ReaderAnchor?, onRefresh: suspend (ReadingSource, Int, Int, ReaderAnchor, () -> Boolean) -> Unit,
    offlineStore: OfflineStore? = null, fullCatalog: Boolean = true, endCatalog: List<ChapterLink>?, onEndReturn: () -> Unit, returnLabel: String, chapters: List<ChapterLink>, canSwitch: Boolean, onChapter: suspend (ChapterLink, Int) -> Unit,
    onPosition: suspend (Long, Int) -> Unit) {
    val window = remember(source) { ChapterWindow(ReaderPart(source.source, source.pages)) }
    DisposableEffect(window) { onDispose { window.dispose() } }
    val part = window.current
    LaunchedEffect(part, accountId, interactive, part.hasVisibleImage) {
        if (!interactive || accountId == null || !part.hasVisibleImage) return@LaunchedEffect
        if (!Subscriptions.load(accountId)) return@LaunchedEffect
        val generation = Subscriptions.entries(accountId)[albumId]?.generation ?: return@LaunchedEffect
        val remoteId = when (val active = part.data) {
            is ReadingSource.Online -> active.chapter.payload.optString("remote_id")
            is ReadingSource.Offline -> active.chapter.remoteId
        }
        Subscriptions.acknowledge(accountId, albumId, remoteId, generation)
    }
    val currentChapterId = part.id
    val title = part.title
    val pageCount = part.data.pageCount
    val pagesCache = part.cache
    val sequence = remember(window.parts) { PageSequence(window.parts) }
    var showBookmarks by remember(source) { mutableStateOf(false) }
    var bookmarks by remember(source,accountId) { mutableStateOf(emptyList<PageBookmark>()) }
    var bookmarkBusy by remember(source) { mutableStateOf(false) }
    val bookmarkScope = key(source) { rememberCoroutineScope() }
    val bookmarkToast = remember { JasmineToastState() }
    val lastDrawn = part.lastDrawn
    LaunchedEffect(part, interactive) {
        val local = part.data as? ReadingSource.Offline ?: return@LaunchedEffect
        if (!interactive || offlineStore == null) return@LaunchedEffect
        try {
            withContext(Dispatchers.IO) {
                offlineStore.validateRemaining(local.entry, local.chapter, if (part === window.origin) startPage else 0)
            }
        } catch (_: SQLiteException) {
            bookmarkToast.show("离线章节校验失败", ToastTone.Failure)
        }
    }
    var bookmarkReadFailed by remember(source, accountId) { mutableStateOf(false) }
    // Undo stays available while switching chapters of the same book.
    val undoScope = key(accountId, albumId) { rememberCoroutineScope() }
    var bookmarkRevision by remember(accountId, albumId) { mutableIntStateOf(0) }
    suspend fun readBookmarks() {
        try {
            bookmarks = progress.bookmarks(accountId, albumId)
            bookmarkReadFailed = false
        } catch (_: SQLiteException) {
            bookmarkReadFailed = true
        }
    }
    LaunchedEffect(source, accountId, showBookmarks, bookmarkRevision) { readBookmarks() }
    fun bookmarkAction(action:suspend ()->Unit) {
        if(bookmarkBusy)return
        bookmarkBusy=true
        bookmarkScope.launch {
            try { action(); readBookmarks() }
            catch(e:CancellationException){throw e}
            catch(_:Exception){bookmarkToast.show("书签操作失败，请重试",ToastTone.Failure)}
            finally{bookmarkBusy=false}
        }
    }
    var refreshJob by remember(source) { mutableStateOf<Job?>(null) }
    val refreshing = refreshJob != null
    var pageFraction by remember(source) { mutableFloatStateOf(restoreAnchor?.fraction ?: 0f) }
    var leadingPage by remember(source, display.layout, display.direction) { mutableStateOf<StripPage?>(null) }
    val firstFrame = remember(source) { AtomicBoolean(false) }
    val initialPage = remember(source) { startPage.coerceIn(0, pageCount - 1) }
    var visiblePage by remember(source) { mutableIntStateOf(initialPage) }
    var zoom by remember(source, display.layout, display.direction) {
        mutableStateOf(restoreAnchor?.zoom?.let { saved -> firstImage?.let { ReaderZoom.restore(saved, it, initialPage) } })
    }
    var showControls by remember { mutableStateOf(restoreAnchor?.controls == true) }
    var showChapters by remember(source) { mutableStateOf(false) }
    suspend fun readEnd(stopped: Boolean) {
        val eligible = stopped && interactive && !settingsOpen && lastDrawn && !showBookmarks && !showChapters && !part.markedAtEnd
        awaitReadingEnd(eligible) {
            try {
                progress.mark(accountId, albumId, listOf(part.id), true)
                part.markedAtEnd = true
            } catch (_: SQLiteException) {
                bookmarkToast.show("已读状态保存失败", ToastTone.Failure)
            }
        }
    }
    var viewportOrigin by remember { mutableStateOf(Offset.Zero) }
    var stripZoom by remember(source, display.layout, display.direction) { mutableFloatStateOf(restoreAnchor?.stripScale ?: 1f) }
    var panX by remember(source, display.layout, display.direction) { mutableFloatStateOf(restoreAnchor?.pan ?: 0f) }
    fun currentAnchor() = ReaderAnchor(pageFraction, stripZoom, panX, zoom?.snapshot(), showControls)
    SideEffect {
        source.snapshot = {
            val top = leadingPage?.takeIf { zoom == null && it.part in window.parts }
            ReaderSnapshot(top?.part?.data ?: window.current.data, top?.index ?: visiblePage, currentAnchor())
        }
    }
    val knownSizes = part.sizes
    val preloadActive = interactive && readerCache.foreground
    val budget = readerCache.budget
    val maxPreloads = minOf(display.preloadConcurrency,
        if (part.data is ReadingSource.Online) readerCache.networkLimit else 6,
        when (budget) {
            ReaderBudget.Tight -> 1
            ReaderBudget.Normal -> 3
            else -> 6
        })
    var hasDrawnPage by remember(source) { mutableStateOf(false) }
    var visibleKeys by remember(source, display.layout, display.direction) { mutableStateOf(emptyList<Any?>()) }
    val visibleRange = remember(sequence, visibleKeys) { sequence.range(visibleKeys) }
    val controlInsets = WindowInsets.systemBarsIgnoringVisibility
        .union(WindowInsets.displayCutout).union(WindowInsets.systemGestures)
    val density = LocalDensity.current
    val edgeTop = controlInsets.getTop(density)
    val edgeBottom = controlInsets.getBottom(density)

    fun readerBack() {
        when {
            zoom != null -> zoom = null
            stripZoom > 1f -> { stripZoom = 1f; panX = 0f }
            showControls -> showControls = false
            else -> onBack()
        }
    }
    BackHandler(enabled = interactive, onBack = ::readerBack)
    fun reportPosition(page: StripPage) {
        if (!interactive || zoom != null || page.part !in window.parts) return
        if (window.current !== page.part || visiblePage != page.index) refreshJob?.cancel()
        window.current = page.part
        visiblePage = page.index
    }
    LaunchedEffect(source, interactive) {
        if (!interactive) return@LaunchedEffect
        var saved: Pair<Long, Int>? = null
        suspend fun persist(value: Pair<Long, Int>) {
            if (value == saved) return
            try {
                onPosition(value.first, value.second)
                saved = value
            } catch (e: SQLiteException) { Log.w("JasmineReader", "Progress save failed", e) }
        }
        try {
            snapshotFlow { window.current.id to visiblePage }.conflate().collect {
                persist(it)
                delay(200)
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { persist(window.current.id to visiblePage) }
        }
    }
    var forward by remember(source) { mutableStateOf(true) }
    val toggleControls: (Offset, IntSize) -> Unit = { anchor, viewport ->
        if (anchor.x in viewport.width * 0.2f..viewport.width * 0.8f &&
            anchor.y >= edgeTop && anchor.y < viewport.height - edgeBottom) showControls = !showControls
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(display.backdrop.color)
            .onGloballyPositioned { viewportOrigin = it.positionInRoot() }
    ) {
        val (left, right) = display.readerEdges(constraints.maxWidth)
        val widthPx = (constraints.maxWidth - left - right).coerceAtLeast(1)
        val inset = with(density) { Modifier.absolutePadding(left = left.toDp(), right = right.toDp()).clipToBounds() }
        val imageOrigin = viewportOrigin + Offset(left.toFloat(), 0f)
        val vertical = display.direction == ReaderDirection.Vertical
        val reverse = display.direction == ReaderDirection.RightToLeft
        val pagerMode = display.layout == ReaderLayout.Gallery
        val crop = (-display.horizontalMargin(constraints.maxWidth, density.density)).coerceAtLeast(0)
        val sampleWidth = widthPx + crop * 2
        // Center the wider page inside the clipped viewport. Fit still limits gallery height.
        val pageInset = if (crop == 0) inset else inset.requiredWidth(with(density) { sampleWidth.toDp() })
        val extent = with(density) { (if (vertical) maxHeight else maxWidth).roundToPx().coerceAtLeast(1) }
        val preloadCount = display.preloadCount
        val before = if (display.continuous) adjacent(part, false) else null
        val after = if (display.continuous) adjacent(part, true) else null
        val pending = remember(window) { mutableStateMapOf<Long, Boolean>() }
        val reverseCount = reversePreload(preloadCount)
        val previousBudget = if (forward) reverseCount else preloadCount
        val nextBudget = if (forward) preloadCount else reverseCount
        val previousEdge = sequence.parts.first()
        val nextEdge = sequence.parts.last()
        val previousLink = if (display.continuous) adjacent(previousEdge, false) else null
        val nextLink = if (display.continuous) adjacent(nextEdge, true) else null
        LaunchedEffect(sequence, visibleRange, part, display.continuous, previousBudget, nextBudget) {
            if (window.parts != sequence.parts) return@LaunchedEffect
            if (!display.continuous) window.trim(listOf(part))
            else if (!visibleRange.isEmpty()) {
                val retained = if (preloadCount == 0) {
                    // Keep one adjacent manifest on either side for continuous reading.
                    val center = sequence.parts.indexOf(part)
                    sequence.parts.filterIndexed { index, _ -> kotlin.math.abs(index - center) <= 1 }
                } else sequence.retained(visibleRange, previousBudget, nextBudget)
                window.trim(retained)
            }
            val edges = setOfNotNull(previousLink?.id, nextLink?.id)
            window.failures.keys.retainAll(edges)
            window.retries.keys.retainAll(edges)
        }
        // Each side advances one chapter at a time, stopping at the first gap or failed link.
        for (ahead in listOf(forward, !forward)) {
            val edge = if (ahead) nextEdge else previousEdge
            val target = (if (ahead) nextLink else previousLink) ?: continue
            if (!preloadActive || !hasDrawnPage || showChapters || showBookmarks || visibleRange.isEmpty() ||
                sequence.parts.any { it.id == target.id }) continue
            val remaining = if (ahead) sequence.count - 1 - visibleRange.last else visibleRange.first
            val budget = if (ahead) nextBudget else previousBudget
            if (budget == 0) {
                if (edge !== part || remaining > 2) continue
            } else if (remaining >= budget) continue
            key(ahead, target.id) {
                LaunchedEffect(window, edge, window.retries[target.id]) {
                    if (window.failures[target.id] == true) return@LaunchedEffect
                    pending[target.id] = true
                    var loaded: ReaderPart? = null
                    try {
                        val priority = if (edge === part && ahead == forward) ReadQueue.Priority.Adjacent
                            else ReadQueue.Priority.Prefetch
                        val newPart = if (target.id == window.origin.id) window.origin else loadPart(target, priority)
                        loaded = newPart
                        coroutineContext.ensureActive()
                        require(newPart.data.pageCount > 0)
                        val activeEdge = if (ahead) window.parts.last() else window.parts.first()
                        if (activeEdge === edge && window.parts.none { it.id == target.id }) {
                            window.parts = if (ahead) window.parts + newPart else listOf(newPart) + window.parts
                            loaded = null
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { window.failures[target.id] = true }
                    finally {
                        if (loaded !== window.origin) loaded?.cache?.release()
                        pending.remove(target.id)
                    }
                }
            }
        }
        var fastScroll by remember(source) { mutableStateOf(false) }
        val latestSequence by rememberUpdatedState(sequence)
        val latestRange by rememberUpdatedState(visibleRange)
        LaunchedEffect(source, preloadCount, maxPreloads, budget, sampleWidth, showChapters, preloadActive, display.layout, display.direction) {
            fastScroll = false
            if (!preloadActive || showChapters) return@LaunchedEffect
            val running = mutableMapOf<StripPage, Job>()
            // Remember how far each page was prepared until it leaves the window.
            val attempted = mutableMapOf<StripPage, PreloadStep>()
            var revision by mutableIntStateOf(0)
            var previous: StripPage? = null
            var lastChange = 0L
            var rapid by mutableStateOf(false)
            var settle: Job? = null
            var allowDistant = budget >= ReaderBudget.High
            var idleFill: Job? = null
            snapshotFlow {
                if (hasDrawnPage) Triple(latestSequence, latestRange to forward, revision to fastScroll) else null
            }.collect { update ->
                if (update == null) return@collect
                val (sequence, edge) = update
                if (edge.first.isEmpty()) return@collect
                val first = sequence.page(edge.first.first)
                if (previous != first) {
                    val now = SystemClock.elapsedRealtime()
                    val old = previous
                    val elapsed = now - lastChange
                    val skipped = old != null && old.part === first.part && kotlin.math.abs(old.index - first.index) > 1
                    rapid = old != null && (elapsed < 75 || skipped)
                    fastScroll = old != null && (elapsed < 135 || skipped)
                    previous = first
                    lastChange = now
                    // On smaller devices postpone speculative work while pages are changing.
                    if (budget < ReaderBudget.High && preloadCount > 4) {
                        allowDistant = false
                        idleFill?.cancel()
                        idleFill = launch {
                            delay(950)
                            allowDistant = true
                            revision++
                        }
                    }
                    settle?.cancel()
                    if (fastScroll) settle = launch { delay(160); rapid = false; fastScroll = false }
                }
                // Rebuild only the waiting list. Keep in-flight work shared with visible cells.
                val targets = linkedMapOf<StripPage, PreloadStep>()
                fun add(ahead: Boolean, distance: Int, step: PreloadStep) {
                    val index = if (ahead) edge.first.last + distance else edge.first.first - distance
                    if (index in 0 until sequence.count) targets[sequence.page(index)] = step
                }
                val main = when {
                    rapid -> minOf(2, preloadCount)
                    !allowDistant -> minOf(4, preloadCount)
                    else -> preloadCount
                }
                val reverse = when {
                    rapid -> 0
                    fastScroll -> minOf(1, reverseCount)
                    else -> reverseCount
                }
                if (main >= 1) add(edge.second, 1, PreloadStep.Next)
                if (main >= 2) add(edge.second, 2, PreloadStep.Near)
                val nearest = targets.keys.toList()
                for (distance in 3..main) add(edge.second, distance, if ((fastScroll || budget < ReaderBudget.High) && distance > 3) PreloadStep.File else PreloadStep.Spare)
                for (distance in 1..reverse) add(!edge.second, distance, PreloadStep.Spare)

                val visible = edge.first.map(sequence::page)
                for (owner in sequence.parts) {
                    if (visible.none { it.part === owner }) owner.cache.clearPreferred()
                    owner.cache.keepNear(nearest.filter { it.part === owner }.map { it.index }, sampleWidth)
                }
                attempted.keys.retainAll(targets.keys)
                running.values.removeAll { it.isCompleted }
                for ((page, task) in running.toMap()) {
                    if (page !in targets && page !in visible) task.cancel()
                }
                for ((page, step) in targets) {
                    if (running.size >= maxPreloads) break
                    val (owner, local) = page
                    if (page in running || attempted[page]?.let { it >= step } == true) continue
                    if (owner.cache.peek(local, sampleWidth) != null) continue
                    val job = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        try {
                            val loc = owner.cache.warmFile(local)
                            owner.sizes[local] = IntSize(loc.width, loc.height)
                            if (step != PreloadStep.File && budget != ReaderBudget.Tight) owner.cache.warmImage(local, sampleWidth)
                            attempted[page] = step
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { attempted[page] = step }
                    }
                    running[page] = job
                    job.invokeOnCompletion { running.remove(page); revision++ }
                    job.start()
                }
            }
        }
        val viewport = IntSize(widthPx, constraints.maxHeight)
        LaunchedEffect(viewport, sampleWidth) {
            zoom = zoom?.resized(viewport, pagerMode || !vertical, sampleWidth)
            val limit = widthPx * (stripZoom - 1f) / 2f
            panX = panX.coerceIn(-limit, limit)
        }

        fun zoomPage(owner: ReaderPart, page: ReaderPage, index: Int, origin: Offset, scale: Float,
            anchor: Offset, pan: Offset, factor: Float, pinch: Boolean) {
            if (viewport.width <= 0 || viewport.height <= 0) return
            refreshJob?.cancel()
            val active = zoom?.takeIf { window.current === owner && it.index == index }
                ?: ReaderZoom(page, index, viewport, scale, origin - imageOrigin, pinch, sampleWidth)
            zoom = active.takeIf { it.apply(anchor - imageOrigin, pan, factor) }
            if (zoom != null) {
                window.current = owner
                visiblePage = index
            }
        }
        LaunchedEffect(display.disablePinch) {
            if (!display.disablePinch) return@LaunchedEffect
            val active = zoom
            if (active?.pinched == true) {
                val initial = active.scale
                Animatable(1f).animateTo(0f, tween(150)) {
                    active.restoreScale(initial, value)
                }
                if (zoom === active) zoom = null
            }
            if (stripZoom > 1f) {
                val start = stripZoom
                val pan = panX
                Animatable(1f).animateTo(0f, tween(150)) {
                    stripZoom = 1f + (start - 1f) * value
                    panX = pan * value
                }
            }
        }
        val zoomable = display.layout == ReaderLayout.ZoomScroll
        val transformation = rememberTransformableState { zoomChange, pan, _ ->
            refreshJob?.cancel()
            stripZoom = (stripZoom * zoomChange).coerceIn(1f, 3f)
            val limit = widthPx * (stripZoom - 1f) / 2f
            panX = (panX + pan.x).coerceIn(-limit, limit)
        }
        val strip = if (zoomable && !display.disablePinch) Modifier.transformable(transformation, canPan = { delta ->
            stripZoom > 1f && kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)
        }) else Modifier

        val scope = rememberCoroutineScope()
        var pendingEnd by remember(source) { mutableStateOf(false) }
        var endFailed by remember(source) { mutableStateOf(false) }
        val chapterIndex = endCatalog?.indexOfFirst { it.id == currentChapterId } ?: -1
        val next = if (fullCatalog && chapterIndex >= 0) endCatalog?.getOrNull(chapterIndex + 1)
            else (part.data as? ReadingSource.Offline)?.chapter?.next
        val available = next == null || chapters.any { it.id == next.id }
        val endAction: @Composable () -> Unit = {
            val label = when {
                next == null -> returnLabel
                !available -> "下一话未下载"
                endFailed -> "重试 · ${next.title}"
                else -> "下一话 · ${next.title}"
            }
            TextButton(enabled = interactive && available && !pendingEnd, onClick = {
                if (next == null) onEndReturn() else {
                    pendingEnd = true
                    scope.launch {
                        try { onChapter(next, sampleWidth) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { endFailed = true }
                        finally { pendingEnd = false }
                    }
                }
            }) { Text(label) }
        }
        var jump by remember(source) { mutableStateOf<Int?>(null) }
        val cell: @Composable (Int, Modifier, Boolean, Boolean, Boolean) -> Unit = { position, modifier, fitWindow, visible, primary ->
            val (owner, index) = sequence.page(position)
            val cache = owner.cache
            if (owner.size(index) == null && !fitWindow) {
                LaunchedEffect(owner, index) {
                    owner.cache.cachedSize(index)?.let { owner.sizes[index] = it }
                }
            }
            PageCell(owner, index, sampleWidth, cache::page, modifier.then(pageInset),
                fitWindow, stripZoom, panX, wasDisplayed = cache.wasDisplayed(index),
                // The entry transition already fades the entire canvas over its source.
                entryTransition = !interactive && owner === window.origin && index == initialPage && firstImage != null,
                allowPinch = !zoomable && !display.disablePinch, doubleTap = display.doubleTap, primaryFeedback = primary,
                fast = fastScroll, visible = visible, backdrop = display.backdrop.color,
                preparedPage = firstImage.takeIf { owner === window.origin && index == initialPage } ?: cache.peek(index, sampleWidth),
                knownSize = owner.size(index) ?: remember(owner, index) {
                    fun estimate(size: IntSize?) = size?.takeIf { it.width > 0 && it.height in 1..it.width * 4 }
                    (1..3).firstNotNullOfOrNull { estimate(owner.size(index - it)) ?: estimate(owner.size(index + it)) }
                        ?: (1..3).firstNotNullOfOrNull { distance ->
                            listOf(position - distance, position + distance).firstNotNullOfOrNull { i ->
                                if (i !in 0 until sequence.count) null else sequence.page(i).let { estimate(it.part.size(it.index)) }
                            }
                        }
                },
                onSizeKnown = { owner.sizes[index] = it },
                onTap = { toggleControls(it - imageOrigin, viewport) },
                onShowControls = { showControls = !showControls },
                onZoom = { page, origin, scale, anchor, pan, factor, pinch ->
                    zoomPage(owner, page, index, origin, scale, anchor, pan, factor, pinch)
                },
                onDraw = {
                    if (visible) {
                        cache.displayed(index)
                        if (!owner.hasVisibleImage) owner.hasVisibleImage = true
                    }
                    if (visible && index == owner.data.pageCount - 1) owner.lastDrawn = true
                    if (visible && !hasDrawnPage) hasDrawnPage = true
                    if (visible && owner === window.origin && index == initialPage && firstFrame.compareAndSet(false, true)) {
                        onFirstFrame()
                        if (BuildConfig.DEBUG) Log.d("JasmineReader", "First page drawn in ${SystemClock.elapsedRealtime() - openedAt} ms")
                    }
                })
        }
        val boundary: @Composable (ChapterLink) -> Unit = { target ->
            if (window.failures[target.id] == true) {
                JasmineRetryIcon("重新加载相邻章节") {
                    window.failures.remove(target.id)
                    window.retries[target.id] = (window.retries[target.id] ?: 0) + 1
                }
            } else if (pending[target.id] == true) JasmineLoadingDots("正在加载相邻章节")
        }
        var headerHeight by remember { mutableStateOf(48.dp) }
        val modalRadius = LocalJasmineModalBackdrop.current?.radius ?: 0.dp
        val canvasEffect = when {
            canBlurBackdrop && modalRadius > 0.dp -> Modifier.blur(modalRadius)
            showControls -> topBarBackdrop(headerHeight, bottomCorner = 16.dp)
            else -> Modifier
        }
        Box(Modifier.fillMaxSize().then(canvasEffect).pointerInput(source, edgeTop, edgeBottom, left, right) {
            detectTapGestures {
                if (it.x < left || it.x >= size.width - right) showControls = !showControls
                else toggleControls(it, size)
            }
        }) {
            key(source, display.layout, display.direction) {
                val pageAtEntry = remember { sequence.start(part) + visiblePage.coerceIn(0, pageCount - 1) }
                // A whole chapter can exceed the lazy layout's key lookup range.
                val previousSequence = remember { java.util.concurrent.atomic.AtomicReference(sequence) }
                if (pagerMode) {
                    val pages = rememberPagerState(initialPage = pageAtEntry) { sequence.count }
                    androidx.compose.runtime.SideEffect {
                        val old = previousSequence.getAndSet(sequence)
                        if (old !== sequence && pages.currentPage in 0 until old.count) {
                            val anchor = old.page(pages.currentPage)
                            if (anchor.part in sequence.parts) {
                                val target = sequence.start(anchor.part) + anchor.index
                                if (target != pages.currentPage) pages.requestScrollToPage(target, pages.currentPageOffsetFraction)
                            }
                        }
                    }
                    LaunchedEffect(jump, sequence) { jump?.let { pages.scrollToPage(sequence.start(part) + it); jump = null } }
                    LaunchedEffect(showChapters, showBookmarks, zoom) { if (showChapters || showBookmarks || zoom != null) pages.stopScroll() }
                    LaunchedEffect(pages, sequence, sampleWidth, extent, interactive, zoom != null) {
                        snapshotFlow {
                            val index = pages.currentPage
                            val info = pages.layoutInfo.visiblePagesInfo.firstOrNull { it.index == index }
                            Triple(info?.key, pages.lastScrolledForward, pages.isScrollInProgress) to pages.layoutInfo.visiblePagesInfo.map { it.key }
                        }.collect { (current, keys) ->
                            val (key, ahead, moving) = current
                            val page = sequence.locate(key) ?: return@collect
                            if (moving) forward = ahead
                            visibleKeys = keys
                            page.part.cache.keepAround(page.index..page.index, sampleWidth, forward, extent, false)
                            if (!moving) reportPosition(page)
                        }
                    }
                    LaunchedEffect(pages, part, interactive, lastDrawn, settingsOpen, showBookmarks, showChapters) {
                        snapshotFlow {
                            !pages.isScrollInProgress && pages.layoutInfo.visiblePagesInfo.any {
                                it.index == pages.currentPage && it.key == StripPage(part, pageCount - 1).key
                            }
                        }.collectLatest { readEnd(it) }
                    }
                    val item: @Composable (Int) -> Unit = { index ->
                        val pageKey = sequence.page(index).key
                        val exposed by remember(pages, pageKey) {
                            derivedStateOf { pages.layoutInfo.visiblePagesInfo.any { it.key == pageKey } }
                        }
                        cell(index, Modifier.fillMaxSize(), true, exposed, pages.currentPage == index)
                    }
                    val pageKey: (Int) -> Any = { sequence.page(it).key }
                    if (vertical) VerticalPager(pages, Modifier.fillMaxSize(), key = pageKey, userScrollEnabled = zoom == null) { item(it) }
                    else HorizontalPager(pages, Modifier.fillMaxSize(), key = pageKey, reverseLayout = reverse, userScrollEnabled = zoom == null) { item(it) }
                } else {
                    val initialExtent = if (vertical && firstImage != null)
                        sampleWidth.toFloat() * firstImage.height / firstImage.width * stripZoom else sampleWidth.toFloat()
                    val initialOffset = ((restoreAnchor?.fraction ?: 0f) * initialExtent).roundToInt()
                    val position = rememberLazyListState(initialFirstVisibleItemIndex = pageAtEntry, initialFirstVisibleItemScrollOffset = initialOffset)
                    val previousWidth = remember { java.util.concurrent.atomic.AtomicInteger(sampleWidth) }
                    androidx.compose.runtime.SideEffect {
                        val prior = previousSequence.getAndSet(sequence)
                        if (prior !== sequence && position.firstVisibleItemIndex in 0 until prior.count) {
                            val anchor = prior.page(position.firstVisibleItemIndex)
                            if (anchor.part in sequence.parts) {
                                val target = sequence.start(anchor.part) + anchor.index
                                if (target != position.firstVisibleItemIndex) {
                                    position.requestScrollToItem(target, position.firstVisibleItemScrollOffset)
                                }
                            }
                        }
                        val old = previousWidth.getAndSet(sampleWidth)
                        if (vertical && old != sampleWidth) {
                            position.requestScrollToItem(position.firstVisibleItemIndex,
                                (position.firstVisibleItemScrollOffset.toLong() * sampleWidth / old).toInt())
                        }
                    }
                    val visiblePages by remember(position) {
                        derivedStateOf {
                            position.layoutInfo.visibleItemsInfo.map { it.key }
                        }
                    }
                    LaunchedEffect(position, sequence, sampleWidth, extent, interactive) {
                        snapshotFlow {
                            val layout = position.layoutInfo
                            val ahead = !position.lastScrolledBackward
                            val items = layout.visibleItemsInfo
                            items.map { it.key } to ahead
                        }.collect { (keys, ahead) ->
                            forward = ahead
                            visibleKeys = keys
                            val visible = keys.mapNotNull(sequence::locate)
                            for (owner in sequence.parts) {
                                val first = visible.firstOrNull { it.part === owner } ?: continue
                                val last = visible.last { it.part === owner }
                                owner.cache.keepAround(first.index..last.index, sampleWidth, forward, extent, vertical)
                            }
                        }
                    }
                    LaunchedEffect(jump, sequence) { jump?.let { position.scrollToItem(sequence.start(part) + it); jump = null } }
                    LaunchedEffect(showChapters, showBookmarks, zoom) { if (showChapters || showBookmarks || zoom != null) position.stopScroll() }
                    val divider = with(density) { 28.dp.roundToPx() }
                    LaunchedEffect(position, part, interactive, lastDrawn, settingsOpen, showBookmarks, showChapters, divider) {
                        snapshotFlow {
                            val layout = position.layoutInfo
                            val gap = if (vertical && part !== latestSequence.parts.last()) divider else 0
                            !position.isScrollInProgress && layout.visibleItemsInfo.any {
                                val bottom = it.offset + it.size - gap
                                it.key == StripPage(part, pageCount - 1).key &&
                                    bottom > layout.viewportStartOffset && bottom <= layout.viewportEndOffset
                            }
                        }.collectLatest { readEnd(it) }
                    }
                    LaunchedEffect(position, sequence, interactive, divider, zoom != null) {
                        if (zoom != null) return@LaunchedEffect
                        snapshotFlow {
                            val layout = position.layoutInfo
                            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                            val item = layout.visibleItemsInfo.firstOrNull {
                                it.offset <= center && center < it.offset + it.size
                            } ?: layout.visibleItemsInfo.lastOrNull()
                            val page = sequence.locate(item?.key)
                            if (page == null || item == null) return@snapshotFlow null
                            val gap = if (vertical && page.index == page.part.data.pageCount - 1 &&
                                page.part !== sequence.parts.last()) divider else 0
                            val height = (item.size - gap).coerceAtLeast(1)
                            val first = layout.visibleItemsInfo.firstOrNull { it.offset + it.size > layout.viewportStartOffset }
                                ?: return@snapshotFlow null
                            val anchor = sequence.locate(first.key) ?: return@snapshotFlow null
                            val separator = if (vertical && anchor.index == anchor.part.data.pageCount - 1 &&
                                anchor.part !== sequence.parts.last()) divider else 0
                            val fraction = (layout.viewportStartOffset - first.offset).toFloat() / (first.size - separator).coerceAtLeast(1)
                            if (gap > 0 && center >= item.offset + height) null
                            else Triple(page, anchor, fraction.coerceAtLeast(0f))
                        }.collect { value ->
                            if (value != null) {
                                leadingPage = value.second
                                pageFraction = value.third
                                reportPosition(value.first)
                            }
                        }
                    }
                    val itemKey: (Int) -> Any = { sequence.page(it).key }
                    if (vertical) {
                        val tail = sequence.parts.last()
                        var lastPageHeight by remember(tail, sampleWidth) { mutableIntStateOf(0) }
                        val bottomPadding = with(density) {
                            if (tail !== part) 0.dp else (viewport.height - lastPageHeight).coerceAtLeast(0).toDp()
                        }
                        LazyColumn(state = position, contentPadding = PaddingValues(bottom = bottomPadding),
                            modifier = strip, userScrollEnabled = zoom == null) {
                            items(sequence.count, key = itemKey) { index ->
                                val page = sequence.page(index)
                                val sizeModifier = if (index == sequence.count - 1) Modifier.onSizeChanged { lastPageHeight = it.height } else Modifier
                                cell(index, sizeModifier, false, page.key in visiblePages, page.key == visiblePages.firstOrNull())
                                if (page.index == page.part.data.pageCount - 1 && index + 1 < sequence.count) {
                                    Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
                                        val ink = if (display.backdrop.color.luminance() > .4f) FixedColors.black else FixedColors.white
                                        Text(sequence.page(index + 1).part.title, color = ink.copy(alpha = 0.7f),
                                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            if (tail === part) item(key = "end") {
                                Box(Modifier.fillMaxWidth().windowInsetsPadding(controlInsets.only(WindowInsetsSides.Bottom)), contentAlignment = Alignment.Center) {
                                    if (after != null) boundary(after) else endAction()
                                }
                            }
                        }
                    } else {
                        val pageWidth = this@BoxWithConstraints.maxWidth
                        LazyRow(state = position, reverseLayout = reverse, modifier = strip.fillMaxSize(), userScrollEnabled = zoom == null) {
                            items(sequence.count, key = itemKey) { index ->
                                val page = sequence.page(index)
                                cell(index, Modifier.width(pageWidth).fillMaxHeight(), true,
                                    page.key in visiblePages, page.key == visiblePages.firstOrNull())
                            }
                        }
                    }
                }
            }
            zoom?.let { active ->
                ZoomedReaderPage(active, Modifier.matchParentSize().background(display.backdrop.color).then(inset).semantics {
                    contentDescription = "第 ${active.index + 1} 页，已放大"
                    onClick("切换阅读工具栏") { showControls = !showControls; true }
                }, disablePinch = display.disablePinch, doubleTap = display.doubleTap, onTap = { toggleControls(it, viewport) }, onReset = { zoom = null })
            }
        }
        if (before != null && visiblePage == 0 && part === sequence.parts.first()) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = 50.dp)) { boundary(before) }
        }
        if (pagerMode || !vertical) {
            if (after != null && visiblePage == pageCount - 1 && part === sequence.parts.last()) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 44.dp)) { boundary(after) }
            }
            var banner by remember(source) { mutableStateOf(false) }
            var previousId by remember(source) { mutableStateOf(currentChapterId) }
            LaunchedEffect(currentChapterId) {
                if (previousId != currentChapterId) {
                    previousId = currentChapterId
                    banner = true
                    delay(1100)
                    banner = false
                }
            }
            if (banner) Text(title, Modifier.align(Alignment.TopCenter).padding(top = 56.dp)
                .background(FixedColors.black.copy(alpha = .5f), RoundedCornerShape(6.dp)).padding(8.dp),
                color = FixedColors.white, fontSize = 12.sp, maxLines = 1)
        }
        val progressLabel = "${visiblePage + 1}/$pageCount"
        val progressStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
        val progressMeasurer = rememberTextMeasurer()
        val progressDigits = pageCount.toString().length.coerceAtLeast(3)
        val progressSize = remember(progressMeasurer, progressStyle, density.density, density.fontScale, progressDigits) {
            val digits = "9".repeat(progressDigits)
            progressMeasurer.measure(AnnotatedString("$digits/$digits"), style = progressStyle, maxLines = 1).size
        }
        val progressWidth = with(density) { progressSize.width.toDp() + 12.dp }
        if (showControls) {
            JasmineGlass(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .onSizeChanged { headerHeight = with(density) { it.height.toDp() } },
                fillOpacity = 0.65f,
                shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)) {
                Row(Modifier.fillMaxWidth()
                    .windowInsetsPadding(controlInsets.only(WindowInsetsSides.Horizontal))
                    .heightIn(min = 48.dp).padding(end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (zoom != null || stripZoom > 1f) readerBack() else onBack() },
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "返回" }) {
                        Box(Modifier.padding(top = 8.dp).height(40.dp), contentAlignment = Alignment.Center) {
                            JasmineIcon(JasmineGlyph.Back, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    val titleTop = with(density) { WindowInsets.displayCutout.getTop(this).toDp() }
                    Box(Modifier.weight(1f).padding(top = maxOf(8.dp, titleTop)).heightIn(min = 40.dp),
                        contentAlignment = Alignment.CenterStart) {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            JasmineGlass(Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
                Column {
                    if ((pagerMode || !vertical) && visiblePage == pageCount - 1 && after == null) endAction()
                    if (display.thumbnails) {
                    val thumbnails = rememberLazyListState(initialFirstVisibleItemIndex = visiblePage)
                    LaunchedEffect(part, visiblePage) {
                        if (thumbnails.layoutInfo.visibleItemsInfo.none { it.index == visiblePage }) thumbnails.scrollToItem(visiblePage)
                    }
                    LazyRow(state = thumbnails, horizontalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        items(pageCount, key = { "${part.id}:$it" }) { index ->
                            val image by produceState<Bitmap?>(null, pagesCache, index, knownSizes[index]) {
                                value = pagesCache.thumbnail(index, with(density) { 64.dp.roundToPx() })
                            }
                            Box(Modifier.size(48.dp).then(if (index == visiblePage) Modifier.border(2.dp,
                                MaterialTheme.colorScheme.primary, RoundedCornerShape(5.dp)) else Modifier)
                                .clickable { zoom = null; jump = index }
                                .semantics { contentDescription = "跳到第 ${index + 1} 页" }.padding(3.dp),
                                contentAlignment = Alignment.Center) {
                                image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                                    ?: Text("${index + 1}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    }
                Row(Modifier.fillMaxWidth()
                    .windowInsetsPadding(controlInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = interactive && !refreshing, onClick = {
                        if (!refreshing) {
                            refreshJob = bookmarkScope.launch {
                                val top = leadingPage?.takeIf { !pagerMode && zoom == null && it.part in window.parts }
                                val target = top?.index ?: visiblePage
                                val owner = top?.part ?: part
                                val anchor = currentAnchor()
                                try {
                                    onRefresh(owner.data, target, sampleWidth, anchor) {
                                        window.current === part && (if (top == null) visiblePage == target else leadingPage == top) &&
                                            currentAnchor() == anchor
                                    }
                                }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { bookmarkToast.show("刷新失败，已保留原画面", ToastTone.Failure) }
                                finally { refreshJob = null }
                            }
                        }
                    }) {
                        if (refreshing) JasmineLoadingDots("正在刷新当前章节")
                        else JasmineIcon(JasmineGlyph.Refresh, Modifier.semantics { contentDescription = "刷新当前章节" })
                    }
                    IconButton(
                        enabled = canSwitch && chapters.isNotEmpty(),
                        onClick = { showChapters = true },
                    ) {
                        JasmineIcon(JasmineGlyph.ChapterList, Modifier.semantics { contentDescription = "章节列表" })
                    }
                    Spacer(Modifier.weight(1f))
                    val marked = bookmarks.any { it.chapter==currentChapterId && it.page==visiblePage }
                    IconButton(enabled=!bookmarkBusy,onClick={
                        val page = visiblePage
                        bookmarkAction {
                            val mark = PageBookmark(currentChapterId, page, title,
                                previewPath = pagesCache.localFile(page)?.absolutePath)
                            progress.bookmark(accountId, albumId, mark, !marked)
                        }
                    },modifier=Modifier.semantics{contentDescription=if(marked) "移除当前页书签" else "添加当前页书签"}) {
                        JasmineIcon(if (marked) JasmineGlyph.BookmarkFilled else JasmineGlyph.Bookmark,
                            color = if (marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(onClick={showBookmarks=true},modifier=Modifier.semantics{contentDescription="本书书签"}) {
                        JasmineIcon(JasmineGlyph.Book)
                    }
                    IconButton(onClick = onSettings) {
                        JasmineIcon(JasmineGlyph.Settings, Modifier.semantics { contentDescription = "阅读设置" })
                    }
                }
            }
        }
        }
        if (!showControls && display.showPageNumber) {
            Text(
                progressLabel,
                Modifier.align(Alignment.BottomEnd)
                    .windowInsetsPadding(controlInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.End))
                    .padding(bottom = 10.dp)
                    .width(progressWidth)
                    .background(FixedColors.black.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = FixedColors.white, style = progressStyle, textAlign = TextAlign.End,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!showBookmarks) JasmineToastHost(bookmarkToast)
        if(showBookmarks) {
            ReaderBookmarks(bookmarks,
                chapterNumbers = if (fullCatalog) endCatalog.orEmpty().mapIndexed { index, chapter -> chapter.id to index + 1 }.toMap() else emptyMap(),
                busy = bookmarkBusy,
                retry = if (bookmarkReadFailed) ({ bookmarkRevision++ }) else null,
                close={showBookmarks=false},toast=bookmarkToast,
                open={mark->
                    bookmarkAction {
                        if(mark.chapter==currentChapterId) {
                            require(mark.page in 0 until pageCount)
                            pagesCache.page(mark.page,sampleWidth)
                            zoom=null
                            jump=mark.page
                        } else onBookmark(mark,sampleWidth)
                        showBookmarks=false
                    }
                },remove={mark->
                    bookmarkAction {
                        progress.bookmark(accountId,albumId,mark,false)
                        bookmarkToast.show("已删除书签",ToastTone.Success) {
                            undoScope.launch {
                                try {
                                    progress.bookmark(accountId, albumId, mark, true)
                                    bookmarkRevision++
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    bookmarkToast.show("恢复书签失败", ToastTone.Failure)
                                }
                            }
                        }
                    }
                })
        }
        if (showChapters) {
            ReaderChapterSheet(chapters, currentChapterId, maxHeight * 0.60f, onDismiss = { showChapters = false }) { target ->
                onChapter(target, sampleWidth)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ReaderChapterSheet(
    chapters: List<ChapterLink>, currentChapterId: Long, sheetHeight: Dp,
    onDismiss: () -> Unit, onChapter: suspend (ChapterLink) -> Unit,
) {
    val currentIndex = remember(chapters, currentChapterId) {
        chapters.indexOfFirst { it.id == currentChapterId }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState(currentIndex)
    var query by remember { mutableStateOf("") }
    var loadingId by remember { mutableStateOf<Long?>(null) }
    var failedId by remember { mutableStateOf<Long?>(null) }
    var switchJob by remember { mutableStateOf<Job?>(null) }
    val toast = remember { JasmineToastState() }
    val found = remember(chapters, query) { filterReaderChapters(chapters, query) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val chapterShape = RoundedCornerShape(8.dp)
    val chapterFill = remember(colors) {
        Brush.verticalGradient(
            0f to colors.onSurface.copy(alpha = 0.13f),
            0.15f to colors.surfaceContainerHighest.copy(alpha = 0.49f),
            1f to colors.surfaceContainerHigh.copy(alpha = 0.26f),
        )
    }
    val currentFill = remember(colors) {
        Brush.verticalGradient(
            0f to colors.primary.copy(alpha = 0.24f),
            0.15f to colors.primaryContainer.copy(alpha = 0.72f),
            1f to colors.primaryContainer.copy(alpha = 0.45f),
        )
    }
    LaunchedEffect(query, currentIndex) {
        if (found.isNotEmpty()) listState.scrollToItem(if (query.isBlank()) currentIndex else 0)
    }

    fun select(item: ChapterLink, dismiss: () -> Unit) {
        if (loadingId != null) return
        if (item.id == currentChapterId) {
            dismiss()
            return
        }
        keyboard?.hide()
        failedId = null
        loadingId = item.id
        switchJob = scope.launch {
            try {
                onChapter(item)
                onDismiss()
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                failedId = item.id
                toast.show("切章失败，已保留原页", ToastTone.Failure)
            } finally {
                loadingId = null
            }
        }
    }

    JasmineModal(
        onDismissRequest = {
            switchJob?.cancel()
            onDismiss()
        },
        layout = ModalLayout(
            width = ModalSize.Fraction(1f), height = ModalSize.Fixed(sheetHeight),
            maxWidth = null, maxHeight = null, position = ModalPosition.Bottom,
        ),
        glass = ModalGlassStyle(scrimOpacity = 0.32f),
        draggable = true,
        onStartHide = { switchJob?.cancel() },
        overlay = { JasmineToastHost(toast, abovePanel = true) },
    ) { dismiss ->
    Column(Modifier.fillMaxSize().padding(horizontal = jasmineGutter)) {
        BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
        if (chapters.size > 30) {
            ChapterSearchField(
                value = query,
                onValueChange = { query = it },
                enabled = loadingId == null,
            )
        }
        if (found.isEmpty()) {
            Text("未找到章节", Modifier.padding(vertical = 16.dp), color = colors.onSurfaceVariant)
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f).selectableGroup(),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(found) { item ->
                    val current = item.id == currentChapterId
                    Box(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clip(chapterShape)
                                .background(if (current) currentFill else chapterFill)
                                .border(
                                    1.dp,
                                    if (current) colors.primary.copy(alpha = 0.75f) else colors.outlineVariant,
                                    chapterShape,
                                )
                                .selectable(selected = current, enabled = loadingId == null,
                                    role = Role.Button, onClick = { select(item, dismiss) })
                                .padding(start = 12.dp, end = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(item.title, Modifier.weight(1f).padding(vertical = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                when (item.id) {
                                    failedId -> JasmineRetryIcon("重试切章：${item.title}") { select(item, dismiss) }
                                    currentChapterId -> Surface(shape = RoundedCornerShape(50), color = colors.primaryContainer) {
                                        Text("当前", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun ChapterSearchField(value: String, onValueChange: (String) -> Unit, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val textStyle = MaterialTheme.typography.bodyMedium
    var focused by remember { mutableStateOf(false) }
    val outline = if (focused && enabled) Modifier.border(1.dp, colors.primary, shape) else Modifier
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = textStyle.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).height(48.dp)
            .clip(shape)
            .background(colors.surfaceContainerHigh.copy(alpha = 0.88f))
            .then(outline)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = "搜索章节" },
        decorationBox = { input ->
            Row(
                Modifier.fillMaxSize().padding(start = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                JasmineIcon(JasmineGlyph.Search, Modifier.size(18.dp), color = colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(end = if (value.isEmpty()) 12.dp else 0.dp)) {
                    if (value.isEmpty()) {
                        Text("输入话数或标题", color = colors.onSurfaceVariant, style = textStyle, maxLines = 1)
                    }
                    input()
                }
                if (value.isNotEmpty()) {
                    IconButton(enabled = enabled, onClick = { onValueChange("") },
                        modifier = Modifier.semantics { contentDescription = "清空章节搜索" }) {
                        JasmineIcon(JasmineGlyph.Close, Modifier.size(18.dp), color = colors.onSurfaceVariant)
                    }
                }
            }
        },
    )
}

private val chapterNumberQuery = Regex("""(?:第\s*)?(\d+(?:\.\d+)?)\s*[话話章回]?""")
private val chapterNumberInTitle = Regex("""(?:第\s*)?(\d+(?:\.\d+)?)\s*[话話章回]""")

private fun filterReaderChapters(chapters: List<ChapterLink>, query: String): List<ChapterLink> {
    val text = query.trim()
    if (text.isEmpty()) return chapters
    val number = chapterNumberQuery.matchEntire(text)?.groupValues?.get(1)?.toBigDecimalOrNull()
    if (number == null) return chapters.filter { it.title.contains(text, ignoreCase = true) }
    return chapters.filter { chapter ->
        val title = chapter.title.trim()
        val labelledNumber = chapterNumberInTitle.find(title)?.groupValues?.get(1) ?: title
        labelledNumber.toBigDecimalOrNull()?.compareTo(number) == 0
    }
}

private const val readerLoadingDelayMillis = 300L

private sealed interface PageDisplay {
    data object Loading : PageDisplay
    data object Failed : PageDisplay
    data class Ready(val page: ReaderPage, val fadeMillis: Int) : PageDisplay
}

@Composable
private fun PageCell(
    source: Any,
    index: Int,
    widthPx: Int,
    loadPage: suspend (Int, Int) -> ReaderPage,
    modifier: Modifier,
    fitWindow: Boolean,
    zoom: Float,
    panX: Float,
    allowPinch: Boolean, doubleTap: Boolean,
    primaryFeedback: Boolean, fast: Boolean, visible: Boolean, backdrop: Color,
    wasDisplayed: Boolean, entryTransition: Boolean,
    preparedPage: ReaderPage?,
    knownSize: IntSize?,
    onSizeKnown: (IntSize) -> Unit,
    onTap: (Offset) -> Unit,
    onShowControls: () -> Unit,
    onZoom: (ReaderPage, Offset, Float, Offset, Offset, Float, Boolean) -> Unit,
    onDraw: () -> Unit,
) {
    var attempt by remember(source, index) { mutableIntStateOf(0) }
    val latestVisible by rememberUpdatedState(visible)
    val latestFast by rememberUpdatedState(fast)
    val latestSizeKnown by rememberUpdatedState(onSizeKnown)
    val prepared = preparedPage.takeIf { attempt == 0 }
    val state by key(source, index, attempt, widthPx) {
        produceState<PageDisplay>(prepared?.let { PageDisplay.Ready(it, if (wasDisplayed || entryTransition) 0 else 120) } ?: PageDisplay.Loading, widthPx) {
            if (prepared != null) {
                latestSizeKnown(IntSize(prepared.width, prepared.height))
                return@produceState
            }
            value = try {
                if (!latestVisible) snapshotFlow { latestVisible }.first { it }
                val page = loadPage(index, widthPx)
                latestSizeKnown(IntSize(page.width, page.height))
                PageDisplay.Ready(page, when {
                    attempt > 0 -> 200
                    wasDisplayed -> 0
                    latestFast -> 80
                    page.fromDisk -> 150
                    else -> 200
                })
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                value as? PageDisplay.Ready ?: PageDisplay.Failed
            }
        }
    }
    val aspectPlaceholder = knownSize?.takeIf { it.width > 0 && it.height > 0 }
    val slot = if (fitWindow) Modifier.fillMaxSize() else Modifier.fillMaxWidth().then(
        if (aspectPlaceholder == null) Modifier.aspectRatio(2f / 3f / zoom)
        else Modifier.aspectRatio(aspectPlaceholder.width.toFloat() / aspectPlaceholder.height / zoom),
    )
    val placeholder = remember(backdrop) {
        val ink = if (backdrop.luminance() < .5f) FixedColors.white else FixedColors.black
        Brush.verticalGradient(listOf(ink.copy(alpha = .03f), ink.copy(alpha = .05f), ink.copy(alpha = .03f)))
    }
    val showLoading = if (primaryFeedback && state == PageDisplay.Loading) loadingHasWaited(readerLoadingDelayMillis) else false
    Box(modifier) {
        when (val item = state) {
            PageDisplay.Loading -> Box(slot.background(placeholder))
            PageDisplay.Failed -> Box(slot, contentAlignment = Alignment.Center) {
                JasmineRetryIcon("重试第 ${index + 1} 页") { attempt++ }
            }
            is PageDisplay.Ready -> {
                val page = item.page
                val aspect = page.width.toFloat() / page.height
                val base = if (fitWindow) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(aspect / zoom)
                val opacity = remember(page) { Animatable(if (item.fadeMillis == 0) 1f else 0f) }
                LaunchedEffect(opacity, visible) {
                    if (visible && opacity.value < 1f) {
                        val duration = if (fast && attempt == 0) 80 else item.fadeMillis
                        opacity.animateTo(1f, tween(duration, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
                    }
                }
                if (item.fadeMillis > 0) Box(Modifier.matchParentSize().graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = 1f - opacity.value
                }.background(placeholder))
                var coordinates by remember(page) { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
                val latestTap by rememberUpdatedState(onTap)
                val latestZoom by rememberUpdatedState(onZoom)
                val latestScale by rememberUpdatedState(zoom)
                val latestPan by rememberUpdatedState(panX)

                fun changeZoom(anchor: Offset, pan: Offset, factor: Float, pinch: Boolean) {
                    val layout = coordinates?.takeIf { it.isAttached } ?: return
                    val size = layout.size
                    if (size.width == 0 || size.height == 0) return
                    val fitWidth = size.width.toFloat() / page.width
                    val scale = (if (fitWindow) minOf(fitWidth, size.height.toFloat() / page.height) else fitWidth) * latestScale
                    val position = layout.positionInRoot()
                    val origin = position + Offset(
                        (size.width - page.width * scale) / 2f + latestPan,
                        (size.height - page.height * scale) / 2f,
                    )
                    latestZoom(page, origin, scale, position + anchor, pan, factor, pinch)
                }

                val pinch = if (allowPinch) Modifier.readerPinch(page) { a, p, f -> changeZoom(a, p, f, true) } else Modifier
                BoxWithConstraints(
                    base.clipToBounds().onGloballyPositioned { coordinates = it }
                        .then(pinch).pointerInput(page, fitWindow, doubleTap) {
                            detectTapGestures(
                                onTap = { anchor -> coordinates?.takeIf { it.isAttached }?.let { latestTap(it.positionInRoot() + anchor) } },
                                onDoubleTap = if (doubleTap) ({ anchor -> changeZoom(anchor, Offset.Zero, 2f, false) }) else null,
                            )
                        }.semantics { onClick("切换阅读工具栏") { onShowControls(); true } },
                    contentAlignment = Alignment.Center,
                ) {
                    val imageModifier = if (fitWindow) Modifier.fillMaxSize() else Modifier.requiredWidth(maxWidth * zoom).fillMaxHeight()
                    Image(
                        bitmap = page.bitmap.asImageBitmap(),
                        contentDescription = "第 ${index + 1} 页，漫画图片",
                        contentScale = if (fitWindow) ContentScale.Fit else ContentScale.FillBounds,
                        modifier = imageModifier.graphicsLayer {
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            alpha = opacity.value
                            if (fitWindow) { scaleX = zoom; scaleY = zoom }
                            translationX = panX
                        }.drawWithContent {
                            drawContent()
                            if (opacity.value > 0f) onDraw()
                        },
                    )
                }
            }
        }
        AnimatedVisibility(showLoading, Modifier.matchParentSize(),
            enter = fadeIn(tween(100)), exit = fadeOut(tween(120))) {
            JasmineImageLoading("正在加载第 ${index + 1} 页")
        }
    }
}
