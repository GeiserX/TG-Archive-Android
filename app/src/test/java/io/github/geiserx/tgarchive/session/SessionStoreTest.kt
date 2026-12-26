package io.github.geiserx.tgarchive.session

import io.github.geiserx.tgarchive.api.*
import io.github.geiserx.tgarchive.feature.signin.SignInViewModel
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import okhttp3.Request
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SessionStoreTest {
    private val server = MockWebServer().apply { start() }
    private val base = server.url("/archive").toString()
    private val vault = MemoryVault()
    private val wipes = mutableListOf<Pair<Long, Boolean>>()
    private val signedOut = """{"auth_required":true,"authenticated":false}"""
    private val signedIn = """{"auth_required":true,"authenticated":true,"role":"viewer","no_download":false}"""
    private val open = """{"auth_required":false,"authenticated":false}"""

    @get:Rule val folder = TemporaryFolder()

    @After fun close() = server.close()

    private var elapsed = 5_000L

    private fun store(
        scope: CoroutineScope, cacheDir: File? = null, deleteFolder: (File) -> Boolean = File::deleteRecursively,
    ) = SessionStore(vault, scope,
        { error("Unexpected demo") }, { generation, ending -> wipes += generation to ending }, cacheDir, elapsed = { elapsed },
        deleteFolder = deleteFolder)

    /** An HTTP cache directory holding one file of a previous launch. */
    private fun cacheWithEntry(): Pair<File, File> {
        val cache = folder.newFolder("archive-http")
        val entry = File(cache, "previous/entry").apply { parentFile!!.mkdirs(); writeText("photo") }
        return cache to entry
    }

    private fun reply(body: String, code: Int = 200, cookie: Boolean = false) {
        val headers = if (cookie) headersOf("Set-Cookie", "viewer_auth=fixture; HttpOnly; Path=/") else headersOf()
        server.enqueue(MockResponse(code, headers, body))
    }

    private fun next() = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
    private fun SessionStore.ready() = (phase.value as Phase.Ready).session
    private fun SessionStore.form() = phase.value as Phase.SignIn

    private suspend fun fails(expected: ApiError, action: suspend () -> Unit) {
        try {
            action()
            fail("Expected $expected")
        } catch (e: ArchiveException) {
            assertEquals(expected, e.error)
        }
    }

    @Test fun probeSignInVerifyClearAndSignOut() = runBlocking {
        val store = store(this)
        store.restore()
        assertEquals(Phase.Connect, store.phase.value)
        reply(signedOut)
        store.connect("$base/#x=1&token=A%2Bb+c")
        assertNull(next().headers["Cookie"])
        assertEquals("A%2Bb+c", store.form().prefilledToken)
        store.changeServer()
        assertTrue(store.canCancel)
        store.cancelChange()
        reply("""{"success":true,"role":"master","no_download":true}""", cookie = true)
        reply(signedIn)
        store.signIn(" reader ", " p ")
        assertEquals("""{"username":"reader","password":" p "}""", next().body?.utf8())
        assertEquals("viewer_auth=fixture", next().headers["Cookie"])
        val session = store.ready()
        assertEquals(Role.VIEWER, session.role)
        assertFalse(session.noDownload)
        assertEquals("fixture", vault.saved?.value)
        assertEquals("reader", store.lastUsername)
        store.clearCache()
        assertNotNull(vault.saved)
        reply("""{"success":true}""")
        store.signOut()
        val logout = next()
        assertEquals("/archive/api/logout", logout.target)
        assertEquals("viewer_auth=fixture", logout.headers["Cookie"])
        assertNull(vault.saved)
        assertNull(store.form().reason)
        assertNull(store.form().prefilledToken)
        assertEquals(listOf(session.generation to false, session.generation to true), wipes)
    }

    @Test fun refusesWrongDestinationAndReleasesRejectedCandidate() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        fails(ApiError.DifferentServer) { store.signInWithToken("https://other.example/#token=demo") }
        assertEquals(1, server.requestCount)
        reply("""{"success":true}""", cookie = true)
        reply(signedOut)
        reply("""{"success":true}""")
        fails(ApiError.InvalidLink) { store.signInWithToken("$base/#token=A+b%2F") }
        next()
        assertEquals("""{"token":"A+b%2F"}""", next().body?.utf8())
        next()
        assertEquals("/archive/api/logout", next().target)
        assertNull(vault.saved)
        reply("""{"success":true}""")
        fails(ApiError.InvalidLink) { store.signInWithToken("demo") }
        reply("""{"success":false}""")
        fails(ApiError.WrongCredentials) { store.signIn("reader", "p") }
    }

    @Test fun setupAndProxyTakePrecedenceAndAnonymousNeverSendsACookie() = runBlocking {
        val store = store(this)
        reply("""{"auth_required":false,"authenticated":true,"setup_required":1,"proxy_auth":1}""")
        fails(ApiError.SetupRequired) { store.connect(base) }
        reply("""{"auth_required":false,"authenticated":true,"proxy_auth":true}""")
        fails(ApiError.ProxyAuth) { store.connect(base) }
        reply(open, cookie = true)
        store.connect(base)
        assertEquals(Role.ANONYMOUS, store.ready().role)
        assertNull(vault.saved?.value)
        reply("{}", cookie = true)
        reply("{}")
        repeat(2) { store.ready().repository.stats() }
        repeat(3) { next() }
        repeat(2) { assertNull(next().headers["Cookie"]) }
        store.signOut()
        assertEquals(Phase.Connect, store.phase.value)
        assertEquals(5, server.requestCount)
        reply(signedOut)
        store.connect(base)
        reply("""{"success":true}""")
        reply(open)
        store.signIn("reader", "p")
        assertEquals(Role.ANONYMOUS, store.ready().role)
    }

    @Test fun concurrentSignInAndStaleRevocationsAreIgnored() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        next()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { store.signInWithToken("demo") }
        next()
        store.signIn("reader", "p")
        reply("""{"success":true}""", cookie = true)
        reply("""{"auth_required":true,"authenticated":true,"role":"token","no_download":true}""")
        first.join()
        assertEquals(3, server.requestCount)
        val old = store.ready()
        assertTrue(old.noDownload)
        assertEquals(Role.TOKEN, old.role)
        reply("", 401)
        try {
            old.repository.stats()
        } catch (_: ArchiveException) {
            // The 401 callback can win the race with response delivery.
        } catch (_: CancellationException) {
            // The old generation was already cancelled.
        }
        withTimeout(3000) { store.phase.first { it is Phase.SignIn } }
        assertEquals(EndReason.ENDED, store.form().reason)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        repeat(3) { store.sessionEnded(old.generation) }
        assertNotEquals(old.generation, store.ready().generation)
        assertEquals(listOf(old.generation to true), wipes)
        assertEquals(6, server.requestCount)
    }

    @Test fun restoreRefreshesRestrictionsAndPreservesLoginOnOutage() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply(signedIn)
        store.restore()
        assertTrue(store.ready().noDownload)
        withTimeout(3000) { store.phase.first { it is Phase.Ready && !it.session.noDownload } }
        assertEquals("viewer_auth=fixture", next().headers["Cookie"])
        assertFalse(checkNotNull(vault.saved).noDownload)
        val restored = store(this)
        reply("", 503)
        restored.restore()
        withTimeout(3000) { restored.connectionProblem.first { it != null } }
        assertEquals(ApiError.DatabaseUnavailable, restored.connectionProblem.value)
        assertNotNull(vault.saved)
        reply(signedIn)
        restored.retryVerification()
        assertFalse(restored.ready().noDownload)
        assertNull(restored.connectionProblem.value)
        reply("", 503)
        restored.signOut()
        assertEquals(EndReason.LOCAL_ONLY, restored.form().reason)
        assertNull(vault.saved)
    }

    @Test fun aRestoredLoginKeepsItsMediaCache() = runBlocking {
        val (cache, entry) = cacheWithEntry()
        vault.saved = record()
        val store = store(this, cache)
        reply(signedIn)
        store.restore()
        withTimeout(3000) { store.phase.first { it is Phase.Ready && !it.session.noDownload } }
        assertTrue(entry.exists())
    }

    @Test fun aLaunchWithNoLoginToRestoreDropsTheCache() = runBlocking {
        val (cache, entry) = cacheWithEntry()
        store(this, cache).restore()
        assertFalse(entry.exists())
        val (expiredCache, expiredEntry) = folder.newFolder("expired").let { dir ->
            dir to File(dir, "entry").apply { writeText("photo") }
        }
        vault.saved = record(expiry = 1)
        store(this, expiredCache).restore()
        assertFalse(expiredEntry.exists())
        assertEquals(0, server.requestCount)
    }

    @Test fun aFailedCheckStaysRetryableAfterTheWarningIsDismissed() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply("", 503)
        store.restore()
        withTimeout(3000) { store.verificationPending.first { it } }
        assertEquals(ApiError.DatabaseUnavailable, store.connectionProblem.value)
        store.dismissConnectionProblem()
        reply(signedIn)
        store.retryPendingVerification()
        assertFalse(store.verificationPending.value)
        assertFalse(store.ready().noDownload)
        assertEquals(2, server.requestCount)
        // Nothing is pending any more: no request.
        store.retryPendingVerification()
        assertEquals(2, server.requestCount)
    }

    @Test fun comingBackAsksAgainOnlyAfterThePauseTheServerAskedFor() = runBlocking {
        vault.saved = record()
        val store = store(this)
        server.enqueue(MockResponse(429, headersOf("Retry-After", "120"), ""))
        store.restore()
        withTimeout(3000) { store.verificationPending.first { it } }
        assertEquals(ApiError.TooManyRequests(until = 125_000), store.connectionProblem.value)
        reply(signedIn)
        elapsed = 124_999
        store.retryPendingVerification()
        // Closing the banner does not end the pause.
        store.dismissConnectionProblem()
        store.retryPendingVerification()
        assertEquals(1, server.requestCount)
        assertTrue(store.verificationPending.value)
        elapsed = 125_000
        store.retryPendingVerification()
        assertEquals(2, server.requestCount)
        assertFalse(store.verificationPending.value)
    }

    @Test fun anUnreadableLoginOnRetryWarnsAndStaysPending() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply("", 503)
        store.restore()
        withTimeout(3000) { store.verificationPending.first { it } }
        store.dismissConnectionProblem()
        vault.failLoad = true
        store.retryPendingVerification()
        assertEquals(ApiError.Storage, store.connectionProblem.value)
        assertTrue(store.verificationPending.value)
        assertEquals(1, server.requestCount)
        // Once storage reads again, the next foreground retry finishes the check.
        vault.failLoad = false
        reply(signedIn)
        store.retryPendingVerification()
        assertFalse(store.verificationPending.value)
        assertEquals(2, server.requestCount)
    }

    @Test fun expiredAndCorruptRecordsNeverSendRequests() = runBlocking {
        vault.saved = record(expiry = 1)
        val expired = store(this)
        expired.restore()
        assertEquals(EndReason.EXPIRED, expired.form().reason)
        assertNull(vault.saved)
        vault.saved = record(address = "bad url")
        val corrupt = store(this)
        corrupt.restore()
        assertEquals(Phase.Connect, corrupt.phase.value)
        assertNull(vault.saved)
        assertEquals(0, server.requestCount)
    }

    @Test fun undeletableRecordsWarnInsteadOfFailingTheLaunch() = runBlocking {
        vault.failClear = true
        vault.saved = record(expiry = 1)
        val expired = store(this)
        expired.restore()
        assertEquals(EndReason.EXPIRED, expired.form().reason)
        assertEquals(ApiError.Storage, expired.connectionProblem.value)
        vault.saved = record(address = "bad url")
        val corrupt = store(this)
        corrupt.restore()
        assertEquals(Phase.Connect, corrupt.phase.value)
        assertEquals(ApiError.Storage, corrupt.connectionProblem.value)
        vault.failClear = false
    }

    @Test fun bothMethodsShareOneCooldownWithoutRetry() = runBlocking {
        // Real HTTP and client disposal suspend on IO. Only advance the cooldown clock explicitly.
        val clock = TestCoroutineScheduler()
        val store = store(this + UnconfinedTestDispatcher(clock))
        reply(signedOut)
        store.connect(base)
        reply("", 429)
        fails(ApiError.RateLimited) { store.signIn("reader", "p") }
        reply("", 401) // Only the manual attempt after the cooldown should reach the server.
        clock.advanceTimeBy(59_999)
        assertTrue(store.rateLimited.value)
        fails(ApiError.RateLimited) { store.signInWithToken("demo") }
        clock.advanceTimeBy(1)
        clock.runCurrent()
        assertFalse(store.rateLimited.value)
        assertEquals(2, server.requestCount)
        fails(ApiError.InvalidLink) { store.signInWithToken("demo") }
        assertEquals(3, server.requestCount)
    }

    @Test fun logoutHidesPrivateStateImmediatelyAndHasAFiveSecondBudget() = runTest {
        val store = store(backgroundScope)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        repeat(3) { next() }
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val leaving = launch { store.signOut() }
        runCurrent()
        assertEquals("/archive/api/logout", next().target)
        assertNull(vault.saved)
        assertNull(store.form().reason)
        advanceTimeBy(4_999)
        assertFalse(leaving.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        // The 5 s budget itself ends the logout, before any unbounded wait.
        assertEquals(EndReason.LOCAL_ONLY, store.form().reason)
        leaving.join()
        assertEquals(EndReason.LOCAL_ONLY, store.form().reason)
        assertEquals(4, server.requestCount)
    }

    @Test fun aSignOutDeletesTheCachedPicturesBeforeTheServerAnswers() = runBlocking {
        val cache = folder.newFolder("archive-http")
        fun pictures() = cache.walk().filter { it.isFile && !it.name.startsWith("journal") }.toList()
        val store = store(this, cache)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        val api = store.ready().repository as HttpArchiveApi
        val url = (api.source(MediaRequest.Original("a", "7")) as MediaSource.Remote).url
        server.enqueue(MockResponse(200, headersOf("ETag", "\"one\""), "photo"))
        withContext(Dispatchers.IO) {
            api.client.newCall(Request.Builder().url(url).build()).execute().use { assertEquals("photo", it.body.string()) }
        }
        assertFalse(pictures().isEmpty())
        server.enqueue(MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).body("""{"success":true}""").build())
        val leaving = launch { store.signOut() }
        withTimeout(2_000) { while (pictures().isNotEmpty()) delay(20) }
        assertTrue(leaving.isActive)
        leaving.join()
        // The deleted cache does not stop the logout itself.
        assertNull(store.form().reason)
        assertTrue(pictures().isEmpty())
    }

    private suspend fun SessionStore.signInAsReader(): HttpArchiveApi {
        reply("{}", cookie = true)
        reply(signedIn)
        signIn("reader", "p")
        return ready().repository as HttpArchiveApi
    }

    @Test fun theLogoutWaitsUntilThePicturesAreDeleted() = runBlocking {
        val deleting = CompletableDeferred<Unit>()
        val allowed = CountDownLatch(1)
        val store = store(this, folder.newFolder("archive-http")) {
            deleting.complete(Unit)
            allowed.await(10, TimeUnit.SECONDS) && it.deleteRecursively()
        }
        reply(signedOut)
        store.connect(base)
        val api = store.signInAsReader()
        repeat(3) { next() }
        reply("""{"success":true}""")
        val leaving = launch { store.signOut() }
        try {
            withTimeout(5_000) { deleting.await() }
            // The reader already sees the form, and nothing went to the server.
            assertNull(store.form().reason)
            delay(300)
            assertEquals(3, server.requestCount)
            assertNotNull("the logout still needs it", api.jar.cookie)
        } finally {
            allowed.countDown()
        }
        leaving.join()
        val logout = next()
        assertEquals("/archive/api/logout", logout.target)
        assertEquals("viewer_auth=fixture", logout.headers["Cookie"])
        assertNull(store.form().reason)
        assertNull(store.connectionProblem.value)
    }

    @Test fun picturesThatStayAreSaidAndTheirFolderIsNotUsedUntilTheyAreGone() = runBlocking {
        var works = false
        val cache = folder.newFolder("archive-http")
        val store = store(this, cache) { works && it.deleteRecursively() }
        reply(signedOut)
        store.connect(base)
        assertNotNull(store.signInAsReader().client.cache)
        repeat(3) { next() }
        reply("""{"success":true}""")
        store.signOut()
        assertEquals("the logout goes out all the same", "/archive/api/logout", next().target)
        assertNull(store.form().reason)
        assertEquals(ApiError.CacheKept, store.connectionProblem.value)

        assertNull(store.signInAsReader().client.cache)
        assertEquals("a new session does not hide it", ApiError.CacheKept, store.connectionProblem.value)
        fails(ApiError.CacheKept) { store.clearCache() }
        store.dismissConnectionProblem()
        reply("""{"success":true}""")
        store.signOut()
        assertNull("once is enough", store.connectionProblem.value)

        works = true
        assertNotNull(store.signInAsReader().client.cache)
        assertNull(store.connectionProblem.value)
    }

    @Test fun aDeletionThatHangsHoldsTheLogoutForTwoSecondsOnly() = runBlocking {
        val allowed = CountDownLatch(1)
        val store = store(this, folder.newFolder("archive-http")) { allowed.await(20, TimeUnit.SECONDS) && it.deleteRecursively() }
        reply(signedOut)
        store.connect(base)
        store.signInAsReader()
        repeat(3) { next() }
        reply("""{"success":true}""")
        val leaving = launch { store.signOut() }
        try {
            val logout = withContext(Dispatchers.IO) { server.takeRequest(10, TimeUnit.SECONDS) }
            assertEquals("/archive/api/logout", logout?.target)
            assertEquals("viewer_auth=fixture", logout?.headers?.get("Cookie"))
            assertTrue("no new login while the deletion runs", leaving.isActive)
        } finally {
            allowed.countDown()
        }
        leaving.join()
        assertNull(store.form().reason)
        assertNull(store.connectionProblem.value)
    }

    @Test fun noLoginIsKeptWhileTheDeviceCannotNoteThatPicturesStayed() = runBlocking {
        val parent = folder.newFolder("cache")
        val cache = File(parent, "archive-http").apply { mkdirs() }
        val store = store(this, cache) { false }
        reply(signedOut)
        store.connect(base)
        store.signInAsReader()
        repeat(3) { next() }
        assertTrue(parent.setWritable(false))
        try {
            assertFalse("needs a user who cannot write everywhere", parent.canWrite())
            reply("""{"success":true}""")
            store.signOut()
            assertEquals("/archive/api/logout", next().target)
            assertEquals(ApiError.CacheKept, store.connectionProblem.value)
            reply("{}", cookie = true)
            reply(signedIn)
            reply("""{"success":true}""")
            fails(ApiError.Storage) { store.signIn("reader", "p") }
            assertNull("a restart finds no login", vault.saved)
            repeat(2) { next() }
            assertEquals("the refused login ends", "/archive/api/logout", next().target)
        } finally {
            parent.setWritable(true)
        }
        assertNull(store.signInAsReader().client.cache)
        assertNotNull(vault.saved)
        assertTrue(File(cache.path + ".delete").exists())
    }

    @Test fun theRetryOfTheNoticeAboutPicturesThatStayedOnlyDeletesThem() = runBlocking {
        var works = false
        val (cache, entry) = cacheWithEntry()
        File(cache.path + ".delete").writeText("")
        vault.saved = record()
        reply("busy", 503)
        val store = store(this, cache) { works && it.deleteRecursively() }
        store.restore()
        withTimeout(3_000) { store.connectionProblem.first { it == ApiError.DatabaseUnavailable } }
        reply("busy", 503)
        store.retryConnectionProblem()
        assertEquals("under another warning it checks the login", 2, server.requestCount)
        store.dismissConnectionProblem()
        assertEquals(ApiError.CacheKept, store.connectionProblem.value)

        works = true
        reply("busy", 503)
        store.retryConnectionProblem()
        assertNull("the pictures are gone, and nothing else is wrong", store.connectionProblem.value)
        assertFalse(entry.exists())
        assertEquals("it asked the server nothing", 2, server.requestCount)
    }

    @Test fun theNoticeAboutPicturesThatStayedOutlivesAFailedLoginCheck() = runBlocking {
        var works = false
        val (cache, entry) = cacheWithEntry()
        File(cache.path + ".delete").writeText("")
        vault.saved = record()
        reply("busy", 503)
        val store = store(this, cache) { works && it.deleteRecursively() }
        store.restore()
        withTimeout(3_000) { store.connectionProblem.first { it == ApiError.DatabaseUnavailable } }
        store.dismissConnectionProblem()
        assertEquals(ApiError.CacheKept, store.connectionProblem.value)

        reply("busy", 503)
        store.retryVerification()
        assertEquals(ApiError.DatabaseUnavailable, store.connectionProblem.value)
        reply(signedIn)
        store.retryVerification()
        assertEquals("a check that works does not hide it", ApiError.CacheKept, store.connectionProblem.value)

        works = true
        reply(signedIn)
        store.retryVerification()
        assertNull("Retry deletes them", store.connectionProblem.value)
        assertFalse(entry.exists())
    }

    @Test fun aLaterLaunchFinishesTheDeletionBeforeItUsesTheFolder() = runBlocking {
        val (cache, entry) = cacheWithEntry()
        val mark = File(cache.path + ".delete").apply { writeText("") }
        vault.saved = record()
        reply(signedIn)
        val failing = store(this, cache) { false }
        failing.restore()
        assertNull((failing.ready().repository as HttpArchiveApi).client.cache)
        assertEquals(ApiError.CacheKept, failing.connectionProblem.value)
        assertTrue(entry.exists() && mark.exists())

        reply(signedIn)
        val store = store(this, cache)
        store.restore()
        assertNotNull((store.ready().repository as HttpArchiveApi).client.cache)
        assertNull(store.connectionProblem.value)
        assertFalse(entry.exists() || mark.exists())
    }

    @Test fun aReplacementWaitsForTheOldGenerationsCleanup() = runBlocking {
        val cleanupStarted = CompletableDeferred<Unit>()
        val allowCleanup = CompletableDeferred<Unit>()
        val store = SessionStore(vault, this, { error("Unexpected demo") }, { _, _ ->
            cleanupStarted.complete(Unit)
            allowCleanup.await()
        }, null)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        val old = store.ready()
        val ending = launch { store.sessionEnded(old.generation) }
        cleanupStarted.await()
        reply("{}", cookie = true)
        reply(signedIn)
        val replacement = launch(start = CoroutineStart.UNDISPATCHED) { store.signIn("reader", "p") }
        assertEquals(3, server.requestCount)
        assertFalse(replacement.isCompleted)
        allowCleanup.complete(Unit)
        joinAll(ending, replacement)
        assertEquals(5, server.requestCount)
        assertNotEquals(old.generation, store.ready().generation)
    }

    @Test fun restoreRevocationClearsOnceWithoutPostingLogout() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply(signedOut)
        store.restore()
        withTimeout(3000) { store.phase.first { it is Phase.SignIn } }
        assertEquals(EndReason.ENDED, store.form().reason)
        assertNull(vault.saved)
        assertEquals(1, server.requestCount)
        assertEquals("GET", next().method)
        assertEquals(1, wipes.size)
    }

    @Test fun secureCookieCannotBeCommittedOnPlainHttp() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        server.enqueue(MockResponse(200, headersOf("Set-Cookie", "viewer_auth=fixture; Secure; Path=/"), "{}"))
        fails(ApiError.HttpsRequired) { store.signIn("reader", "p") }
        assertNull(vault.saved)
        assertEquals(2, server.requestCount)
    }

    /** A reply that rotates the login cookie to [value]. */
    private fun rotate(value: String) =
        server.enqueue(MockResponse(200, headersOf("Set-Cookie", "viewer_auth=$value; HttpOnly; Path=/"), "{}"))

    /** Runs [clock]'s ready tasks until [done] holds; real network replies resume on that clock. */
    private suspend fun pump(clock: TestCoroutineScheduler, millis: Long = 3000, done: () -> Boolean) =
        withTimeoutOrNull(millis) { while (!done()) { clock.runCurrent(); delay(10) } }

    @Test fun aRestoreCheckThatStartsLateCannotOverrideANewerRetry() = runBlocking {
        vault.saved = record()
        val clock = TestCoroutineScheduler()
        val background = Job(coroutineContext.job)
        // The restore-time check is queued but has not started when the retry runs.
        val store = store(this + background + StandardTestDispatcher(clock))
        store.restore()
        assertEquals(0, server.requestCount)
        reply("""{"auth_required":true,"authenticated":true,"role":"viewer","no_download":true}""")
        store.retryVerification()
        assertTrue(store.ready().noDownload)
        // The older restore check now runs and answers with the outdated, looser policy.
        reply(signedIn)
        // Wait until that check has finished, not just until its request went out.
        pump(clock) { server.requestCount == 2 && background.children.none { it.isActive } }
        assertEquals(2, server.requestCount)
        assertTrue(background.children.none { it.isActive })
        assertTrue(store.ready().noDownload)
        assertTrue(checkNotNull(vault.saved).noDownload)
        background.complete()
        Unit
    }

    @Test fun aLogoutThatFailsLateKeepsWhatTheFormHolds() = runBlocking {
        val model = SignInViewModel()
        lateinit var store: SessionStore
        // The form shows while the logout still runs, and a link from another app lands in it.
        store = SessionStore(vault, this, { error("Unexpected demo") }, { _, _ ->
            if (store.form().reason == null) {
                model.bind(store.form(), "reader")
                model.open("$base/#token=x")
            }
        }, null)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        reply("", 503)
        store.signOut()
        assertEquals(EndReason.LOCAL_ONLY, store.form().reason)
        model.bind(store.form(), "reader")
        assertTrue(model.share)
        assertEquals("$base/#token=x", model.token.text)
        // Another sign-out is another form.
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        store.sessionEnded(store.ready().generation)
        assertEquals(EndReason.ENDED, store.form().reason)
        model.bind(store.form(), "reader")
        assertFalse(model.share)
        assertEquals("", model.token.text)
    }

    @Test fun onlyASignInStartsTheSignInCooldown() = runBlocking {
        // Its own scope: the cooldown's minute must not hold the test.
        val background = Job(coroutineContext.job)
        val store = store(this + background)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        reply("", 429)
        fails(ApiError.TooManyRequests()) { store.ready().repository.stats() }
        store.sessionEnded(store.ready().generation)
        assertFalse(store.rateLimited.value)
        // The check right after a login belongs to the sign-in, so both ways to sign in wait.
        reply("{}", cookie = true)
        reply("", 429)
        reply("{}") // The logout of the refused login.
        fails(ApiError.RateLimited) { store.signIn("reader", "p") }
        assertTrue(store.rateLimited.value)
        background.cancel()
    }

    @Test fun eachServerKeepsItsOwnCooldown() = runBlocking {
        val other = MockWebServer().apply { start() }
        try {
            val clock = TestCoroutineScheduler()
            val store = store(this + UnconfinedTestDispatcher(clock))
            reply(signedOut)
            store.connect(base)
            reply("", 429)
            fails(ApiError.RateLimited) { store.signIn("reader", "p") }
            // A second server that also answers 429 must not replace the first one's cooldown.
            other.enqueue(MockResponse(200, headersOf(), signedOut))
            store.connect(other.url("/archive").toString())
            assertFalse(store.rateLimited.value)
            other.enqueue(MockResponse(429, headersOf(), ""))
            fails(ApiError.RateLimited) { store.signIn("reader", "p") }
            reply(signedOut)
            store.connect(base)
            assertTrue(store.rateLimited.value)
            reply("", 401) // Only the attempt after the cooldown may reach the first server.
            fails(ApiError.RateLimited) { store.signInWithToken("demo") }
            assertEquals(3, server.requestCount)
            clock.advanceTimeBy(60_000)
            clock.runCurrent()
            assertFalse(store.rateLimited.value)
            fails(ApiError.InvalidLink) { store.signInWithToken("demo") }
            assertEquals(4, server.requestCount)
        } finally {
            other.close()
        }
    }

    @Test fun aRecoveredRotationKeepsTheVerificationWarning() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply("", 503)
        store.restore()
        withTimeout(3000) { store.verificationPending.first { it } }
        // A rotation that cannot be saved warns about storage, once the reader closed the first warning.
        store.dismissConnectionProblem()
        vault.failSave = true
        rotate("second")
        store.ready().repository.stats()
        withTimeout(3000) { store.connectionProblem.first { it == ApiError.Storage } }
        // Then the verification retry cannot read the login: its own storage warning.
        vault.failSave = false
        vault.failLoad = true
        store.retryVerification()
        assertEquals(ApiError.Storage, store.connectionProblem.value)
        vault.failLoad = false
        // The next rotation saves: that clears only a warning a rotation set.
        rotate("third")
        store.ready().repository.stats()
        withTimeout(3000) { while (vault.saved?.value != "third") delay(10) }
        yield()
        assertEquals(ApiError.Storage, store.connectionProblem.value)
        assertTrue(store.verificationPending.value)
    }

    @Test fun aRotationNeverReplacesTheVerificationWarning() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply("", 503)
        store.restore()
        withTimeout(3000) { store.verificationPending.first { it } }
        vault.failSave = true
        rotate("second")
        store.ready().repository.stats()
        withTimeout(3000) { while (vault.failedSaves == 0) delay(10) }
        yield()
        assertEquals(ApiError.DatabaseUnavailable, store.connectionProblem.value)
        vault.failSave = false
        rotate("third")
        store.ready().repository.stats()
        withTimeout(3000) { while (vault.saved?.value != "third") delay(10) }
        yield()
        assertEquals("Retry stays while the check is pending", ApiError.DatabaseUnavailable, store.connectionProblem.value)
        assertTrue(store.verificationPending.value)
        reply(signedIn)
        store.retryVerification()
        assertNull(store.connectionProblem.value)
    }

    /** A restored login whose check failed, and then a rotated cookie that could not be saved. */
    private suspend fun unsavedBehindTheCheck(scope: CoroutineScope): SessionStore {
        vault.saved = record()
        val store = store(scope)
        reply("", 503)
        store.restore()
        withTimeout(3000) { store.verificationPending.first { it } }
        vault.failSave = true
        rotate("second")
        store.ready().repository.stats()
        withTimeout(3000) { while (vault.failedSaves == 0) delay(10) }
        yield()
        assertEquals(ApiError.DatabaseUnavailable, store.connectionProblem.value)
        return store
    }

    @Test fun anUnsavedLoginShowsOnceTheVerificationWarningIsClosed() = runBlocking {
        val store = unsavedBehindTheCheck(this)
        store.dismissConnectionProblem()
        assertEquals("the login on disk is still the old one", ApiError.Storage, store.connectionProblem.value)
        store.dismissConnectionProblem()
        assertNull(store.connectionProblem.value)
        // The reader has seen it: closing a later warning does not bring it back.
        reply("", 503)
        store.retryVerification()
        assertEquals(ApiError.DatabaseUnavailable, store.connectionProblem.value)
        store.dismissConnectionProblem()
        assertNull(store.connectionProblem.value)
    }

    @Test fun aCheckThatFailsAgainKeepsTheUnsavedLoginBehindIt() = runBlocking {
        val store = unsavedBehindTheCheck(this)
        store.dismissConnectionProblem()
        assertEquals(ApiError.Storage, store.connectionProblem.value)
        reply("", 503)
        store.retryVerification()
        assertEquals(ApiError.DatabaseUnavailable, store.connectionProblem.value)
        store.dismissConnectionProblem()
        assertEquals(ApiError.Storage, store.connectionProblem.value)
    }

    @Test fun twoStorageWarningsCloseWithOneTap() = runBlocking {
        val store = unsavedBehindTheCheck(this)
        // The check cannot read the login either, so its warning says what the hidden one says.
        vault.failLoad = true
        store.retryVerification()
        assertEquals(ApiError.Storage, store.connectionProblem.value)
        store.dismissConnectionProblem()
        assertNull(store.connectionProblem.value)
    }

    @Test fun aLaterSaveEndsTheUnsavedLogin() = runBlocking {
        val store = unsavedBehindTheCheck(this)
        vault.failSave = false
        rotate("third")
        store.ready().repository.stats()
        withTimeout(3000) { while (vault.saved?.value != "third") delay(10) }
        yield()
        store.dismissConnectionProblem()
        assertNull(store.connectionProblem.value)
    }

    @Test fun aCheckThatWorksSavesTheLoginToo() = runBlocking {
        val store = unsavedBehindTheCheck(this)
        vault.failSave = false
        reply(signedIn)
        store.retryVerification()
        assertEquals("second", vault.saved?.value)
        assertNull(store.connectionProblem.value)
        reply("", 503)
        store.retryVerification()
        store.dismissConnectionProblem()
        assertNull("nothing is unsaved any more", store.connectionProblem.value)
    }

    @Test fun aRotationBeforeTheCheckKeepsTheConfirmedDownloadPolicy() = runBlocking {
        vault.saved = record(noDownload = false)
        val store = store(this)
        reply("", 503)
        store.restore()
        withTimeout(3000) { store.verificationPending.first { it } }
        rotate("second")
        store.ready().repository.stats()
        withTimeout(3000) { while (vault.saved?.value != "second") delay(10) }
        assertTrue("locked until the check", store.ready().noDownload)
        // An answer without the optional no_download keeps what the server last confirmed.
        reply("""{"auth_required":true,"authenticated":true,"role":"viewer"}""")
        store.retryVerification()
        assertFalse(store.ready().noDownload)
        assertFalse(checkNotNull(vault.saved).noDownload)
        // Once confirmed, a rotation saves the session's own policy.
        reply("""{"auth_required":true,"authenticated":true,"role":"viewer","no_download":true}""")
        store.retryVerification()
        rotate("third")
        store.ready().repository.stats()
        withTimeout(3000) { while (vault.saved?.value != "third") delay(10) }
        assertTrue(checkNotNull(vault.saved).noDownload)
    }

    @Test fun aRecoveredRotationClearsItsOwnWarning() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply(signedIn)
        store.restore()
        withTimeout(3000) { store.phase.first { it is Phase.Ready && !it.session.noDownload } }
        vault.failSave = true
        rotate("second")
        store.ready().repository.stats()
        withTimeout(3000) { store.connectionProblem.first { it == ApiError.Storage } }
        vault.failSave = false
        rotate("third")
        store.ready().repository.stats()
        withTimeout(3000) { store.connectionProblem.first { it == null } }
        assertEquals("third", vault.saved?.value)
    }

    private fun record(expiry: Long = Long.MAX_VALUE, address: String = base, noDownload: Boolean = true) =
        StoredSession(address, "reader", "VIEWER", noDownload, "fixture", expiry, false, "/")

    @Test fun restoreKeepsTheLoginWhenTheServerNeedsSetup() = runBlocking {
        vault.saved = record()
        val store = store(this)
        reply("""{"auth_required":true,"authenticated":false,"setup_required":true}""")
        store.restore()
        withTimeout(3000) { store.connectionProblem.first { it != null } }
        assertEquals(ApiError.SetupRequired, store.connectionProblem.value)
        assertNotNull(vault.saved)
        assertTrue(store.phase.value is Phase.Ready)
    }

    @Test fun repeatedChangeServerKeepsTheFormForCancel() = runBlocking {
        val store = store(this)
        store.restore()
        reply(signedOut)
        store.connect(base)
        store.changeServer()
        store.changeServer()
        assertTrue(store.canCancel)
        store.cancelChange()
        assertTrue(store.phase.value is Phase.SignIn)
    }

    @Test fun theArchiveIsHiddenWhileTheSavedLoginIsDeleted() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        var during: Phase? = null
        vault.onClear = { during = store.phase.value }
        reply("""{"success":true}""")
        store.signOut()
        // Neither the archive nor a sign-in form while the deletion runs.
        assertEquals(Phase.Leaving, during)
        assertTrue(store.phase.value is Phase.SignIn)
    }

    @Test fun aSignOutWhoseLocalClearFailsNeverLooksSignedOut() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        vault.failClear = true
        reply("""{"success":true}""")
        // No exception to a screen that is already gone: the root itself shows the failure.
        store.signOut()
        val failed = store.phase.value as Phase.ClearFailed
        assertTrue(failed.next is Phase.SignIn)
        assertNotNull(vault.saved)
        // A retry that fails again keeps the blocking state.
        store.signOut()
        assertTrue(store.phase.value is Phase.ClearFailed)
        vault.failClear = false
        store.signOut()
        assertTrue(store.phase.value is Phase.SignIn)
        assertNull(vault.saved)
        // A relaunch finds no login to bring back.
        val relaunched = store(this)
        relaunched.restore()
        assertTrue(relaunched.phase.value is Phase.Connect)
    }

    @Test fun anEndedSessionWhoseLocalClearFailsShowsTheFailureInsteadOfThrowing() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        val generation = store.ready().generation
        vault.failClear = true
        // The automatic path runs from an application coroutine: it must not throw.
        store.sessionEnded(generation)
        val failed = store.phase.value as Phase.ClearFailed
        assertEquals(EndReason.ENDED, (failed.next as Phase.SignIn).reason)
        assertNotNull(vault.saved)
        vault.failClear = false
        store.signOut()
        assertEquals(EndReason.ENDED, store.form().reason)
        assertNull(vault.saved)
    }

    @Test fun connectingWhileTheOldLoginCannotBeDeletedStops() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        vault.failClear = true
        reply("""{"success":true}""")
        val before = server.requestCount
        store.connect(base)
        assertTrue(store.phase.value is Phase.ClearFailed)
        // The logout went out; no probe of a new server while the old login is still on disk.
        assertEquals(before + 1, server.requestCount)
        vault.failClear = false
    }

    @Test fun aVisitToAnotherServerKeepsTheUsername() = runBlocking {
        val store = store(this)
        reply(signedOut)
        store.connect(base)
        reply("{}", cookie = true)
        reply(signedIn)
        store.signIn("reader", "p")
        assertEquals("the port is not the usual one", "${server.hostName}:${server.port}", store.ready().host)
        reply("""{"success":true}""")
        store.signOut()
        assertEquals("reader", store.lastUsername)

        reply(signedOut)
        store.connect(server.url("/other").toString())
        assertNull("another server's username", store.lastUsername)
        reply(signedOut)
        store.connect(base)
        assertEquals("reader", store.lastUsername)
    }

    @Test fun aFewServersKeepTheirUsernames() {
        var hints = Hints()
        for (n in 1..7) hints = hints.at("s$n", "u$n")
        assertEquals("s7", hints.base)
        assertEquals(listOf("s3", "s4", "s5", "s6"), hints.others.keys.toList())
        assertNull(hints.at("s1").username)
        val back = hints.at("s3")
        assertEquals("u3", back.username)
        assertEquals("the one used last stays longest", listOf("s4", "s5", "s6", "s7"), back.others.keys.toList())
        assertEquals("u3", back.at("s3").username)
    }

    private class MemoryVault : SessionVault {
        var saved: StoredSession? = null
        var last = Hints()
        var failClear = false
        var failLoad = false
        var failSave = false
        var failedSaves = 0
        var onClear: () -> Unit = {}
        override suspend fun load(): StoredSession? {
            if (failLoad) throw ArchiveException(ApiError.Storage)
            return saved
        }
        override suspend fun save(session: StoredSession) {
            if (failSave) {
                failedSaves++
                throw ArchiveException(ApiError.Storage)
            }
            saved = session
        }
        override suspend fun clear() {
            onClear()
            if (failClear) throw ArchiveException(ApiError.Storage)
            saved = null
        }
        override suspend fun hints() = last
        override suspend fun remember(hints: Hints) { last = hints }
    }
}
