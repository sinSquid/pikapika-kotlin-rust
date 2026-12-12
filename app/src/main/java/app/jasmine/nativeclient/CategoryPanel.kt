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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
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
    val backdrop = LocalJasmineModalBackdrop.current
    val blurKey = remember { Any() }
    DisposableEffect(backdrop) {
        backdrop?.add(blurKey, ModalGlassStyle().blurRadius)
        onDispose { backdrop?.remove(blurKey) }
    }
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val opening = remember { Animatable(0f) }
        LaunchedEffect(Unit) { opening.animateTo(1f, tween(180)) }
        JasmineGlass(
            modifier =
                Modifier.width(width)
                    .height(360.dp)
                    .semantics { paneTitle = "选择分类" }
                    .graphicsLayer {
                        alpha = opening.value
                        translationY = -12.dp.toPx() * (1f - opening.value)
                    },
            shape = RoundedCornerShape(14.dp),
            dialog = canBlurBackdrop && backdrop != null,
            fillOpacity =
                if (canBlurBackdrop && backdrop != null) 0.75f else null,
        ) {
            if (categories.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when {
                        failed ->
                            TextButton(onClick = onRetry, enabled = !loading) {
                                Text(if (loading) "正在加载分类" else "重试分类")
                            }
                        loading -> JasmineLoadingDots("正在加载分类")
                        else -> Text("暂无分类")
                    }
                }
            } else {
                val columns =
                    ((width.value - 16f) / (72f * density.fontScale.coerceAtLeast(1f)))
                        .toInt()
                        .coerceIn(2, 4)
                val activeIndex = categories.indexOfFirst { it.first == selected }.coerceAtLeast(0)
                val grid =
                    rememberLazyGridState(
                        initialFirstVisibleItemIndex = activeIndex - activeIndex % columns
                    )
                val colors = MaterialTheme.colorScheme
                val selectedBrush =
                    if (colors.surface.luminance() < 0.5f) {
                        Brush.horizontalGradient(listOf(Color(0xFFFFB3CC), Color(0xFFF0A9D4)))
                    } else {
                        Brush.horizontalGradient(listOf(Color(0xFFA52A57), Color(0xFF86355F)))
                    }
                LazyVerticalGrid(
                    GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize().selectableGroup(),
                    state = grid,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(categories, key = { it.first }) { (id, title) ->
                        val active = id == selected
                        Box(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .selectable(active, role = Role.Tab) { onSelect(id) }
                                .padding(horizontal = 2.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val style = MaterialTheme.typography.labelLarge
                            Text(
                                title,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = if (active) style.copy(brush = selectedBrush) else style,
                            )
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
