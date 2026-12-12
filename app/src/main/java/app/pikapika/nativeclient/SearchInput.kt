package app.pikapika.nativeclient

import android.text.InputFilter
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged

@Composable
private fun SearchSubmitButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val start = if (dark) Color(0xFF492B38) else Color(0xFFFFE7F0)
    val end = if (dark) Color(0xFF502F40) else Color(0xFFFBEAF3)
    val strength = if (enabled) 0.90f else 0.32f
    val alpha = if (enabled) 0.86f else 0.68f
    val fill =
        Brush.linearGradient(
            listOf(
                lerp(colors.surface, start, strength).copy(alpha = alpha),
                lerp(colors.surface, end, strength).copy(alpha = alpha),
            )
        )
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.padding(end = 6.dp)
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(62.dp, 34.dp)
                .clip(shape)
                .background(fill)
                .border(
                    1.dp,
                    colors.outlineVariant.copy(alpha = if (enabled) 0.78f else 0.40f),
                    shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (pressed && enabled)
                Box(
                    Modifier.matchParentSize()
                        .padding(1.dp)
                        .background(Color.Black.copy(alpha = 0.14f), RoundedCornerShape(7.dp))
                )
            Text(
                "搜索",
                style = MaterialTheme.typography.labelLarge,
                color =
                    if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.60f),
            )
        }
    }
}

@Composable
internal fun SearchInput(value: String, onValueChange: (String) -> Unit, onSubmit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    val labelInset =
        with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2 }
    val fieldColors =
        OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedBorderColor =
                lerp(colors.outlineVariant, colors.primary, 0.18f).copy(alpha = 0.80f),
            unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.64f),
        )
    val textSizeSp = MaterialTheme.typography.bodyLarge.fontSize.value
    val dark = colors.surface.luminance() < 0.5f
    val change by rememberUpdatedState(onValueChange)
    val submit by rememberUpdatedState(onSubmit)
    Box(Modifier.fillMaxWidth().padding(top = labelInset).height(40.dp)) {
        OutlinedTextFieldDefaults.DecorationBox(
            value = value,
            innerTextField = {
                key(dark) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                        factory = { context ->
                            val theme =
                                if (dark) R.style.SearchHandlesDark else R.style.SearchHandlesLight
                            EditText(
                                    ContextThemeWrapper(context, theme),
                                    null,
                                    0,
                                    R.style.JasmineSearchEditor,
                                )
                                .apply {
                                    background = null
                                    setPadding(0, 0, 0, 0)
                                    setSingleLine(true)
                                    isFocusableInTouchMode = true
                                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                                    contentDescription = "搜作品名或标签"
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                                    setTextColor(colors.onSurface.toArgb())
                                    highlightColor =
                                        colors.primary
                                            .copy(alpha = if (dark) 0.26f else 0.22f)
                                            .toArgb()
                                    filters = arrayOf(InputFilter.LengthFilter(200))
                                    imeOptions =
                                        EditorInfo.IME_ACTION_SEARCH or
                                            EditorInfo.IME_FLAG_NO_EXTRACT_UI
                                    setText(value)
                                    setSelection(length())
                                    doAfterTextChanged { change(it.toString()) }
                                    var focus: FocusInteraction.Focus? = null
                                    setOnFocusChangeListener { _, focused ->
                                        if (focused) {
                                            focus =
                                                FocusInteraction.Focus().also {
                                                    interaction.tryEmit(it)
                                                }
                                        } else {
                                            focus?.let {
                                                interaction.tryEmit(FocusInteraction.Unfocus(it))
                                            }
                                            focus = null
                                        }
                                    }
                                    setOnEditorActionListener { _, action, event ->
                                        val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER
                                        if (
                                            action == EditorInfo.IME_ACTION_SEARCH ||
                                                enter && event?.action == KeyEvent.ACTION_DOWN
                                        )
                                            submit()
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
            enabled = true,
            singleLine = true,
            visualTransformation = VisualTransformation.None,
            interactionSource = interaction,
            label = { Text("搜作品名或标签") },
            trailingIcon = { SearchSubmitButton(enabled = value.isNotBlank(), onClick = onSubmit) },
            colors = fieldColors,
            contentPadding = PaddingValues(start = 12.dp, end = 6.dp),
            container = {
                OutlinedTextFieldDefaults.Container(
                    true,
                    false,
                    interaction,
                    colors = fieldColors,
                    shape = shape,
                    focusedBorderThickness = 1.dp,
                    unfocusedBorderThickness = 1.dp,
                )
            },
        )
    }
}
