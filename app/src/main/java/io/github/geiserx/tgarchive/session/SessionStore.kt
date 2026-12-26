package io.github.geiserx.tgarchive.session

import android.content.Context
import android.os.SystemClock
import io.github.geiserx.tgarchive.api.*
import io.github.geiserx.tgarchive.api.model.AuthCheck
import io.github.geiserx.tgarchive.api.model.LoginResponse
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie

enum class EndReason { EXPIRED, ENDED, LOCAL_ONLY }

sealed interface Phase {
    data object Restoring : Phase
    data object Connect : Phase
    /** Leaving the archive: it is hidden while the saved login is deleted. */
    data object Leaving : Phase
    class SignIn(
        val server: ServerAddress,
        val prefilledToken: String? = null,
        val reason: EndReason? = null,
        /** The form this phase shows. Phases that share it keep what the form holds. */
        val form: Any = Any(),
    ) : Phase {
        /** The same form, once a late [reason] is known: a link or typing in it stays. */
        internal fun because(reason: EndReason) = SignIn(server, prefilledToken, reason, form)
    }
    data class Ready(val session: Session) : Phase

    /**
     * The session ended, but its saved login could not be deleted from this
     * device. Nothing else shows until a retry ([SessionStore.signOut])
     * deletes it, then the app moves on to [next]. Showing Sign In while the
     * login is still on disk would let a relaunch bring it back.
     */
    class ClearFailed(val next: Phase) : Phase
}

/** How long the logout waits for the deletion of the pictures, which goes on after that. */
private const val DELETION_FIRST_MS = 2_000L

class SessionStore internal constructor(
    private val vault: SessionVault,
    private val scope: CoroutineScope,
    private val demoFactory: suspend () -> ArchiveRepository,
    private val cleanup: suspend (generation: Long, ending: Boolean) -> Unit,
    private val cacheDir: File?,
    private val now: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    /** Deletes a folder with all in it. False when something stayed. */
    private val deleteFolder: (File) -> Boolean = File::deleteRecursively,
) : SessionActions {
    constructor(
        context: Context,
        scope: CoroutineScope,
        demoFactory: suspend () -> ArchiveRepository,
        cleanup: suspend (generation: Long, ending: Boolean) -> Unit,
    ) : this(AndroidSessionVault(context), scope, demoFactory, cleanup, File(context.cacheDir, "archive-http"))

    private enum class WarningSource { ROTATION, VERIFICATION }

    private val changes = Mutex()
    private val signingIn = AtomicBoolean()
    // Only the newest verification of a generation may commit its permissions.
    private val verification = AtomicLong()
    // The 429 cooldown belongs to the server that sent it.
    private val cooldowns = mutableMapOf<String, Job>()
    private val warningLock = Any()
    private var warningSource: WarningSource? = null
    // A rotated cookie that is not on disk yet, while the verification warning hides that.
    private var unsaved: ApiError? = null
    // The download policy the server last confirmed, while a restored session shows a stricter one.
    private var confirmedNoDownload: Boolean? = null
    /** The last deletion of the picture cache failed, so no session may use its folder. */
    private var cacheKept = false
    /** [cacheKept] is not on the device: a later launch would not know. */
    private var markMissing = false
    /** The reader has not closed the notice about [cacheKept]. Another warning can stand over it. */
    private var keptUnread = false
    /** Stands beside the cache from the start of a deletion until it worked, so a later launch knows too. */
    private val cacheMark = cacheDir?.let { File(it.path + ".delete") }
    private var nextGeneration = 0L
    private var selected: ServerAddress? = null
    private var previous: Phase.SignIn? = null
    private var hints = Hints()
    private val current = MutableStateFlow<Phase>(Phase.Restoring)
    val phase = current.asStateFlow()
    private val warning = MutableStateFlow<ApiError?>(null)
    val connectionProblem = warning.asStateFlow()
    private val unchecked = MutableStateFlow(false)
    // Why the last check failed. It outlives the warning, which the reader can close.
    @Volatile private var checkFailure: ApiError? = null

    /**
     * The restored login's role and download policy are still unconfirmed:
     * the last check failed. [retryPendingVerification] tries again, even
     * after the warning was dismissed.
     */
    val verificationPending = unchecked.asStateFlow()
    private val limited = MutableStateFlow(false)
    val rateLimited = limited.asStateFlow()
    val lastServer: String? get() = hints.base
    val lastUsername: String? get() = hints.username
    val canCancel: Boolean get() = previous != null

    private fun setWarning(error: ApiError, source: WarningSource? = null) = synchronized(warningLock) {
        if (source == WarningSource.ROTATION) {
            unsaved = error
            // The login is still unverified: its warning and Retry stay until that ends or the reader closes them.
            if (warningSource == WarningSource.VERIFICATION) return@synchronized
        }
        warningSource = source
        warning.value = error
    }

    /** Drops the warning. The notice about pictures that stayed comes back until the reader closes it. */
    private fun clearWarning() = synchronized(warningLock) {
        unsaved = null
        warningSource = null
        warning.value = ApiError.CacheKept.takeIf { keptUnread }
    }

    private fun clearRotationStorageWarning() = synchronized(warningLock) {
        unsaved = null
        if (warningSource == WarningSource.ROTATION && warning.value == ApiError.Storage) clearWarning()
    }

    /** Closes the warning. The one about an unsaved login that it covered shows next, once, unless it says the same. */
    fun dismissConnectionProblem() = synchronized(warningLock) {
        val covered = unsaved.takeIf { warningSource == WarningSource.VERIFICATION && it != warning.value }
        if (warning.value == ApiError.CacheKept) keptUnread = false
        clearWarning()
        if (covered != null) setWarning(covered, WarningSource.ROTATION)
    }

    private suspend fun client(server: ServerAddress, generation: Long, cookie: Cookie? = null): HttpArchiveApi {
        val left = cacheMark != null && (cacheKept || withContext(Dispatchers.IO) { cacheMark.exists() })
        if (left) dropCache()
        return HttpArchiveApi(server, cacheDir.takeUnless { cacheKept }, ViewerCookieJar(server, cookie, now), elapsed = elapsed) {
            scope.launch { sessionEnded(generation) }
        }
    }

    override suspend fun restore() = changes.withLock {
        if (current.value != Phase.Restoring) return@withLock
        hints = try { vault.hints() } catch (_: ArchiveException) { Hints() }
        val record = try {
            vault.load()
        } catch (error: ArchiveException) {
            // Storage is unavailable, not the record invalid: keep it, and its cache, for the next launch.
            setWarning(error.error)
            current.value = Phase.Connect
            return@withLock
        }
        if (record == null) {
            dropCache()
            current.value = Phase.Connect
            return@withLock
        }
        val server: ServerAddress
        val cookie: Cookie?
        val role: Role
        try {
            server = ServerAddress.parse(record.base)
            cookie = record.cookie(server)
            role = Role.valueOf(record.role)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            current.value = Phase.Connect
            clearUnusable()
            dropCache()
            return@withLock
        }
        selected = server
        if (cookie != null && cookie.expiresAt <= now()) {
            current.value = Phase.SignIn(server, reason = EndReason.EXPIRED)
            clearUnusable()
            dropCache()
            return@withLock
        }
        val generation = ++nextGeneration
        val api = client(server, generation, cookie)
        if (role == Role.ANONYMOUS) api.jar.disable()
        // Do not unlock downloads until the server confirms its current policy.
        val session = Session(generation, api, server.name, record.username, role, true, false)
        publish(session)
        confirmedNoDownload = record.noDownload
        val ticket = verification.incrementAndGet()
        scope.launch { verifyRestored(session, record, api, ticket) }
        Unit
    }

    /**
     * Deletes the HTTP cache, through [api] while a session has it open. It goes
     * at a sign-out, and when no saved login restores: whatever is in it (a
     * crash skipped the sign-out wipe) belongs to nobody. A login that restores
     * keeps its cache, so its photos do not download again on every launch.
     *
     * When something stays, the reader hears it once, and no session uses the
     * folder until a later try works.
     */
    private suspend fun dropCache(api: HttpArchiveApi? = null) {
        if (cacheDir == null || cacheMark == null) return
        val deleted = withContext(Dispatchers.IO) {
            markMissing = try {
                cacheMark.createNewFile()
                false
            } catch (_: IOException) {
                true // Until it works, save() keeps no new login.
            }
            try {
                api?.deleteCache()
            } catch (_: IOException) {
                // The next line tries what is left.
            }
            deleteFolder(cacheDir).also { if (it) cacheMark.delete() }
        }
        val before = cacheKept
        cacheKept = !deleted
        synchronized(warningLock) {
            if (deleted || !before) keptUnread = !deleted
            if (warning.value == null || warning.value == ApiError.CacheKept) clearWarning()
        }
    }

    /**
     * Deletes a saved login that can no longer open (expired or unreadable).
     * A storage failure here must not crash the launch: the phase restore()
     * chose stays, and the warning tells the reader.
     */
    private suspend fun clearUnusable() {
        try {
            vault.clear()
        } catch (error: ArchiveException) {
            setWarning(error.error)
        }
    }

    /** [retryVerification], only while the last check of the restored login failed, and not in a pause the server asked for. */
    suspend fun retryPendingVerification() {
        if (unchecked.value && !checkFailure.pauses(elapsed)) retryVerification()
    }

    /** Retry from the banner. Under the notice about pictures that stayed it only deletes them: it asks the server nothing. */
    suspend fun retryConnectionProblem() {
        if (warning.value != ApiError.CacheKept) return retryVerification()
        changes.withLock { if (cacheKept) dropCache() }
    }

    /** Checks the login again, with a deletion that is due too, without creating a new server session. */
    suspend fun retryVerification() {
        val (session, record, ticket) = changes.withLock {
            if (cacheKept) dropCache()
            val session = ready() ?: return
            if (session.isDemo) return
            val record = try {
                vault.load()
            } catch (error: ArchiveException) {
                // As in restore(): unreadable storage is a warning, and the check stays pending.
                setWarning(error.error, WarningSource.VERIFICATION)
                return
            }
            val stored = record ?: return
            Triple(session, stored, verification.incrementAndGet())
        }
        verifyRestored(session, record, session.repository as HttpArchiveApi, ticket)
    }

    private suspend fun verifyRestored(
        session: Session,
        record: StoredSession,
        api: HttpArchiveApi,
        ticket: Long,
    ) {
        try {
            val check = api.authCheck()
            changes.withLock {
                if (ready()?.generation != session.generation || ticket != verification.get()) return@withLock
                // An unconfigured or proxy-guarded server says nothing about this login: keep it.
                check.available()
                if (check.authRequired && (!check.authenticated || api.jar.cookie == null)) {
                    leave(logout = false)
                } else {
                    if (!check.authRequired) api.jar.disable()
                    val refreshed = session.copy(
                        role = check.roleOr(session.role),
                        username = check.username ?: session.username,
                        noDownload = check.noDownload ?: record.noDownload,
                    )
                    save(refreshed, api)
                    publish(refreshed)
                }
            }
        } catch (error: ArchiveException) {
            changes.withLock {
                if (ready()?.generation == session.generation && ticket == verification.get()) {
                    if (error.error == ApiError.SessionEnded) {
                        leave(logout = false)
                    } else {
                        setWarning(error.error, WarningSource.VERIFICATION)
                        checkFailure = error.error
                        unchecked.value = true
                    }
                }
            }
        }
    }

    suspend fun changeServer() = changes.withLock {
        val form = current.value as? Phase.SignIn ?: return@withLock
        previous = form
        current.value = Phase.Connect
    }

    suspend fun cancelChange() = changes.withLock {
        previous?.let {
            limited.value = cooldowns[it.server.base]?.isActive == true
            current.value = it
        }
        previous = null
    }

    override suspend fun connect(input: String) = changes.withLock {
        val server = ServerAddress.parse(input)
        if (ready() != null) leave(logout = true)
        // The old login is still on disk: nothing new starts until it is deleted.
        if (current.value is Phase.ClearFailed) return@withLock
        val probe = HttpArchiveApi(server)
        // Closing the probe evicts its idle TLS socket, which writes a close_notify record.
        // connect() runs on the main thread, and Android refuses network writes there.
        val check = try { probe.authCheck() } finally {
            withContext(NonCancellable + Dispatchers.IO) { probe.close() }
        }
        check.available()
        val updated = hints.at(server.base)
        vault.remember(updated)
        hints = updated
        limited.value = cooldowns[server.base]?.isActive == true
        if (check.authRequired) {
            selected = server
            previous = null
            current.value = Phase.SignIn(server, ShareLink.fragment(input))
        } else {
            val generation = ++nextGeneration
            val api = client(server, generation)
            api.jar.disable()
            val session = Session(generation, api, server.name, null, Role.ANONYMOUS, check.noDownload ?: false, false)
            try {
                // Record and Ready commit together; until then Cancel still returns to the old form.
                withContext(NonCancellable) {
                    save(session, api, server)
                    selected = server
                    previous = null
                    publish(session)
                }
            } finally {
                if (ready()?.generation != generation) dispose(api)
            }
        }
    }

    override suspend fun signIn(username: String, password: String) {
        if (username.isBlank() || password.isEmpty()) throw ArchiveException(ApiError.InvalidRequest)
        submit(username.trim()) { api, _ -> api.login(username.trim(), password) }
    }

    override suspend fun signInWithToken(token: String) {
        submit(null) { api, server -> api.tokenLogin(ShareLink.token(token, server)) }
    }

    private suspend fun submit(
        username: String?,
        login: suspend (HttpArchiveApi, ServerAddress) -> LoginResponse,
    ) {
        if (!signingIn.compareAndSet(false, true)) return
        try {
            changes.withLock {
                val server = (current.value as? Phase.SignIn)?.server ?: return@withLock
                if (cooldowns[server.base]?.isActive == true) throw ArchiveException(ApiError.RateLimited)
                val generation = ++nextGeneration
                val api = client(server, generation)
                val rejected = if (username == null) ApiError.InvalidLink else ApiError.WrongCredentials
                try {
                    val result = login(api, server)
                    if (api.jar.requiresHttps) throw ArchiveException(ApiError.HttpsRequired)
                    if (result.success == false || (username == null && api.jar.cookie == null)) {
                        throw ArchiveException(rejected)
                    }
                    val hadCookie = api.jar.cookie != null
                    val check = api.authCheck()
                    check.available()
                    if (check.authRequired && (!hadCookie || !check.authenticated || api.jar.cookie == null)) {
                        throw ArchiveException(rejected)
                    }
                    if (!check.authRequired) {
                        if (username == null) throw ArchiveException(rejected)
                        api.jar.disable()
                    }
                    val role = check.roleOr(parseRole(result.role ?: if (username == null) "token" else "viewer"))
                    val name = check.username ?: result.username ?: username
                    val session = Session(generation, api, server.name, name, role,
                        check.noDownload ?: result.noDownload ?: false, false)
                    if (username != null) {
                        val updated = hints.at(server.base, username)
                        vault.remember(updated)
                        hints = updated
                    }
                    withContext(NonCancellable) {
                        save(session, api)
                        publish(session)
                    }
                } catch (error: ArchiveException) {
                    // Too many requests during a sign-in counts for the sign-in, whichever one hit the limit.
                    val tooMany = error.error == ApiError.RateLimited || error.error is ApiError.TooManyRequests
                    if (tooMany) {
                        val base = server.base
                        limited.value = true
                        cooldowns.remove(base)?.cancel()
                        lateinit var job: Job
                        job = scope.launch {
                            delay(60_000)
                            changes.withLock {
                                if (cooldowns[base] === job) cooldowns.remove(base)
                                if ((current.value as? Phase.SignIn)?.server?.base == base) {
                                    limited.value = false
                                }
                            }
                        }
                        cooldowns[base] = job
                        throw ArchiveException(ApiError.RateLimited)
                    }
                    throw error
                } finally {
                    if (ready()?.generation != generation) withContext(NonCancellable) {
                        api.stop()
                        if (api.jar.cookie != null) release(api)
                        dispose(api)
                    }
                }
            }
        } finally {
            signingIn.set(false)
        }
    }

    private fun AuthCheck.available() {
        if (setupRequired == true) throw ArchiveException(ApiError.SetupRequired)
        if (proxyAuth == true) throw ArchiveException(ApiError.ProxyAuth)
    }

    private fun parseRole(value: String) = when (value) {
        "master" -> Role.MASTER
        "token" -> Role.TOKEN
        else -> Role.VIEWER
    }

    private fun AuthCheck.roleOr(fallback: Role) =
        if (!authRequired) Role.ANONYMOUS else role?.let { parseRole(it) } ?: fallback

    private suspend fun save(session: Session, api: HttpArchiveApi, server: ServerAddress = checkNotNull(selected)) {
        val cookie = api.jar.cookie
        if (session.role != Role.ANONYMOUS && cookie == null) throw ArchiveException(ApiError.SessionEnded)
        // A later launch would restore this login and open the folder that still has the old pictures.
        if (cacheKept && markMissing) throw ArchiveException(ApiError.Storage)
        vault.save(StoredSession(server.base, session.username, session.role.name,
            session.noDownload, cookie?.value, cookie?.expiresAt, cookie?.secure == true, cookie?.path ?: "/"))
    }

    private fun publish(session: Session) {
        (session.repository as? HttpArchiveApi)?.let { api ->
            api.noDownload = session.noDownload
            api.active = true
            api.jar.onChange = {
                scope.launch {
                    changes.withLock {
                        val latest = ready()
                        if (latest?.generation != session.generation) return@withLock
                        if (api.jar.cookie == null) {
                            leave(logout = false)
                        } else {
                            try {
                                save(latest.copy(noDownload = confirmedNoDownload ?: latest.noDownload), api)
                                // Persistence recovered: drop only the warning a failed rotation set.
                                clearRotationStorageWarning()
                            } catch (error: ArchiveException) {
                                setWarning(error.error, WarningSource.ROTATION)
                            }
                        }
                    }
                }
            }
        }
        // A session can open right after the one whose pictures stayed: the reader still has to see that.
        clearWarning()
        unchecked.value = false
        confirmedNoDownload = null
        current.value = Phase.Ready(session)
    }

    private fun ready() = (current.value as? Phase.Ready)?.session

    override suspend fun startDemo() = changes.withLock {
        // Build the demo first: if it fails, the current form and server stay as they were.
        val demo = demoFactory()
        if (ready() != null) leave(logout = true)
        if (current.value is Phase.ClearFailed) return@withLock
        previous = null
        selected = null
        publish(Session(++nextGeneration, demo, null, null, Role.ANONYMOUS, false, true))
    }

    /** Sign Out, Disconnect or Exit Demo; from [Phase.ClearFailed], the retry of the deletion. */
    override suspend fun signOut() = changes.withLock {
        when (val phase = current.value) {
            // A rotation must not cancel between a deletion that worked and the move on.
            is Phase.ClearFailed -> withContext(NonCancellable) { if (clearRecord()) current.value = phase.next }
            else -> leave(logout = true)
        }
    }

    /** Deletes the saved login. False when it is still on disk. */
    private suspend fun clearRecord(): Boolean = try {
        vault.clear()
        true
    } catch (_: ArchiveException) {
        false
    }

    override suspend fun sessionEnded(generation: Long) = changes.withLock {
        if (ready()?.generation == generation) leave(logout = false)
    }

    private suspend fun leave(logout: Boolean) {
        val session = ready() ?: return
        val api = session.repository as? HttpArchiveApi
        val server = selected?.takeIf { session.role != Role.ANONYMOUS && !session.isDemo }
        clearWarning()
        unchecked.value = false
        api?.stop()
        val next = if (server == null) Phase.Connect
            else Phase.SignIn(server, reason = if (logout) null else EndReason.ENDED)
        withContext(NonCancellable) {
            // The archive goes at once, but no form shows yet: delete the saved login
            // first. If that fails, the reader sees it and can retry, instead of a
            // Sign In form that a relaunch would skip by restoring the login.
            current.value = Phase.Leaving
            current.value = if (clearRecord()) next else Phase.ClearFailed(next)
            val release = async {
                // The pictures go first: the server can take the whole five seconds, and the app can be
                // killed meanwhile. The logout goes out also when they could not be deleted, or take too long.
                if (api != null) {
                    val deletion = launch { dropCache(api) }
                    withTimeoutOrNull(DELETION_FIRST_MS) { deletion.join() }
                }
                !logout || server == null || api == null || release(api)
            }
            try {
                cleanup(session.generation, true)
            } finally {
                if (!release.await() && next is Phase.SignIn) {
                    val local = next.because(EndReason.LOCAL_ONLY)
                    current.value = if (current.value is Phase.ClearFailed) Phase.ClearFailed(local) else local
                }
                if (api != null) dispose(api)
            }
        }
    }

    private suspend fun release(api: HttpArchiveApi): Boolean = try {
        withTimeoutOrNull(5_000) { api.logout(); true } ?: false
    } catch (_: ArchiveException) {
        false
    }

    private suspend fun dispose(api: HttpArchiveApi) = withContext(NonCancellable) {
        val closed = withContext(Dispatchers.IO) {
            try {
                api.close()
                true
            } catch (_: IOException) {
                false
            }
        }
        if (!closed) dropCache()
    }

    override suspend fun clearCache() = changes.withLock {
        val session = ready() ?: return@withLock
        cleanup(session.generation, false)
        withContext(Dispatchers.IO) {
            try {
                (session.repository as? HttpArchiveApi)?.clearCache()
            } catch (_: IOException) {
                throw ArchiveException(ApiError.Storage)
            }
        }
        // The session runs without the folder while an older deletion is still due.
        if (cacheKept) dropCache()
        if (cacheKept) throw ArchiveException(ApiError.CacheKept)
    }
}
