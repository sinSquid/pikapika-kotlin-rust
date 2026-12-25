package app.jasmine.nativeclient

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp

private val selectOptionHeight = 48.dp
internal val joinedSelectRadius = 10.dp

@Composable
internal fun joinedSelectBrush(accent: Color): Brush {
    val surface = MaterialTheme.colorScheme.surface
    val dark = surface.luminance() < 0.5f
    val tint = if (dark) 0.24f else 0.16f
    val opacity = if (canBlurBackdrop) 0.84f else 0.97f
    return Brush.horizontalGradient(
        listOf(
            lerp(lerp(surface, Color.White, if (dark) 0.05f else 0.15f), accent, tint * 0.62f).copy(alpha = opacity),
            lerp(surface, accent, tint + 0.09f).copy(alpha = opacity),
        ),
    )
}


internal enum class JasmineSelectSpacing(val gap: Dp) {
    Dense(3.dp), Compact(3.dp), Normal(6.dp), Relaxed(8.dp),
}

@Composable
internal fun <T> JasmineSelect(
    options: List<Pair<T, String>>,
    selected: T,
    width: Dp = 168.dp,
    plain: Boolean = false,
    enabled: Boolean = true,
    expanded: Boolean? = null,
    onExpandedChange: (Boolean) -> Unit = {},
    anchor: (@Composable (label: String, enabled: Boolean, onOpen: () -> Unit) -> Unit)? = null,
    spacing: JasmineSelectSpacing = JasmineSelectSpacing.Normal,
    joinedBrush: Brush? = null,
    onMenuBounds: ((Rect) -> Unit)? = null,
    alignEnd: Boolean = false,
    onSelect: (T) -> Unit,
) {
    var localExpanded by remember { mutableStateOf(false) }
    val canOpen = enabled && options.isNotEmpty()
    val label = options.firstOrNull { it.first == selected }?.second ?: options.firstOrNull()?.second ?: "—"
    val colors = MaterialTheme.colorScheme
    val dense = spacing == JasmineSelectSpacing.Dense
    val joined = joinedBrush != null
    val optionHeight = if (joined) 40.dp else if (dense) 36.dp else selectOptionHeight
    val optionGap = if (joined) 0.dp else spacing.gap
    val selectMenuHeight = if (joined) optionHeight * 7 + 8.dp
        else optionHeight * 6 + optionGap * 5 + 16.dp
    val shape = if (joinedBrush == null) RoundedCornerShape(12.dp)
        else RoundedCornerShape(bottomStart = joinedSelectRadius, bottomEnd = joinedSelectRadius)
    var anchorWidth by remember { mutableStateOf(0) }
    val menuWidth = if (joinedBrush == null) width else with(LocalDensity.current) { anchorWidth.toDp() }
    val anchorModifier = if (!joined && !alignEnd) Modifier else Modifier.onSizeChanged { anchorWidth = it.width }
    val fill = Brush.linearGradient(
        listOf(lerp(colors.surface, colors.primary, 0.08f).copy(alpha = 0.92f),
            colors.surfaceContainerHigh.copy(alpha = 0.92f)),
    )
    fun setExpanded(open: Boolean) {
        if (open && !canOpen) return
        if (expanded == null) localExpanded = open
        onExpandedChange(open)
    }
    LaunchedEffect(canOpen) {
        if (!canOpen && (expanded ?: localExpanded)) setExpanded(false)
    }

    Box(anchorModifier) {
        val open = { setExpanded(true) }
        if (anchor != null) {
            anchor(label, canOpen, open)
        } else if (plain) {
            Row(
                Modifier.heightIn(min = 40.dp)
                    .clickable(interactionSource = null, indication = null, enabled = canOpen, role = Role.Button, onClick = open)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                JasmineIcon(JasmineGlyph.Next, Modifier.size(12.dp).rotate(if (expanded ?: localExpanded) -90f else 90f),
                    color = colors.onSurfaceVariant.copy(alpha = 0.68f))
            }
        } else {
            TextButton(onClick = open, enabled = canOpen) {
                Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(4.dp))
                JasmineIcon(JasmineGlyph.Next, Modifier.size(12.dp).rotate(if (expanded ?: localExpanded) -90f else 90f),
                    color = androidx.compose.material3.LocalContentColor.current)
            }
        }
        val measureMenu = if (onMenuBounds == null) Modifier else Modifier.onGloballyPositioned {
            val origin = it.positionOnScreen()
            if (origin != Offset.Unspecified && origin.isValid()) onMenuBounds(Rect(origin, Size(it.size.width.toFloat(), it.size.height.toFloat())))
        }
        val menuModifier = Modifier.width(menuWidth).heightIn(max = selectMenuHeight).then(measureMenu)
            .background(joinedBrush ?: fill, shape).selectableGroup()
        // Material adds 8 dp at each end of its scroll column. Leave 4 dp for the joined menu.
        val fittedMenu = if (!joined) menuModifier else menuModifier.layout { measurable, constraints ->
            val trim = 4.dp.roundToPx()
            val menu = measurable.measure(constraints.offset(vertical = trim * 2))
            layout(menu.width, menu.height - trim * 2) { menu.placeRelative(0, -trim) }
        }
        DropdownMenu(
            offset = with(androidx.compose.ui.platform.LocalDensity.current) {
                androidx.compose.ui.unit.DpOffset((anchorWidth.toDp() - width).coerceAtLeast(0.dp), 0.dp)
            },
            expanded = canOpen && (expanded ?: localExpanded),
            onDismissRequest = { setExpanded(false) },
            // The Material menu owns scrolling, including when the keyboard reduces the viewport.
            modifier = fittedMenu,
            shape = shape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = if (joinedBrush == null) BorderStroke(1.dp, colors.outlineVariant) else null,
        ) {
            options.forEachIndexed { index, (value, title) ->
                if (index > 0 && optionGap > 0.dp) Spacer(Modifier.height(optionGap))
                val active = value == selected
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = optionHeight)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) colors.primaryContainer.copy(alpha = 0.70f) else Color.Transparent)
                        .selectable(active, role = Role.RadioButton) {
                            setExpanded(false)
                            onSelect(value)
                        }
                        .padding(horizontal = if (joinedBrush == null) 12.dp else 8.dp, vertical = if (joined || dense) 4.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        textAlign = if (alignEnd) androidx.compose.ui.text.style.TextAlign.End else null,
                        fontSize = if (dense) 14.sp else MaterialTheme.typography.bodyMedium.fontSize)
                    if (active) JasmineIcon(JasmineGlyph.Check, Modifier.size(18.dp), color = colors.primary)
                    else if (alignEnd) Spacer(Modifier.size(18.dp))
                }
            }
        }
    }
}
