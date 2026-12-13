package app.jasmine.nativeclient

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class LikeAction(val busy: Boolean, val enabled: Boolean, val label: String, val click: () -> Unit)

@Composable
internal fun rememberLikeAction(
    album: Album,
    gateway: ReaderGateway,
    enabled: Boolean,
    toast: JasmineToastState,
    synchronized: (Boolean, Long) -> Unit,
): LikeAction {
    var busy by remember(gateway, album.id) { mutableStateOf(false) }
    var uncertain by remember(gateway, album.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val label = when {
        busy -> "正在同步点赞"
        uncertain || album.liked == null -> "刷新点赞状态"
        album.liked -> "取消点赞"
        else -> "点赞"
    }
    return LikeAction(busy, enabled && !busy, label) {
        if (enabled && !busy) {
            busy = true
            scope.launch {
                try {
                    val expected = album.liked?.not()
                    val before = gateway.likeStatus(album.id)
                    if (uncertain || expected == null || before.first == expected) {
                        synchronized(before.first, before.second)
                        uncertain = false
                        return@launch
                    }
                    uncertain = true
                    try {
                        gateway.pica(JSONObject().put("op", "like_comic").put("id", album.id))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A lost response may follow a committed toggle. Only read back.
                    }
                    val after = gateway.likeStatus(album.id)
                    synchronized(after.first, after.second)
                    uncertain = false
                    if (after.first != expected) toast.show("点赞状态未改变", ToastTone.Failure)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    toast.show("点赞状态未确认，请重试", ToastTone.Failure)
                } finally {
                    busy = false
                }
            }
        }
    }
}
