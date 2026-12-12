package app.jasmine.nativeclient

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun PikaAccountRecovery(gateway: ReaderGateway) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var questions by remember { mutableStateOf(emptyList<String>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Row {
        TextButton(
            onClick = {
                mode = "注册"
                message = ""
            }
        ) {
            Text("注册")
        }
        TextButton(
            onClick = {
                mode = "找回密码"
                message = ""
            }
        ) {
            Text("找回密码")
        }
    }
    if (mode.isEmpty()) return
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
    val fields =
        when (mode) {
            "注册" ->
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
                )
            "找回密码" -> listOf("账号")
            "回答安全问题" ->
                listOf(
                    questions.mapIndexed { n, q -> "${n+1}. $q" }.joinToString(" / ") + "（输入序号）",
                    "答案",
                )
            else -> emptyList()
        }
    val values =
        remember(mode) { mutableStateListOf<String>().apply { repeat(fields.size) { add("") } } }
    JasmineDialog(
        mode,
        {
            if (!busy) {
                mode = ""
                message = ""
            }
        },
        scrollable = true,
        dismissEnabled = !busy,
        actions = { dismiss ->
            TextButton(enabled = !busy, onClick = dismiss) { Text("关闭") }
            if (fields.isNotEmpty())
                TextButton(
                    enabled = !busy && values.all { it.isNotBlank() },
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                when (mode) {
                                    "注册" -> {
                                        val form = JSONObject()
                                        keys.forEachIndexed { n, k -> form.put(k, values[n]) }
                                        gateway.pica(
                                            JSONObject().put("op", "register").put("form", form),
                                            false,
                                        )
                                        mode = "注册完成"
                                        message = "现在可返回登录"
                                    }
                                    "找回密码" -> {
                                        email = values[0].trim()
                                        val response =
                                            gateway.pica(
                                                JSONObject()
                                                    .put("op", "forgot")
                                                    .put("email", email),
                                                false,
                                            ) as JSONObject
                                        questions = (1..3).map { response.optString("question$it") }
                                        mode = "回答安全问题"
                                        message = ""
                                    }
                                    "回答安全问题" -> {
                                        val n = values[0].toIntOrNull()
                                        require(n != null && n in 1..3) { "请输入 1–3 的序号" }
                                        val response =
                                            gateway.pica(
                                                JSONObject()
                                                    .put("op", "reset")
                                                    .put("email", email)
                                                    .put("question", n)
                                                    .put("answer", values[1]),
                                                false,
                                            ) as JSONObject
                                        mode = "重置完成"
                                        message = "新密码：" + response.getString("password")
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = e.message.orEmpty().ifBlank { "操作失败" }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(if (busy) "请求中" else "确认")
                }
        },
    ) {
        fields.forEachIndexed { n, label ->
            OutlinedTextField(
                values[n],
                { values[n] = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(label) },
                singleLine = true,
                enabled = !busy,
                visualTransformation =
                    if (label == "密码") PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
        if (message.isNotEmpty()) Text(message)
    }
}

@Composable
internal fun PikaProfile(gateway: ReaderGateway) {
    var mode by remember { mutableStateOf("") }
    var signature by remember { mutableStateOf("") }
    var oldPassword by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row {
        TextButton(
            onClick = {
                mode = "修改签名"
                error = ""
            }
        ) {
            Text("修改签名")
        }
        TextButton(
            onClick = {
                mode = "修改密码"
                error = ""
            }
        ) {
            Text("修改密码")
        }
    }
    if (mode.isEmpty()) return
    fun close() {
        if (!busy) {
            mode = ""
            signature = ""
            oldPassword = ""
            password = ""
        }
    }
    val editingSignature = mode == "修改签名"
    JasmineDialog(
        mode,
        ::close,
        dismissEnabled = !busy,
        actions = { dismiss ->
            TextButton(onClick = dismiss, enabled = !busy) { Text("返回") }
            if (mode != "已保存")
                TextButton(
                    enabled =
                        !busy &&
                            (editingSignature || oldPassword.isNotEmpty() && password.isNotEmpty()),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val request =
                                    if (editingSignature)
                                        JSONObject().put("op", "slogan").put("value", signature)
                                    else
                                        JSONObject()
                                            .put("op", "password")
                                            .put("old", oldPassword)
                                            .put("new", password)
                                gateway.pica(request)
                                oldPassword = ""
                                password = ""
                                error = ""
                                mode = "已保存"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message.orEmpty().ifBlank { "保存失败" }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text("保存")
                }
        },
    ) {
        when (mode) {
            "修改签名" ->
                OutlinedTextField(
                    signature,
                    { signature = it },
                    label = { Text("签名") },
                    enabled = !busy,
                )
            "修改密码" -> {
                OutlinedTextField(
                    oldPassword,
                    { oldPassword = it },
                    label = { Text("旧密码") },
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                )
                OutlinedTextField(
                    password,
                    { password = it },
                    label = { Text("新密码") },
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        }
        if (error.isNotEmpty()) Text(error)
    }
}
