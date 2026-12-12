package app.pikapika.nativeclient

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val jasmineTypography =
    Typography().let { type ->
        type.copy(
            headlineLarge =
                type.headlineLarge.copy(
                    fontSize = 30.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            headlineSmall =
                type.headlineSmall.copy(
                    fontSize = 24.sp,
                    lineHeight = 31.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            titleLarge =
                type.titleLarge.copy(
                    fontSize = 21.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            titleMedium = type.titleMedium.copy(fontWeight = FontWeight.Medium),
        )
    }

internal enum class JasmineGlyph {
    Clock,
    Lock,
    Warning,
    ClearGroup,
    Discover,
    Library,
    History,
    Settings,
    Search,
    Book,
    Back,
    Next,
    Play,
    Account,
    Network,
    CheckIn,
    Close,
    Favorite,
    FavoriteFilled,
    Download,
    DownloadBatch,
    ChapterList,
    Info,
    FolderManage,
    FolderAdd,
    Edit,
    Trash,
    BookTrash,
    ReadOffline,
    CalendarTime,
    SortOrder,
    Star,
    Refresh,
    Check,
}

@Composable
internal fun JasmineIcon(
    glyph: JasmineGlyph,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Canvas(modifier.size(24.dp)) {
        val scale = size.minDimension / 24f
        val stroke = Stroke(1.65f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun point(x: Float, y: Float) = Offset(x * scale, y * scale)
        fun shape(vararg pairs: Pair<Float, Float>, closed: Boolean = false) {
            val path =
                Path().apply {
                    moveTo(pairs.first().first * scale, pairs.first().second * scale)
                    for ((x, y) in pairs.drop(1)) lineTo(x * scale, y * scale)
                    if (closed) close()
                }
            drawPath(path, color, style = stroke)
        }
        fun circle(x: Float, y: Float, radius: Float) =
            drawCircle(color, radius * scale, point(x, y), style = stroke)
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float = 2f) =
            drawRoundRect(
                color,
                point(x, y),
                Size(w * scale, h * scale),
                CornerRadius(r * scale),
                style = stroke,
            )
        when (glyph) {
            JasmineGlyph.Check -> shape(5f to 12f, 10f to 17f, 19f to 7f)
            JasmineGlyph.Info -> {
                circle(12f, 12f, 9f)
                shape(12f to 11f, 12f to 16f)
                drawCircle(color, scale, point(12f, 8f))
            }
            JasmineGlyph.Discover -> {
                circle(12f, 12f, 9f)
                shape(15.8f to 8.2f, 13.6f to 13.6f, 8.2f to 15.8f, 10.4f to 10.4f, closed = true)
            }
            JasmineGlyph.Library -> {
                box(4f, 4f, 5f, 16f, 1f)
                box(10.5f, 4f, 4.5f, 16f, 1f)
                shape(16.8f to 5f, 20.3f to 19.5f)
            }
            JasmineGlyph.History -> {
                circle(12f, 12f, 9f)
                shape(12f to 7f, 12f to 12f, 15.6f to 14.5f)
            }
            JasmineGlyph.Settings -> {
                shape(4f to 6f, 20f to 6f)
                shape(4f to 12f, 20f to 12f)
                shape(4f to 18f, 20f to 18f)
                drawCircle(color, 2f * scale, point(9f, 6f))
                drawCircle(color, 2f * scale, point(15f, 12f))
                drawCircle(color, 2f * scale, point(10f, 18f))
            }
            JasmineGlyph.Search -> {
                circle(10.5f, 10.5f, 6.2f)
                shape(15.2f to 15.2f, 20f to 20f)
            }
            JasmineGlyph.CalendarTime -> {
                shape(7f to 3f, 7f to 7f)
                shape(15f to 3f, 15f to 7f)
                shape(19f to 10f, 19f to 5f, 4f to 5f, 4f to 20f, 10f to 20f)
                shape(4f to 9f, 19f to 9f)
                circle(16.5f, 16.5f, 4.5f)
                shape(16.5f to 14f, 16.5f to 16.5f, 18.5f to 17.5f)
            }
            JasmineGlyph.SortOrder -> {
                shape(4f to 6f, 13f to 6f)
                shape(4f to 12f, 11f to 12f)
                shape(4f to 18f, 8f to 18f)
                shape(18f to 5f, 18f to 19f)
                shape(14.5f to 15.5f, 18f to 19f, 21.5f to 15.5f)
            }
            JasmineGlyph.Star -> {
                val star =
                    Path().apply {
                        moveTo(12f * scale, 2.5f * scale)
                        val points =
                            arrayOf(
                                15f to 8.6f,
                                21.8f to 9.6f,
                                16.9f to 14.4f,
                                18f to 21.2f,
                                12f to 18f,
                                6f to 21.2f,
                                7.1f to 14.4f,
                                2.2f to 9.6f,
                                9f to 8.6f,
                            )
                        for ((x, y) in points) lineTo(x * scale, y * scale)
                        close()
                    }
                drawPath(star, color, style = stroke)
            }
            JasmineGlyph.ClearGroup -> {
                shape(3f to 15f, 3f to 3f, 15f to 3f)
                shape(10f to 19f, 6f to 19f, 6f to 6f, 18f to 6f, 18f to 9f)
                shape(11f to 13f, 22f to 13f)
                shape(13f to 13f, 14f to 21f, 20f to 21f, 21f to 13f)
                shape(15f to 13f, 15f to 11f, 18f to 11f, 18f to 13f)
            }
            JasmineGlyph.Clock -> {
                drawCircle(color, 8f * scale, point(12f, 12f), style = stroke)
                shape(12f to 7f, 12f to 12f, 15f to 14f)
            }
            JasmineGlyph.Lock -> {
                box(5f, 10f, 14f, 11f)
                drawArc(
                    color,
                    180f,
                    180f,
                    false,
                    point(8f, 4f),
                    Size(8f * scale, 12f * scale),
                    style = stroke,
                )
            }
            JasmineGlyph.Warning -> {
                shape(12f to 3f, 22f to 20f, 2f to 20f, 12f to 3f)
                shape(12f to 9f, 12f to 13f)
                drawCircle(color, scale, point(12f, 16f))
            }
            JasmineGlyph.Refresh -> {
                drawArc(
                    color,
                    -65f,
                    270f,
                    false,
                    point(4.5f, 4.5f),
                    Size(15f * scale, 15f * scale),
                    style = stroke,
                )
                shape(15f to 2.5f, 15f to 7f, 19.5f to 7f)
            }
            JasmineGlyph.Book -> {
                box(5f, 3.5f, 14f, 17f)
                shape(9f to 4f, 9f to 20f)
                shape(12f to 8.5f, 16f to 8.5f)
            }
            JasmineGlyph.Back -> {
                shape(14f to 5f, 7f to 12f, 14f to 19f)
                shape(7f to 12f, 21f to 12f)
            }
            JasmineGlyph.Next -> shape(9f to 6f, 15f to 12f, 9f to 18f)
            JasmineGlyph.Close -> {
                shape(6f to 6f, 18f to 18f)
                shape(18f to 6f, 6f to 18f)
            }
            JasmineGlyph.Play -> shape(8f to 5f, 19f to 12f, 8f to 19f, closed = true)
            JasmineGlyph.Favorite,
            JasmineGlyph.FavoriteFilled -> {
                val heart =
                    Path().apply {
                        moveTo(12f * scale, 20f * scale)
                        cubicTo(
                            9f * scale,
                            17.5f * scale,
                            3.5f * scale,
                            13.5f * scale,
                            3.5f * scale,
                            9f * scale,
                        )
                        cubicTo(
                            3.5f * scale,
                            4.5f * scale,
                            9f * scale,
                            3f * scale,
                            12f * scale,
                            7.5f * scale,
                        )
                        cubicTo(
                            15f * scale,
                            3f * scale,
                            20.5f * scale,
                            4.5f * scale,
                            20.5f * scale,
                            9f * scale,
                        )
                        cubicTo(
                            20.5f * scale,
                            13.5f * scale,
                            15f * scale,
                            17.5f * scale,
                            12f * scale,
                            20f * scale,
                        )
                        close()
                    }
                if (glyph == JasmineGlyph.FavoriteFilled) drawPath(heart, color)
                else drawPath(heart, color, style = stroke)
            }
            JasmineGlyph.Download -> {
                shape(12f to 3.5f, 12f to 14.5f)
                shape(8f to 10.5f, 12f to 14.5f, 16f to 10.5f)
                shape(4.5f to 15f, 4.5f to 20f, 19.5f to 20f, 19.5f to 15f)
            }
            JasmineGlyph.DownloadBatch -> {
                shape(4f to 15f, 4f to 4f, 13f to 4f)
                box(7.5f, 7.5f, 8.5f, 12.5f, 1f)
                shape(19f to 8f, 19f to 17.5f)
                shape(16.5f to 15f, 19f to 17.5f, 21.5f to 15f)
            }
            JasmineGlyph.FolderManage,
            JasmineGlyph.FolderAdd -> {
                shape(
                    3f to 19.5f,
                    3f to 6f,
                    9f to 6f,
                    11f to 8.5f,
                    20.5f to 8.5f,
                    20.5f to 19.5f,
                    3f to 19.5f,
                )
                if (glyph == JasmineGlyph.FolderAdd) {
                    shape(12f to 11f, 12f to 17f)
                    shape(9f to 14f, 15f to 14f)
                } else {
                    shape(7f to 12f, 17f to 12f)
                    shape(7f to 16f, 17f to 16f)
                    drawCircle(color, 1.3f * scale, point(10f, 12f))
                    drawCircle(color, 1.3f * scale, point(14f, 16f))
                }
            }
            JasmineGlyph.Edit -> {
                shape(4f to 20f, 5f to 15f, 16.8f to 3.5f, 20.5f to 7.2f, 9f to 19f, 4f to 20f)
                shape(14.5f to 5.8f, 18.2f to 9.5f)
            }
            JasmineGlyph.Trash -> {
                shape(4f to 7f, 20f to 7f)
                shape(8.5f to 7f, 8.5f to 4f, 15.5f to 4f, 15.5f to 7f)
                shape(6f to 8f, 7f to 20f, 17f to 20f, 18f to 8f)
                shape(10f to 10f, 10f to 16.5f)
                shape(14f to 10f, 14f to 16.5f)
            }
            JasmineGlyph.BookTrash -> {
                shape(11f to 20f, 4f to 20f, 4f to 4f, 18f to 4f, 18f to 9f)
                shape(7.5f to 4f, 7.5f to 20f)
                shape(12f to 13f, 21f to 13f)
                shape(13.5f to 13f, 14f to 21f, 19f to 21f, 19.5f to 13f)
                shape(15.5f to 13f, 15.5f to 11f, 18f to 11f, 18f to 13f)
            }
            JasmineGlyph.ReadOffline -> {
                shape(
                    12f to 7f,
                    8f to 5.5f,
                    3.5f to 5.5f,
                    3.5f to 18f,
                    8f to 18f,
                    12f to 19.5f,
                    16f to 18f,
                    20.5f to 18f,
                    20.5f to 5.5f,
                    16f to 5.5f,
                    12f to 7f,
                    12f to 19.5f,
                )
            }
            JasmineGlyph.ChapterList -> {
                for (y in listOf(6f, 12f, 18f)) {
                    drawCircle(color, scale, point(5f, y))
                    shape(9f to y, 20f to y)
                }
            }
            JasmineGlyph.Account -> {
                circle(12f, 7.7f, 3.4f)
                box(5f, 13.5f, 14f, 6.5f, 3f)
            }
            JasmineGlyph.Network -> {
                shape(4f to 17f, 4f to 19f)
                shape(9f to 13f, 9f to 19f)
                shape(14f to 9f, 14f to 19f)
                shape(19f to 5f, 19f to 19f)
            }
            JasmineGlyph.CheckIn -> {
                box(3.5f, 5f, 17f, 15.5f)
                shape(7.5f to 3f, 7.5f to 7f)
                shape(16.5f to 3f, 16.5f to 7f)
                shape(4f to 9f, 20f to 9f)
                shape(8f to 14.5f, 11f to 17f, 16f to 12.5f)
            }
        }
    }
}

internal enum class MainTab(val label: String, val icon: JasmineGlyph) {
    Discover("发现", JasmineGlyph.Discover),
    Library("书架", JasmineGlyph.Library),
    History("历史", JasmineGlyph.History),
    Settings("设置", JasmineGlyph.Settings),
}

@Composable
internal fun MainNavigation(selected: MainTab, onSelect: (MainTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.background(
            Brush.verticalGradient(listOf(colors.surface, colors.surfaceContainerLow))
        )
    ) {
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 6.dp)) {
            for (tab in MainTab.entries) {
                val active = tab == selected
                val foreground = if (active) colors.onSurface else colors.onSurfaceVariant
                Box(
                    Modifier.weight(1f).heightIn(min = 52.dp).selectable(active, role = Role.Tab) {
                        onSelect(tab)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    if (active)
                        Box(
                            Modifier.align(Alignment.BottomCenter)
                                .height(3.dp)
                                .fillMaxWidth(0.5f)
                                .background(colors.primary)
                        )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        JasmineIcon(tab.icon, Modifier.size(20.dp), foreground)
                        Text(
                            tab.label,
                            color = foreground,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            Modifier.padding(start = 12.dp).semantics { heading() },
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        Surface(shape = RoundedCornerShape(14.dp), color = colors.surface) { Column { content() } }
    }
}
