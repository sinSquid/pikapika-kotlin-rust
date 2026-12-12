package app.jasmine.nativeclient

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun PikaLike(
    album: Album,
    gateway: ReaderGateway,
    enabled: Boolean,
    toast: JasmineToastState,
    synchronized: (Boolean, Long) -> Unit,
) {
    var liked by remember(album) { mutableStateOf(album.liked) }
    var busy by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun refresh() {
        val current = gateway.album(album.id)
        check(current.liked != null) { "点赞状态不可用" }
        liked = current.liked
        uncertain = false
        synchronized(current.liked, current.likesCount)
    }
    LaunchedEffect(gateway, album.id) {
        busy = true
        liked = null
        try {
            refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            uncertain = true
            toast.show("点赞状态读取失败，请重试", ToastTone.Failure)
        } finally {
            busy = false
        }
    }
    AlbumActionIcon(
        icon = if (liked == true) JasmineGlyph.LikeFilled else JasmineGlyph.Like,
        description =
            when {
                busy -> "正在同步点赞"
                uncertain -> "刷新点赞状态"
                liked == true -> "取消点赞"
                else -> "点赞"
            },
        enabled = enabled && !busy && (liked != null || uncertain),
        tint =
            if (liked == true) LocalActionIconColors.current.favorite
            else MaterialTheme.colorScheme.onSurfaceVariant,
        waiting = busy,
        onClick = {
            busy = true
            scope.launch {
                try {
                    if (uncertain) refresh()
                    else {
                        // A toggle is sent once. Every retry after an ambiguous result is a
                        // read.
                        uncertain = true
                        try {
                            val data =
                                gateway.pica(
                                    JSONObject().put("op", "like_comic").put("id", album.id)
                                ) as JSONObject
                            when (data.getString("action")) {
                                "like" -> liked = true
                                "unlike" -> liked = false
                                else -> error("点赞结果未知")
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            /* The following read confirms the final state. */
                        }
                        refresh()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    toast.show("点赞结果未确认，请刷新状态", ToastTone.Failure)
                } finally {
                    busy = false
                }
            }
        },
    )
}
