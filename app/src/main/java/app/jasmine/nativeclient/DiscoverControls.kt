package app.jasmine.nativeclient

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

internal class DiscoverWeeklyState(private val gateway: ReaderGateway, private val scope: CoroutineScope) {
    var isOpen by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var weeks by mutableStateOf(emptyList<Pair<String, String>>())
        private set
    var topics by mutableStateOf(emptyList<Pair<String, String>>())
        private set
    var week by mutableStateOf("")
        private set
    var topic by mutableStateOf("")
        private set
    var catalog by mutableStateOf<CatalogState?>(null)
        private set

    fun open() {
        isOpen = true
        val current = catalog
        if (current == null) loadOptions() else current.refreshRanking()
    }

    fun close() {
        isOpen = false
    }

    fun loadOptions() {
        if (loading) return
        loading = true
        failed = false
        scope.launch {
            try {
                applyOptions(gateway.weekly())
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
    }

    private fun applyOptions(options: JSONObject) {
        val (newWeeks, newTopics) = weeklyOptions(options)
        val selectedWeek = week.ifBlank { PikaApplication.listPreference("ranking_period").orEmpty() }.takeIf { id -> newWeeks.any { it.first == id } } ?: newWeeks.first().first
        val selectedTopic = topic.takeIf { id -> newTopics.any { it.first == id } } ?: newTopics.first().first
        weeks = newWeeks
        topics = newTopics
        if (catalog == null) {
            catalog = CatalogState(gateway, scope, CatalogQuery.Weekly(selectedWeek, selectedTopic)) {}.also { it.fetch() }
        } else if (week != selectedWeek || topic != selectedTopic) {
            catalog?.submit(CatalogQuery.Weekly(selectedWeek, selectedTopic))
        }
        week = selectedWeek
        topic = selectedTopic
    }

    fun selectWeek(value: String) {
        if (week == value) return
        week = value
        PikaApplication.saveListPreference("ranking_period", value)
        catalog?.submit(CatalogQuery.Weekly(week, topic))
    }

    fun selectTopic(value: String) {
        if (topic == value) return
        topic = value
        catalog?.submit(CatalogQuery.Weekly(week, topic))
    }
}

internal fun weeklyOptions(options: JSONObject): Pair<List<Pair<String, String>>, List<Pair<String, String>>> {
    val weeks = weekPairs(options, "categories", "time")
    val topics = weekPairs(options, "type", "title")
    require(weeks.isNotEmpty() && topics.isNotEmpty())
    return weeks to topics
}

private fun weekPairs(data: JSONObject, key: String, label: String): List<Pair<String, String>> {
    val items = data.optJSONArray(key) ?: return emptyList()
    return List(items.length()) { index ->
        val item = items.getJSONObject(index)
        val id = item.getString("id")
        require(!item.isNull("id") && id.isNotBlank())
        val title = item.optString(label, id)
        val displayTitle = if (key == "type" && id == "hanman" && (item.isNull(label) || title.isBlank())) {
            "韩漫"
        } else {
            title
        }
        id to displayTitle
    }.distinctBy { it.first }
}

@Composable
internal fun DiscoverControlIcon(icon: JasmineGlyph, description: String, active: Boolean = false, enabled: Boolean = true,
    onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
        Box(
            Modifier.size(36.dp).background(
                if (active) colors.primaryContainer else colors.surfaceContainerLow,
                RoundedCornerShape(10.dp),
            ),
            contentAlignment = Alignment.Center,
        ) {
            JasmineIcon(icon, Modifier.size(20.dp), color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun DiscoverFilterMenu(
    icon: JasmineGlyph,
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    expanded: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    JasmineSelect(
        options, selected, expanded = expanded,
        spacing = JasmineSelectSpacing.Dense,
        onExpandedChange = { if (it) onOpen() else onDismiss() },
        anchor = { current, enabled, open ->
            if (selected == options.firstOrNull()?.first) {
                DiscoverControlIcon(icon, "$label，$current", active = expanded, enabled = enabled, onClick = open)
            } else {
                val colors = MaterialTheme.colorScheme
                Row(Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = open)
                    .semantics { contentDescription = "$label，$current"; stateDescription = if (expanded) "已展开" else "已收起" }
                    .padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    JasmineIcon(icon, Modifier.size(18.dp), colors.primary)
                    Text(current, style = MaterialTheme.typography.labelLarge, color = colors.primary, maxLines = 1)
                    JasmineIcon(JasmineGlyph.Next, Modifier.size(12.dp).rotate(if (expanded) -90f else 90f), colors.primary)
                }
            }
        },
    ) { if (it != selected) onSelect(it) }
}

@Composable
internal fun DiscoverWeeklyPanel(
    state: DiscoverWeeklyState,
    gateway: ReaderGateway,
    canOpen: Boolean,
    openingAlbum: Long?,
    cancelOpen: () -> Unit,
    onOpen: (Long, () -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    JasmineModal(
        onDismissRequest = state::close,
        onStartHide = cancelOpen,
        visible = state.isOpen,
        layout = ModalLayout(
            width = ModalSize.Fraction(0.90f), height = ModalSize.Fraction(0.90f),
            maxWidth = null, maxHeight = null, position = ModalPosition.BottomRight,
        ),
        glass = ModalGlassStyle(
            tint = lerp(colors.surface, colors.primary, 0.08f),
            gradientEnd = colors.surfaceContainerHigh,
            scrimOpacity = 0.12f,
            blurRadius = 12.dp,
        ),
        dismissLabel = "关闭排行榜",
    ) {
        val catalog = state.catalog
        if (catalog == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    state.failed -> JasmineRetryButton("筛选条件", onRetry = state::loadOptions)
                    state.loading -> CatalogGridSkeleton(3, Modifier, 10.dp, 110.dp, 0.dp, "正在加载排行榜")
                    else -> Text("暂无榜单")
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        DiscoverWeeklySelect("周期", state.weeks, state.week, state::selectWeek)
                    }
                    Text("按浏览量", Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (state.topics.size > 1) DiscoverWeeklySelect("类型", state.topics, state.topic, state::selectTopic)
                CatalogGrid(
                    state = catalog, gateway = gateway, canOpen = canOpen && state.isOpen,
                    columns = 3, autoLoad = true, openingAlbum = openingAlbum, horizontalPadding = 0.dp,
                    modifier = Modifier.weight(1f).padding(top = 6.dp), onOpen = onOpen,
                )
            }
        }
    }
}

@Composable
private fun DiscoverWeeklySelect(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(48.dp), style = MaterialTheme.typography.labelLarge)
        BoxWithConstraints(Modifier.weight(1f)) {
            var expanded by remember { mutableStateOf(false) }
            JasmineSelect(options, selected, width = maxWidth, spacing = JasmineSelectSpacing.Dense,
                expanded = expanded, onExpandedChange = { expanded = it },
                onSelect = onSelect, anchor = { current, enabled, open ->
                OutlinedButton(
                    onClick = open,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "$label，$current" },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(current, Modifier.weight(1f).padding(end = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    SettingsExpandArrow(expanded)
                }
            })
        }
    }
}
