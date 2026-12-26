package app.jasmine.nativeclient

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun ApiFailure.confirmsExpiry() = code == 401L && kind in setOf("authentication", "http", "service")

internal class RememberedLogin(val uid: Long, val origin: String, val username: String, val password: String) {
    fun encode(): String = JSONObject().put("uid", uid).put("origin", origin)
        .put("username", username).put("password", password).toString()

    fun matches(route: String, account: AccountSession?): Boolean =
        origin == route.trimEnd('/') && (account == null || account.uid == uid)

    companion object {
        const val key = "remembered_login"
        const val allowed = "auto_login_allowed"

        fun decode(raw: String?): RememberedLogin? = runCatching {
            val data = JSONObject(raw ?: return null)
            val uid = data.getLong("uid")
            val origin = data.get("origin") as String
            val username = data.get("username") as String
            val password = data.get("password") as String
            if (uid <= 0 || origin.isBlank() || username.isBlank() || password.isEmpty()) return null
            RememberedLogin(uid, origin.trimEnd('/'), username, password)
        }.getOrNull()
    }
}

/** One stable identity per login, shared by the UI and download workers. */
internal object SessionVault {
    data class Verification(val owner: AccountSession, val revision: Long, val status: LoginStatus)
    val verification = kotlinx.coroutines.flow.MutableStateFlow<Verification?>(null)

    @Synchronized fun report(request: Request, status: LoginStatus): Long {
        if (isCurrent(request)) verification.value = Verification(request.owner, revision, status)
        return nextRequest
    }

    @Synchronized fun isCurrent(result: Verification) = active === result.owner && revision == result.revision

    @Synchronized fun isExpired(owner: AccountSession): Boolean =
        verification.value?.let { it.owner === owner && isCurrent(it) && it.status == LoginStatus.Expired } == true

    private val initialization = Mutex()
    private var initialized = false
    private var active: AccountSession? = null
    private var revision = 0L
    private var nextRequest = 0L
    private val writers = mutableMapOf<String, Long>()
    private lateinit var prefs: PrivatePreferences

    class ReadFailure : java.io.IOException("Local session could not be restored")

    suspend fun load(storage: PrivatePreferences): AccountSession? = initialization.withLock {
        if (!initialized) {
            prefs = storage
            val restored = withContext(Dispatchers.IO) {
                try {
                    storage.readStored(AccountSession.key)?.let { raw ->
                        AccountSession.decode(raw) ?: throw ReadFailure()
                    }
                } catch (error: Exception) {
                    android.util.Log.w("JasmineSession", "event=restore_failed")
                    throw ReadFailure()
                }
            }
            synchronized(this) { active = restored }
            initialized = true
        }
        synchronized(this) { active }
    }

    private val loginLock = Mutex()
    private val coldStart = java.util.concurrent.atomic.AtomicBoolean(true)

    fun claimColdStart() = coldStart.compareAndSet(true, false)

    suspend fun remembered(route: String, account: AccountSession?): RememberedLogin? =
        RememberedLogin.decode(prefs.load(RememberedLogin.key))?.takeIf { it.matches(route, account) }

    suspend fun forget() = loginLock.withLock {
        prefs.saveAll(RememberedLogin.key to null, RememberedLogin.allowed to null)
    }

    suspend fun logout() = loginLock.withLock { replace(null, null) }

    suspend fun signIn(gateway: ReaderGateway, username: String, password: String, remember: Boolean,
        expected: AccountSession? = null): AccountSession = loginLock.withLock {
        val session = gateway.login(username, password)
        if (expected != null) check(isCurrentOwner(expected) && session.uid == expected.uid)
        val saved = if (remember) RememberedLogin(session.uid, session.payload.getString("origin").trimEnd('/'),
            username.trim(), password) else null
        currentCoroutineContext().ensureActive()
        replace(session, saved)
        session
    }

    suspend fun recoverLogin(gateway: ReaderGateway, route: String, owner: AccountSession): AccountSession? =
        loginLock.withLock {
            if (owner.payload.optString("pica_token").isBlank() ||
                owner.payload.optString("origin").trimEnd('/') != route.trimEnd('/') ||
                !isExpired(owner) || prefs.load(RememberedLogin.allowed) != "true") return@withLock null
            val saved = remembered(route, owner) ?: return@withLock null
            // Persist the pause before sending so a process restart cannot loop on bad credentials.
            prefs.save(RememberedLogin.allowed, null)
            if (!isExpired(owner) || gateway.browseOnCooldown()) {
                if (isCurrentOwner(owner)) prefs.save(RememberedLogin.allowed, "true")
                return@withLock null
            }
            val next = gateway.login(saved.username, saved.password)
            check(next.uid == owner.uid && saved.matches(next.payload.getString("origin"), next))
            currentCoroutineContext().ensureActive()
            if (!isCurrentOwner(owner)) return@withLock null
            replace(next, saved)
            next
        }

    private suspend fun replace(value: AccountSession?, remembered: RememberedLogin?) = initialization.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            synchronized(this@SessionVault) {
                prefs.replaceAccount(value?.encode(), remembered)
                verification.value = null
                active = value
                initialized = true
                revision++
                writers.clear()
            }
        }
    }

    class Request(val owner: AccountSession, val payload: JSONObject, val revision: Long, val order: Long)

    @Synchronized fun begin(owner: AccountSession): Request {
        if (active !== owner) throw ApiFailure("superseded", null, null)
        return Request(owner, owner.payload, revision, ++nextRequest)
    }

    @Synchronized fun isCurrent(request: Request) = active === request.owner && revision == request.revision

    @Synchronized fun accept(request: Request, response: JSONObject) {
        if (active !== request.owner) return
        val delta = response.optJSONObject("cookie_changes") ?: return
        val old = request.owner.payload
        val original = old.optJSONObject("cookie_jar") ?: response.optJSONObject("cookie_base") ?: return
        val jar = JSONObject(original.toString())
        val accepted = delta.keys().asSequence().filter { request.order >= (writers[it] ?: 0L) }.toList()
        var changed = false
        for (key in accepted) {
            if (delta.isNull(key)) {
                if (jar.has(key)) { jar.remove(key); changed = true }
            } else if (jar.opt(key)?.toString() != delta.get(key).toString()) {
                jar.put(key, delta.get(key))
                changed = true
            }
        }
        if (changed) {
            val updated = JSONObject(old.toString()).put("cookie_jar", jar).put("cookies", "")
            prefs.writeEntries(AccountSession.key to updated.toString())
            request.owner.payload = updated
            revision++
        }
        accepted.forEach { writers[it] = request.order }
    }

    @Synchronized fun isCurrentOwner(owner: AccountSession) = active === owner
}
