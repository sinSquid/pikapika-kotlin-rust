package app.jasmine.nativeclient

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

@Composable
internal fun CategoryPanel(
    width: Dp,
    categories: List<Pair<String, String>>,
    selected: String?,
    loading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val density = LocalDensity.current
    val position =
        remember(density) {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize,
                ): IntOffset {
                    val bottom = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
                    val top = anchorBounds.bottom + with(density) { 4.dp.roundToPx() }
                    return IntOffset(
                        (windowSize.width - popupContentSize.width) / 2,
                        top.coerceIn(0, bottom),
                    )
                }
            }
        }
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val opening = remember { Animatable(0f) }
        LaunchedEffect(Unit) { opening.animateTo(1f, tween(180)) }
        Surface(
            Modifier.width(width)
                .height(270.dp)
                .semantics { paneTitle = "选择分类" }
                .graphicsLayer {
                    alpha = opening.value
                    translationY = -12.dp.toPx() * (1f - opening.value)
                },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
        ) {
            if (categories.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when {
                        failed ->
                            TextButton(onClick = onRetry, enabled = !loading) {
                                Text(if (loading) "正在加载分类" else "重试分类")
                            }
                        loading -> JasmineLoadingLine("正在加载分类")
                        else -> Text("暂无分类")
                    }
                }
            } else {
                val columns = if (width < 285.dp || density.fontScale >= 1.25f) 2 else 3
                val activeIndex = categories.indexOfFirst { it.first == selected }.coerceAtLeast(0)
                val grid =
                    rememberLazyGridState(
                        initialFirstVisibleItemIndex = activeIndex - activeIndex % columns
                    )
                val colors = MaterialTheme.colorScheme
                val selection =
                    if (colors.surface.luminance() < 0.5f) Color(0xFF543744) else Color(0xFFFCE4EC)
                LazyVerticalGrid(
                    GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize().selectableGroup(),
                    state = grid,
                    contentPadding = PaddingValues(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(categories, key = { it.first }) { (id, title) ->
                        val active = id == selected
                        Surface(
                            modifier =
                                Modifier.selectable(active, role = Role.Tab) { onSelect(id) },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) selection else Color.Transparent,
                        ) {
                            Box(
                                Modifier.heightIn(min = 48.dp)
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    title,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight =
                                        if (active) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                    if (failed)
                        item(
                            span = {
                                androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan)
                            }
                        ) {
                            TextButton(onClick = onRetry, enabled = !loading) {
                                Text(if (loading) "正在刷新分类" else "重试分类")
                            }
                        }
                }
            }
        }
    }
}
