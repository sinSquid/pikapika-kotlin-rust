package app.jasmine.nativeclient

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun PikaLike(
    album: Album,
    gateway: ReaderGateway,
    enabled: Boolean,
    synchronized: (Boolean, Long) -> Unit,
) {
    var liked by remember(album) { mutableStateOf(album.liked) }
    var count by remember(album) { mutableLongStateOf(album.likesCount) }
    var busy by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    suspend fun refresh() {
        val current = gateway.album(album.id)
        check(current.liked != null) { "点赞状态不可用" }
        liked = current.liked
        count = current.likesCount
        uncertain = false
        synchronized(current.liked, current.likesCount)
    }
    LaunchedEffect(gateway, album.id) {
        busy = true
        liked = null
        try { refresh() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { uncertain = true; message = "点赞状态读取失败，请重试" }
        finally { busy = false }
    }
    Column {
        TextButton(
            enabled = enabled && !busy && (liked != null || uncertain),
            onClick = {
                busy = true
                scope.launch {
                    try {
                        message = ""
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
                        message = "点赞结果未确认，请刷新状态"
                    } finally {
                        busy = false
                    }
                }
            },
        ) {
            Text(
                when {
                    busy -> "正在同步点赞…"
                    uncertain -> "刷新点赞状态"
                    liked == true -> "已点赞 · $count"
                    liked == false -> "点赞 · $count"
                    else -> "点赞状态不可用"
                },
                color = if (liked == true && !uncertain) androidx.compose.material3.MaterialTheme.colorScheme.primary
                    else androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
            )
        }
        if (message.isNotEmpty()) Text(message)
    }
}
