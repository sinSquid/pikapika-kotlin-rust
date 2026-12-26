package app.jasmine.nativeclient

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import android.text.InputFilter
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.core.widget.doAfterTextChanged
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val catalogSearchFields = listOf(0 to "关键词", 2 to "作者", 3 to "标签", 5 to "汉化组")

internal fun searchFieldLabel(field: Int): String = when (field) {
    1 -> "作品（关键词）"
    4 -> "角色（关键词）"
    6 -> "上传者"
    else -> catalogSearchFields.firstOrNull { it.first == field }?.second.orEmpty()
}

@Composable
private fun SearchSubmitButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val panel = LocalJasmineColors.current.gradient.searchPanel
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val start = panel.first
    val end = panel.second
    val strength = if (enabled) 0.90f else 0.32f
    val alpha = if (enabled) 0.86f else 0.68f
    val fill = Brush.linearGradient(
        listOf(
            lerp(colors.surface, start, strength).copy(alpha = alpha),
            lerp(colors.surface, end, strength).copy(alpha = alpha),
        ),
    )
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.padding(end = 6.dp).heightIn(min = 48.dp)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(62.dp, 34.dp).clip(shape).background(fill)
                .border(1.dp, colors.outlineVariant.copy(alpha = if (enabled) 0.78f else 0.40f), shape),
            contentAlignment = Alignment.Center,
        ) {
            if (pressed && enabled) Box(Modifier.matchParentSize().padding(1.dp)
                .background(FixedColors.black.copy(alpha = 0.14f), RoundedCornerShape(7.dp)))
            Text("搜索", style = MaterialTheme.typography.labelLarge,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.60f))
        }
    }
}

@Composable
private fun SearchInput(value: String, onValueChange: (String) -> Unit, onSubmit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    val labelInset = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2 }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        focusedBorderColor = lerp(colors.outlineVariant, colors.primary, 0.18f).copy(alpha = 0.80f),
        unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.64f),
    )
    val textSizeSp = MaterialTheme.typography.bodyLarge.fontSize.value
    val glassColors = LocalJasmineColors.current.glass
    val change by rememberUpdatedState(onValueChange)
    val submit by rememberUpdatedState(onSubmit)
    Box(Modifier.fillMaxWidth().padding(top = labelInset).height(40.dp)) {
        OutlinedTextFieldDefaults.DecorationBox(
            value = value,
            innerTextField = {
                key(glassColors.handleStyle) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                        factory = { context ->
                            val theme = glassColors.handleStyle
                            EditText(ContextThemeWrapper(context, theme), null, 0, R.style.JasmineSearchEditor).apply {
                                background = null
                                setPadding(0, 0, 0, 0)
                                setSingleLine(true)
                                isFocusableInTouchMode = true
                                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                                contentDescription = "搜作品名或标签"
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                                setTextColor(colors.onSurface.toArgb())
                                highlightColor = colors.primary.copy(alpha = glassColors.selectionAlpha).toArgb()
                                filters = arrayOf(InputFilter.LengthFilter(200))
                                imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                                setText(value)
                                setSelection(length())
                                doAfterTextChanged { change(it.toString()) }
                                var focus: FocusInteraction.Focus? = null
                                setOnFocusChangeListener { _, focused ->
                                    if (focused) {
                                        focus = FocusInteraction.Focus().also { interaction.tryEmit(it) }
                                    } else {
                                        focus?.let { interaction.tryEmit(FocusInteraction.Unfocus(it)) }
                                        focus = null
                                    }
                                }
                                setOnEditorActionListener { _, action, event ->
                                    val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER
                                    if (action == EditorInfo.IME_ACTION_SEARCH || enter && event?.action == KeyEvent.ACTION_DOWN) submit()
                                    action == EditorInfo.IME_ACTION_SEARCH || enter
                                }
                            }
                        },
                        update = { editor ->
                            if (editor.text.toString() != value) {
                                val cursor = editor.selectionEnd
                                editor.setText(value)
                                editor.setSelection(cursor.coerceIn(0, editor.length()))
                            }
                        },
                    )
                }
            },
            enabled = true, singleLine = true, visualTransformation = VisualTransformation.None,
            interactionSource = interaction, label = { Text("搜作品名或标签") },
            trailingIcon = { SearchSubmitButton(enabled = value.isNotBlank(), onClick = onSubmit) },
            colors = fieldColors,
            contentPadding = PaddingValues(start = 12.dp, end = 6.dp),
            container = {
                OutlinedTextFieldDefaults.Container(true, false, interaction, colors = fieldColors, shape = shape,
                    focusedBorderThickness = 1.dp, unfocusedBorderThickness = 1.dp)
            },
        )
    }
}

@Composable
internal fun DiscoverSearch(
    visible: Boolean,
    progress: ReadingProgress,
    account: Long?,
    current: CatalogQuery.Search?,
    onDismiss: () -> Unit,
    onSearch: (CatalogQuery.Search) -> Unit,
) {
    val searchToast = remember { JasmineToastState() }
    JasmineModal(
        onDismissRequest = onDismiss,
        overlay = { JasmineToastHost(searchToast, abovePanel = true) },
        visible = visible,
        layout = ModalLayout(
            width = ModalSize.Fraction(0.85f), height = ModalSize.Fixed(360.dp),
            maxWidth = null, maxHeight = null, viewport = ModalViewport.Window, keyboardOverlaysPanel = true,
        ),
        glass = ModalGlassStyle(fillOpacity = 0.75f),
    ) {
        DiscoverSearchContent(progress, account, current, onSearch, searchToast)
    }
}

@Composable
private fun DiscoverSearchContent(
    progress: ReadingProgress,
    account: Long?,
    current: CatalogQuery.Search?,
    onSearch: (CatalogQuery.Search) -> Unit,
    toast: JasmineToastState,
) {
    var input by remember(current) { mutableStateOf(current?.takeUnless { it.field == 6 }?.query.orEmpty()) }
    var field by remember(current) { mutableStateOf(current?.field?.takeIf { id -> catalogSearchFields.any { it.first == id } } ?: 0) }
    var order by remember(current) { mutableStateOf(pikaCatalogOrder(current?.order)) }
    var history by remember(account) { mutableStateOf(emptyList<SearchEntry>()) }
    var confirmClear by remember(account) { mutableStateOf(false) }
    var clearing by remember(account) { mutableStateOf(false) }
    var historyError by remember(account) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var historyAttempt by remember(account) { mutableIntStateOf(0) }
    LaunchedEffect(progress, account, historyAttempt) {
        try {
            history = progress.recentSearches(account)
            historyError = false
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (_: Exception) {
            historyError = true
        }
    }

    fun submit() {
        val query = input.trim()
        if (query.isNotEmpty()) onSearch(CatalogQuery.Search(query, field, order))
    }

    if (confirmClear) JasmineModal(
        onDismissRequest = { confirmClear = false },
        dismissEnabled = !clearing,
        layout = ModalLayout(width = ModalSize.Fraction(0.80f), height = ModalSize.Fixed(196.dp),
            maxWidth = null, maxHeight = null, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)),
        glass = ModalGlassStyle(fillOpacity = 0.80f),
        scrollBody = true,
        header = { JasmineDialogTitle("清空搜索历史？") },
        content = { Text("将删除当前账号的全部搜索记录。") },
        footer = { dismiss ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = dismiss, enabled = !clearing, colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant)) { Text("取消") }
                TextButton(enabled = !clearing, colors = ButtonDefaults.textButtonColors(contentColor = colors.error), onClick = {
                    if (!clearing) {
                        clearing = true
                        scope.launch {
                            try {
                                progress.clearSearches(account)
                                history = emptyList()
                                historyError = false
                            } catch (canceled: CancellationException) {
                                throw canceled
                            } catch (_: Exception) {
                                toast.show("清空失败，搜索记录已保留", ToastTone.Failure)
                            } finally {
                                clearing = false
                                confirmClear = false
                            }
                        }
                    }
                }) { JasmineActionLabel("清空", clearing, "正在清空搜索历史") }
            }
        },
    )

    Column(Modifier.padding(start = jasmineGutter, top = 16.dp, end = jasmineGutter)) {
        SearchInput(input, { input = it.take(200) }, ::submit)
        Row(Modifier.height(40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            JasmineSelect(catalogSearchFields, field, plain = true, spacing = JasmineSelectSpacing.Dense) { field = it }
            JasmineSelect(catalogOrders, order, plain = true, spacing = JasmineSelectSpacing.Dense) { order = it }
        }
        val view = LocalView.current
        var spaceBelow by remember { mutableIntStateOf(0) }
        BoxWithConstraints(Modifier.weight(1f).padding(top = 8.dp).onGloballyPositioned { coordinates ->
            spaceBelow = (view.rootView.height - coordinates.positionInWindow().y.roundToInt() - coordinates.size.height).coerceAtLeast(0)
        }) {
            val density = LocalDensity.current
            val keyboardOverlap = with(density) { (WindowInsets.ime.getBottom(this) - spaceBelow).coerceAtLeast(0).toDp() }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp + keyboardOverlap)) {
                Column(
                    Modifier.padding(bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (history.isNotEmpty() || historyError) {
                        HorizontalDivider(color = colors.outlineVariant)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("搜索历史", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            if (historyError) JasmineRetryIcon("搜索历史读取失败，点击重试") { historyAttempt++ }
                            else if (history.isNotEmpty()) ShelfIconButton(JasmineGlyph.Trash, "清空搜索历史",
                                tint = LocalActionIconColors.current.delete) { confirmClear = true }
                        }
                        if (history.isNotEmpty()) SearchTermRow {
                            for (entry in history) SearchTerm(entry.query) {
                                onSearch(CatalogQuery.Search(entry.query, entry.field, pikaCatalogOrder(entry.order)))
                            }
                        }
                    }
                    if (history.isNotEmpty() || historyError) HorizontalDivider(color = colors.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun SearchTermRow(rowGap: Dp = 8.dp, content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(rowGap)) {
        content()
    }
}

@Composable
private fun SearchTerm(label: String, onClick: () -> Unit) {
    Text(label, Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
        .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
        .wrapContentHeight(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
}
