package app.pikapika.nativeclient

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal data class ExtraPage(
    val op: String,
    val title: String,
    val id: String = "",
    val kind: String = "comic",
)

private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

private fun JSONObject.asBook() =
    Book(
        getString("_id"),
        getString("title"),
        optString("author"),
        optJSONObject("thumb")?.let { Cover(it.getString("fileServer"), it.getString("path")) },
    )

@Composable
internal fun RemoteScreen(
    api: Library,
    start: ExtraPage,
    openBook: (Book) -> Unit,
    exit: () -> Unit,
) {
    val stack = remember(start) { mutableStateListOf(start) }
    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex) else exit()
    }
    BackHandler { back() }
    key(stack.last()) {
        val screen = stack.last()
        val scope = rememberCoroutineScope()
        val c = LocalContext.current
        val blocked =
            preference(c.getSharedPreferences("settings", 0), "hideComments", "").lines().filter {
                it.isNotBlank()
            }
        var data by remember { mutableStateOf<Any?>(null) }
        var page by remember { mutableIntStateOf(1) }
        var period by remember { mutableStateOf("H24") }
        var revision by remember { mutableIntStateOf(0) }
        var error by remember { mutableStateOf<String?>(null) }
        var mirrors by remember { mutableStateOf(emptyList<String>()) }
        var draft by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var form by remember { mutableStateOf<String?>(null) }
        fun write(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            scope.launch {
                try {
                    block()
                    revision++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message
                } finally {
                    busy = false
                }
            }
        }
        val avatar =
            androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.GetContent()
            ) { uri ->
                if (uri != null)
                    write {
                        val encoded =
                            withContext(Dispatchers.IO) {
                                val options =
                                    android.graphics.BitmapFactory.Options().apply {
                                        inJustDecodeBounds = true
                                    }
                                c.contentResolver.openInputStream(uri)?.use {
                                    android.graphics.BitmapFactory.decodeStream(it, null, options)
                                }
                                var sample = 1
                                while (
                                    maxOf(options.outWidth, options.outHeight) / sample > 640
                                ) sample *= 2
                                options.inSampleSize = sample
                                options.inJustDecodeBounds = false
                                val bmp =
                                    c.contentResolver.openInputStream(uri)?.use {
                                        android.graphics.BitmapFactory.decodeStream(
                                            it,
                                            null,
                                            options,
                                        )
                                    } ?: error("图片解码失败")
                                val stream = java.io.ByteArrayOutputStream()
                                check(
                                    bmp.compress(
                                        android.graphics.Bitmap.CompressFormat.JPEG,
                                        85,
                                        stream,
                                    )
                                )
                                android.util.Base64.encodeToString(
                                    stream.toByteArray(),
                                    android.util.Base64.NO_WRAP,
                                )
                            }
                        api.extra("avatar", "jpeg" to encoded)
                    }
            }
        LaunchedEffect(screen, page, period, revision) {
            error = null
            data = null
            try {
                data =
                    api.extra(
                        screen.op,
                        "page" to page,
                        "period" to period,
                        "id" to screen.id,
                        "kind" to screen.kind,
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row {
                    TextButton(onClick = { back() }) { Text("返回") }
                    Text(screen.title, style = MaterialTheme.typography.headlineSmall)
                }
            }
            if (screen.op == "ranking")
                item {
                    Picker(period, listOf("H24", "D7", "D30")) {
                        period = listOf("H24", "D7", "D30")[it]
                    }
                }
            if (screen.op == "ranking")
                item {
                    TextButton(onClick = { stack.add(ExtraPage("knights", "上传者排行")) }) {
                        Text("上传者排行")
                    }
                }
            if (screen.op == "random") item { TextButton(onClick = { revision++ }) { Text("换一组") } }
            error?.let { item { Notice(it) { revision++ } } }
            val value = data
            if (value == null && error == null)
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            when (value) {
                is JSONArray ->
                    if (screen.op == "knights") {
                        items(value.objects()) { v ->
                            Text(v.optString("name") + " · " + v.optInt("comicsUploaded") + " 部作品")
                        }
                    } else if (screen.op == "collections") {
                        value.objects().forEach { group ->
                            item {
                                Text(
                                    group.optString("title"),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            items(group.getJSONArray("comics").objects()) { obj ->
                                TextButton(onClick = { openBook(obj.asBook()) }) {
                                    Text(obj.getString("title"))
                                }
                            }
                        }
                    } else
                        items(value.objects()) { obj ->
                            TextButton(onClick = { openBook(obj.asBook()) }) {
                                Text(obj.getString("title"))
                            }
                        }
                is JSONObject ->
                    when (screen.op) {
                        "account" ->
                            item {
                                Text(value.optString("name"))
                                Text(value.optString("slogan"))
                                TextButton(
                                    enabled = !busy,
                                    onClick = { avatar.launch("image/*") },
                                ) {
                                    Text("更换头像")
                                }
                                TextButton(
                                    enabled = !busy,
                                    onClick = { write { api.extra("punch") } },
                                ) {
                                    Text(if (value.optBoolean("isPunched")) "已签到" else "签到")
                                }
                                TextButton(onClick = { form = "slogan" }) { Text("修改签名") }
                                TextButton(onClick = { form = "password" }) { Text("修改密码") }
                                TextButton(
                                    onClick = { stack.add(ExtraPage("my_comments", "我的评论")) }
                                ) {
                                    Text("我的评论")
                                }
                            }
                        "game" ->
                            item {
                                Text(
                                    value.optString("title"),
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Text(value.optString("description"))
                                Text(value.optString("updateContent"))
                                value.optJSONArray("screenshots")?.objects()?.forEach { img ->
                                    CoverImage(
                                        Cover(img.optString("fileServer"), img.optString("path")),
                                        Modifier.fillMaxWidth().height(180.dp),
                                    )
                                }
                                val links = value.optJSONArray("androidLinks")
                                if (links != null)
                                    for (i in 0 until links.length()) {
                                        val uri = Uri.parse(links.optString(i))
                                        if (uri.scheme in listOf("https", "http"))
                                            TextButton(
                                                onClick = {
                                                    try {
                                                        c.startActivity(
                                                            Intent(Intent.ACTION_VIEW, uri)
                                                        )
                                                    } catch (e: Exception) {
                                                        error = "无法打开下载链接"
                                                    }
                                                }
                                            ) {
                                                Text("Android 下载 " + (i + 1))
                                            }
                                    }
                                if (links != null && links.length() > 0)
                                    TextButton(
                                        enabled = !busy,
                                        onClick = {
                                            busy = true
                                            scope.launch {
                                                try {
                                                    val base = java.net.URI(links.getString(0))
                                                    val html =
                                                        api.extra(
                                                            "game_links",
                                                            "url" to base.toString(),
                                                        ) as String
                                                    val doc =
                                                        android.text.Html.fromHtml(
                                                            html,
                                                            android.text.Html.FROM_HTML_MODE_LEGACY,
                                                        )
                                                    mirrors =
                                                        doc.getSpans(
                                                                0,
                                                                doc.length,
                                                                android.text.style.URLSpan::class
                                                                    .java,
                                                            )
                                                            .mapNotNull {
                                                                runCatching { base.resolve(it.url) }
                                                                    .getOrNull()
                                                                    ?.takeIf { u ->
                                                                        u.scheme in
                                                                            listOf("https", "http")
                                                                    }
                                                                    ?.toString()
                                                            }
                                                            .distinct()
                                                    if (mirrors.isEmpty())
                                                        error = "该页面未提供可解析的下载链接，可打开原始链接"
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (e: Exception) {
                                                    error = e.message
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                    ) {
                                        Text("解析下载地址")
                                    }
                                mirrors.forEachIndexed { i, url ->
                                    TextButton(
                                        onClick = {
                                            try {
                                                c.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                )
                                            } catch (e: Exception) {
                                                error = "无法打开链接"
                                            }
                                        }
                                    ) {
                                        Text("备用地址 " + (i + 1))
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        stack.add(ExtraPage("comments", "游戏评论", screen.id, "game"))
                                    }
                                ) {
                                    Text("评论")
                                }
                            }
                        else -> {
                            val docs =
                                value.optJSONArray("docs")?.objects().orEmpty().filterNot { doc ->
                                    screen.op in listOf("comments", "my_comments") &&
                                        blocked.any { doc.optString("content").contains(it, true) }
                                }
                            if (docs.isEmpty()) item { Text("暂无结果") }
                            items(docs) { obj ->
                                if (screen.op == "games")
                                    TextButton(
                                        onClick = {
                                            stack.add(
                                                ExtraPage("game", "游戏详情", obj.getString("_id"))
                                            )
                                        }
                                    ) {
                                        Text(obj.optString("title"))
                                    }
                                else
                                    Column {
                                        Text(
                                            obj.optJSONObject("_user")?.optString("name").orEmpty(),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text(obj.optString("content"))
                                        Row {
                                            TextButton(
                                                onClick = {
                                                    stack.add(
                                                        ExtraPage(
                                                            "comments",
                                                            "回复",
                                                            obj.getString("_id"),
                                                            "comment",
                                                        )
                                                    )
                                                }
                                            ) {
                                                Text("回复")
                                            }
                                            TextButton(
                                                enabled = !busy,
                                                onClick = {
                                                    write {
                                                        api.extra(
                                                            "like_comment",
                                                            "id" to obj.getString("_id"),
                                                        )
                                                    }
                                                },
                                            ) {
                                                Text("赞 " + obj.optInt("likesCount"))
                                            }
                                        }
                                    }
                            }
                            item {
                                Row {
                                    TextButton(enabled = page > 1, onClick = { page-- }) {
                                        Text("上一页")
                                    }
                                    Text("$page / " + value.optInt("pages", 1))
                                    TextButton(
                                        enabled = page < value.optInt("pages", 1),
                                        onClick = { page++ },
                                    ) {
                                        Text("下一页")
                                    }
                                }
                            }
                        }
                    }
            }
            if (screen.op == "comments")
                item {
                    OutlinedTextField(draft, { draft = it }, label = { Text("评论内容") })
                    Button(
                        enabled = draft.isNotBlank() && !busy,
                        onClick = {
                            write {
                                api.extra(
                                    "post",
                                    "kind" to screen.kind,
                                    "id" to screen.id,
                                    "content" to draft.trim(),
                                )
                                draft = ""
                                page = 1
                            }
                        },
                    ) {
                        Text("发表")
                    }
                }
        }
        form?.let { mode ->
            FormDialog(
                if (mode == "password") "修改密码" else "修改签名",
                if (mode == "password") listOf("旧密码", "新密码") else listOf("签名"),
                { form = null },
            ) { values ->
                if (mode == "password")
                    api.extra("password", "old" to values[0], "new" to values[1])
                else api.extra("slogan", "value" to values[0])
                revision++
                form = null
            }
        }
    }
}

@Composable
internal fun FormDialog(
    title: String,
    fields: List<String>,
    close: () -> Unit,
    submit: suspend (List<String>) -> Unit,
) {
    val values =
        remember(title) { mutableStateListOf<String>().apply { repeat(fields.size) { add("") } } }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(title) },
        text = {
            LazyColumn {
                items(fields.size) { i ->
                    OutlinedTextField(
                        values[i],
                        { values[i] = it },
                        label = { Text(fields[i]) },
                        singleLine = true,
                        visualTransformation =
                            if (fields[i].contains("密码")) PasswordVisualTransformation()
                            else VisualTransformation.None,
                    )
                }
                error?.let { item { Text(it) } }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && values.all { it.isNotBlank() },
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            submit(values.toList())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                Text("确认")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun AccountRecovery() {
    var mode by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var questions by remember { mutableStateOf(emptyList<String>()) }
    var result by remember { mutableStateOf("") }
    suspend fun call(op: String, vararg fields: Pair<String, Any?>): Any =
        withContext(Dispatchers.IO) {
            val o = JSONObject().put("op", op)
            fields.forEach { (k, v) -> o.put(k, v) }
            JSONTokener(NativeCore.extra("", o.toString())).nextValue()
        }
    Row {
        TextButton(onClick = { mode = "register" }) { Text("注册") }
        TextButton(onClick = { mode = "forgot" }) { Text("找回密码") }
    }
    when (mode) {
        "register" ->
            FormDialog(
                "注册",
                listOf(
                    "账号",
                    "密码",
                    "昵称",
                    "生日 YYYY-MM-DD",
                    "性别 m / f / bot",
                    "问题一",
                    "答案一",
                    "问题二",
                    "答案二",
                    "问题三",
                    "答案三",
                ),
                { mode = "" },
            ) { v ->
                val keys =
                    listOf(
                        "email",
                        "password",
                        "name",
                        "birthday",
                        "gender",
                        "question1",
                        "answer1",
                        "question2",
                        "answer2",
                        "question3",
                        "answer3",
                    )
                val form = JSONObject()
                keys.forEachIndexed { i, k -> form.put(k, v[i]) }
                call("register", "form" to form)
                mode = ""
                result = "注册成功，请登录"
            }
        "forgot" ->
            FormDialog("找回密码", listOf("账号"), { mode = "" }) { v ->
                email = v[0]
                val o = call("forgot", "email" to email) as JSONObject
                questions = (1..3).map { o.getString("question$it") }
                mode = "reset"
            }
        "reset" ->
            FormDialog(
                "回答安全问题",
                listOf(
                    questions.mapIndexed { i, q -> "${i+1}. $q" }.joinToString(" / ") + "（填序号）",
                    "答案",
                ),
                { mode = "" },
            ) { v ->
                val no = v[0].toInt()
                require(no in 1..3) { "请输入 1 至 3" }
                val response =
                    call("reset", "email" to email, "question" to no, "answer" to v[1])
                        as JSONObject
                result = "新密码：" + response.getString("password")
                mode = ""
            }
    }
    if (result.isNotEmpty())
        AlertDialog(
            onDismissRequest = { result = "" },
            text = { Text(result) },
            confirmButton = { TextButton(onClick = { result = "" }) { Text("关闭") } },
        )
}
