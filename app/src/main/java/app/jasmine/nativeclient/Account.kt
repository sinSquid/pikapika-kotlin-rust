package app.jasmine.nativeclient

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal enum class LoginStatus(val label: String) {
    SignedOut("登录账号"),
    Checking("账号状态"),
    ReadFailed("登录信息读取失败"),
    OtherRoute("当前线路需要登录"),
    Authenticated("已登录"),
    Expired("登录已失效"),
    Unverified("登录状态待验证"),
}

internal class AccountSession private constructor(val uid: Long, val username: String, @Volatile var payload: JSONObject) {
    internal val validationLock = Any()
    internal var checkedRevision = -1L
    internal var checkedThrough = 0L
    internal var checkedFailure: ApiFailure? = null
    fun encode(): String = payload.toString()

    companion object {
        const val key = "account"

        fun decode(raw: String?): AccountSession? = raw?.let {
            runCatching {
                val json = JSONObject(it)
                val uid = json.getLong("uid")
                val username = json.getString("username")
                if (uid <= 0 || username.isBlank() || (json.optString("pica_token").isBlank() && json.optJSONObject("cookie_jar") == null && json.optString("cookies").isBlank())) null
                else AccountSession(uid, username, json)
            }.getOrNull()
        }
    }
}

@Composable
internal fun AccountDialog(
    session: AccountSession?,
    onClose: () -> Unit,
    login: suspend (String, String) -> Unit,
    logout: suspend () -> Unit,
    reauthenticate: Boolean = false,
    gateway: ReaderGateway,
) {
    var username by remember(session, reauthenticate) {
        mutableStateOf(if (reauthenticate) session?.username.orEmpty() else "")
    }
    var password by remember { mutableStateOf("") }
    var switching by remember(session, reauthenticate) { mutableStateOf(session == null || reauthenticate) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val canLogin = !busy && username.isNotBlank() && password.isNotEmpty()

    fun request(failureMessage: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
                password = ""
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                error = failureMessage
            } finally {
                busy = false
            }
        }
    }

    fun submit() {
        if (canLogin) request("登录失败，请检查账号、密码或网络。") { login(username, password) }
    }

    JasmineDialog(
        title = if (switching) "登录" else "Pika 账号",
        settingsWidth = true,
        onDismissRequest = onClose,
        dismissEnabled = !busy,
        scrollable = true,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(shape = CircleShape, color = colors.primary, contentColor = colors.onPrimary) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        JasmineIcon(JasmineGlyph.Account, Modifier.size(22.dp), color = colors.onPrimary)
                    }
                }
                if (session == null) {
                    Text("登录后可以管理收藏和签到", style = type.bodyMedium)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("当前账号", style = type.labelMedium)
                        Text(session.username, style = type.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        if (switching) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LoginField("用户名", username, { username = it }, !busy, false, ::submit)
                LoginField("密码", password, { password = it }, !busy, true, ::submit)
            }
        }

        error?.let {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = colors.errorContainer,
                contentColor = colors.onErrorContainer,
            ) {
                Text(it, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = type.bodyMedium)
            }
        }

        if (switching) {
            PikaAccountRecovery(gateway)
            SettingsGlassButton("登录", busy, "正在登录", canLogin,
                Modifier.align(Alignment.CenterHorizontally).fillMaxWidth(0.80f).padding(top = 4.dp), ::submit)
            if (session != null) {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        username = ""
                        password = ""
                        error = null
                        switching = false
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("取消切换") }
            }
        } else {
            PikaProfile(gateway)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        error = null
                        switching = true
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("切换账号") }
                TextButton(
                    enabled = !busy,
                    onClick = { request("退出失败，请重试。") { logout() } },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("退出账号", color = if (busy) colors.onSurfaceVariant else colors.error) }
            }
        }
    }
}


@Composable
private fun LoginField(label: String, value: String, change: (String) -> Unit, enabled: Boolean,
    secret: Boolean, submit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.small
    BasicTextField(value, change, Modifier.fillMaxWidth(0.92f).onFocusChanged { focused = it.isFocused }
        .semantics { contentDescription = label }, enabled = enabled, singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
            imeAction = if (secret) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        decorationBox = { input ->
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .background(colors.surfaceContainerLow, shape)
                .border(1.dp, if (focused) androidx.compose.ui.graphics.lerp(colors.outlineVariant, colors.outline, 0.32f) else colors.outlineVariant, shape)
                .padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(label, color = colors.onSurfaceVariant)
                input()
            }
        })
}
