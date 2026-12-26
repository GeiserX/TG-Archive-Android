package io.github.geiserx.tgarchive.api

import io.github.geiserx.tgarchive.api.model.CustomEmoji
import io.github.geiserx.tgarchive.session.ServerAddress
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers.Companion.headersOf
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpArchiveApiTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer().apply { start() }
    private val base = ServerAddress.parse(server.url("/a%20b").toString())
    private val ended = AtomicInteger()
    private val api by lazy { HttpArchiveApi(base, folder.newFolder(), elapsed = { 5_000 }) { ended.incrementAndGet() } }

    @After fun close() {
        api.close()
        server.close()
    }

    private fun answer(body: String = "{}", code: Int = 200, vararg headers: String) {
        server.enqueue(MockResponse(code, headersOf(*headers), body))
    }

    private fun next() = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))

    private suspend fun failure(expected: ApiError, action: suspend () -> Unit) {
        try {
            action()
            fail("Expected $expected")
        } catch (error: ArchiveException) {
            assertEquals(expected, error.error)
        }
    }

    @Test fun repliesAreParsedOnTheDecodingDispatcherNotTheCallers() = runBlocking {
        // Counts every block it runs: a page parsed on the caller's thread never comes here.
        val parsed = AtomicInteger()
        val decoding = object : CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                parsed.incrementAndGet()
                Dispatchers.Default.dispatch(context, block)
            }
        }
        val counted = HttpArchiveApi(base, decoding = decoding)
        try {
            answer("""[{"id":1,"date":0}]""")
            assertEquals(1, counted.messages("1").messages.size)
            val afterMessages = parsed.get()
            assertTrue("a page of messages is parsed off the caller", afterMessages > 0)
            answer("""{"chats":[]}""")
            counted.chats()
            assertTrue("every other reply too", parsed.get() > afterMessages)
        } finally {
            counted.close()
        }
    }

    @Test fun endpointsKeepThePrefixAndEncodeOnlyOnce() = runBlocking {
        answer()
        api.health()
        assertEquals("/a%20b/api/health", next().target)
        answer("""{"chats":[]}""")
        api.chats(search = "a+b", folderId = 9)
        val chats = next()
        assertEquals("/a%20b/api/chats?limit=50&offset=0&search=a%2Bb&archived=false&folder_id=9", chats.target)
        assertEquals("application/json", chats.headers["Accept"])
        assertEquals("no-store", chats.headers["Cache-Control"])
        answer("""{"ref":123}""")
        assertEquals("123", api.chat("x/y").ref)
        assertEquals("/a%20b/api/chats/x%2Fy", next().target)
        answer("""{"folders":[]}""")
        assertTrue(api.folders().isEmpty())
        assertEquals("/a%20b/api/folders", next().target)
        answer("""{"count":"4"}""")
        assertEquals(4L, api.archivedCount())
        assertEquals("/a%20b/api/archived/count", next().target)
        answer("""{"topics":[]}""")
        assertTrue(api.topics("a").isEmpty())
        assertEquals("/a%20b/api/chats/a/topics", next().target)
        answer("""{"results":[]}""")
        api.search("+")
        assertEquals("/a%20b/api/search/messages?q=%2B&limit=20&offset=0", next().target)
        answer()
        api.stats()
        assertEquals("/a%20b/api/stats", next().target)
        answer("""{"5000000000000000001":{"kind":"tgs","alt":"☀️","text_color":false,"ready":true},"2":{"kind":null,"alt":null}}""")
        assertEquals(mapOf("5000000000000000001" to CustomEmoji("☀️"), "2" to CustomEmoji()),
            api.customEmoji(listOf("5000000000000000001", "2")))
        assertEquals("5000000000000000001,2", next().url.queryParameter("ids"))
        for (ref in listOf(".", "..", " ")) failure(ApiError.InvalidRequest) { api.chat(ref) }
    }

    @Test fun cursorModesNeverOverlap() = runBlocking {
        val instant = Instant.parse("2026-01-01T00:00:00.123456Z")
        for (cursor in listOf(Cursor.Newest, Cursor.Before(instant, 5), Cursor.BeforeId(6), Cursor.After(7))) {
            answer("""[{}]""")
            assertEquals(1, api.messages("a", cursor = cursor, topicId = 8).dropped)
            val url = next().url
            assertEquals("/a%20b/api/chats/a/messages", url.encodedPath)
            assertEquals("8", url.queryParameter("topic_id"))
            assertEquals((cursor as? Cursor.Before)?.date?.toString(), url.queryParameter("before_date"))
            assertEquals(when (cursor) {
                is Cursor.Before -> "5"
                is Cursor.BeforeId -> "6"
                else -> null
            }, url.queryParameter("before_id"))
            assertEquals((cursor as? Cursor.After)?.id?.toString(), url.queryParameter("after_id"))
        }
    }

    @Test fun cookiesStayInsideTheSelectedArchive() = runBlocking {
        answer("{}", 200, "Set-Cookie", "viewer_auth=fixture; Path=/; HttpOnly", "Set-Cookie", "other=x")
        api.login("reader", " p ")
        val login = next()
        assertEquals("/a%20b/api/login", login.target)
        assertEquals("""{"username":"reader","password":" p "}""", login.body?.utf8())
        assertNull(login.headers["Cookie"])
        assertTrue(api.jar.loadForRequest(server.url("/a%20bad/api")).isEmpty())
        assertTrue(api.jar.loadForRequest(base.url.newBuilder().port(1).build()).isEmpty())
        answer("""{"authenticated":true,"auth_required":true}""")
        api.authCheck()
        assertEquals("viewer_auth=fixture", next().headers["Cookie"])
        answer("""{"success":true}""", 200, "Set-Cookie", "viewer_auth=; Max-Age=0; Path=/")
        api.logout()
        assertEquals("{}", next().body?.utf8())
        assertNull(api.jar.cookie)
        answer("{}", 200, "Set-Cookie", "viewer_auth=fixture; Secure; Path=/")
        api.tokenLogin("A+b%2F")
        val link = next()
        assertEquals("/a%20b/auth/token", link.target)
        assertEquals("""{"token":"A+b%2F"}""", link.body?.utf8())
        assertNull(api.jar.cookie)
        assertTrue(api.jar.requiresHttps)
    }

    @Test fun mapsFailuresAndNeverReplaysLogin() = runBlocking {
        answer(code = 401)
        failure(ApiError.WrongCredentials) { api.login("reader", "p") }
        answer(code = 401)
        failure(ApiError.InvalidLink) { api.tokenLogin("demo") }
        answer("{}", 503, "Retry-After", "0")
        failure(ApiError.DatabaseUnavailable) { api.tokenLogin("demo") }
        assertEquals(3, server.requestCount)
        answer("", 302, "Location", "/another")
        failure(ApiError.Http(302)) { api.health() }
        answer("html")
        failure(ApiError.WrongServer) { api.authCheck() }
        answer(code = 404)
        failure(ApiError.WrongServer) { api.authCheck() }
        answer("""{"detail":"Database not available"}""", 500)
        failure(ApiError.DatabaseUnavailable) { api.tokenLogin("demo") }
        answer("""{"detail":"Login not configured"}""", 503)
        failure(ApiError.SetupRequired) { api.login("reader", "p") }
        api.active = true
        for ((code, error) in mapOf(400 to ApiError.InvalidRequest, 422 to ApiError.InvalidRequest,
            403 to ApiError.AccessDenied, 404 to ApiError.NotFound, 429 to ApiError.TooManyRequests(),
            500 to ApiError.Http(500), 503 to ApiError.DatabaseUnavailable)) {
            answer("html", code)
            failure(error) { api.stats() }
        }
        assertEquals(0, ended.get())
        repeat(2) {
            answer(code = 401)
            failure(ApiError.SessionEnded) { api.stats() }
        }
        assertEquals(1, ended.get())
    }

    @Test fun aBusyServerIsNotTooManySignIns() = runBlocking {
        answer("{}", 429, "Retry-After", "90")
        // The end of the pause is on the clock that a change of the date does not move.
        failure(ApiError.TooManyRequests(until = 5_000 + 90_000)) { api.stats() }
        answer("{}", 429, "Retry-After", "90")
        failure(ApiError.RateLimited) { api.login("reader", "p") }
        answer(code = 429)
        failure(ApiError.RateLimited) { api.tokenLogin("demo") }
    }

    /** Leaves five connections in the pool that the server has closed since, as after a while in the background. */
    private fun leaveDeadConnections() {
        val together = CountDownLatch(5)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                together.countDown()
                together.await(10, TimeUnit.SECONDS)
                return MockResponse.Builder().body("{}").onResponseEnd(SocketEffect.ShutdownConnection).build()
            }
        }
        val calls = List(5) { api.client.newCall(Request.Builder().url((api.source(MediaRequest.Original("a", "warm$it")) as MediaSource.Remote).url).build()) }
        val done = CountDownLatch(5)
        for (call in calls) call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = done.countDown()
            override fun onResponse(call: Call, response: Response) {
                response.use { it.body.string() }
                done.countDown()
            }
        })
        assertTrue(done.await(10, TimeUnit.SECONDS))
        Thread.sleep(200)
        assertEquals("dead connections in the pool", 5, api.client.connectionPool.idleConnectionCount())
        repeat(5) { server.takeRequest() }
    }

    private fun reply(build: MockResponse.Builder.(RecordedRequest) -> Unit) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().apply { build(request) }.build()
        }
    }

    @Test fun aRequestAfterEveryConnectionDiedWorksAtTheFirstTry() = runBlocking {
        val bytes = ByteArray(300_000) { (it * 31).toByte() }
        val actions = mapOf<String, suspend () -> Unit>(
            "search" to { api.search("word") },
            "file" to { assertArrayEquals(bytes, fetch(api.source(MediaRequest.Original("a", "file")))) },
            "range" to { assertArrayEquals(bytes.copyOfRange(100_000, 300_000), fetch(api.source(MediaRequest.Original("a", "video")), "bytes=100000-")) },
            "login" to { api.login("reader", "p") },
            "link" to { api.tokenLogin("demo") },
            "logout" to { api.logout() },
        )
        for ((name, action) in actions) {
            leaveDeadConnections()
            reply { request ->
                when {
                    request.headers["Range"] != null -> code(206).addHeader("Content-Range", "bytes 100000-299999/300000")
                        .body(Buffer().write(bytes, 100_000, 200_000))
                    "/media/" in request.target -> body(Buffer().write(bytes))
                    "search" in request.target -> body("""{"results":[],"has_more":false}""")
                    else -> body("""{"success":true}""")
                }
            }
            val before = server.requestCount
            try {
                action()
            } catch (e: Exception) {
                throw AssertionError(name, e)
            }
            assertEquals("$name reached the server once", before + 1, server.requestCount)
        }
    }

    @Test fun aLoginThatWasSentIsNeverSentAgain() = runBlocking {
        for (action in listOf<suspend () -> Unit>({ api.login("reader", "p") }, { api.tokenLogin("demo") }, { api.logout() })) {
            // A connection that has already worked, which is when OkHttp would try once more.
            reply { body("{}") }
            api.health()
            reply { onResponseStart(SocketEffect.CloseSocket()) }
            val before = server.requestCount
            try {
                action()
                fail("no answer came")
            } catch (_: ArchiveException) {
            }
            assertEquals(before + 1, server.requestCount)
        }
    }

    @Test fun aFileCutInTheMiddleFailsAndIsNotAskedForAgain() {
        reply { body(Buffer().write(ByteArray(300_000))).onResponseBody(SocketEffect.CloseSocket()) }
        assertThrows(IOException::class.java) { fetch(api.source(MediaRequest.Original("a", "file"))) }
        assertEquals(1, server.requestCount)
    }

    private fun fetch(source: MediaSource, range: String? = null): ByteArray =
        api.client.newCall(Request.Builder().url((source as MediaSource.Remote).url).apply { if (range != null) header("Range", range) }.build())
            .execute().use { it.body.bytes() }

    private fun read(request: MediaRequest, range: String? = null): Pair<Int, String> {
        val url = (api.source(request) as MediaSource.Remote).url
        val call = api.client.newCall(Request.Builder().url(url).apply {
            if (range != null) header("Range", range)
        }.build())
        return call.execute().use { it.code to it.body.string() }
    }

    @Test fun revalidatesFullBytesAndNeverSubstitutesThemForRangesOrDenials() {
        val request = MediaRequest.Original("a", "7/video")
        answer("abcd", 200, "ETag", "\"one\"", "Cache-Control", "private, no-cache")
        assertEquals(200 to "abcd", read(request))
        assertEquals("/a%20b/media/a/7%2Fvideo", next().target)
        answer("", 304)
        assertEquals(200 to "abcd", read(request))
        assertEquals("\"one\"", next().headers["If-None-Match"])
        answer("cd", 206, "Content-Range", "bytes 2-3/4")
        assertEquals(206 to "cd", read(request, "bytes=2-3"))
        assertNull(next().headers["If-None-Match"])
        answer("", 416)
        assertEquals(416 to "", read(request, "bytes=6-"))
        answer("", 403)
        assertEquals(403 to "", read(request))
        api.clearCache()
        answer("new")
        assertEquals(200 to "new", read(request))
        next()
        next()
        assertNull(next().headers["If-None-Match"])
    }

    @Test fun aLoadStillRunningWritesNothingBackIntoADeletedCache() {
        val url = (api.source(MediaRequest.Original("a", "7")) as MediaSource.Remote).url
        val body = "x".repeat(300_000)
        reply { addHeader("ETag", "\"one\"").body(body).throttleBody(100_000, 200, TimeUnit.MILLISECONDS) }
        fun files(): List<File> = checkNotNull(api.client.cache).directory.walk()
            .filter { it.isFile && !it.name.startsWith("journal") }.toList()
        api.client.newCall(Request.Builder().url(url).build()).execute().use {
            assertFalse(files().isEmpty())
            api.deleteCache()
            assertEquals(body, it.body.string())
        }
        assertEquals(emptyList<File>(), files())
    }

    @Test fun mediaUsesTheSameJarAndEndsOnlyTheActiveGeneration() = runBlocking {
        answer("{}", 200, "Set-Cookie", "viewer_auth=fixture; Path=/")
        api.tokenLogin("demo")
        next()
        api.active = true
        answer("", 404)
        read(MediaRequest.Thumb("a", "7"))
        assertEquals("/a%20b/media/thumb/400/a/7", next().target)
        api.noDownload = true
        assertEquals(MediaSource.Missing, api.source(MediaRequest.Original("a", "7")))
        assertEquals(MediaSource.Missing, api.source(MediaRequest.Thumb("a", "7")))
        answer("", 401)
        read(MediaRequest.Avatar("a", 42))
        val avatar = next()
        assertEquals("/a%20b/media/avatar/a/42", avatar.target)
        assertEquals("viewer_auth=fixture", avatar.headers["Cookie"])
        assertEquals(1, ended.get())
    }

    @Test fun cancellationStopsTheCallAndOldClientsCannotStartWork() = runBlocking {
        val job = launch(start = CoroutineStart.UNDISPATCHED) { api.stats() }
        next()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        api.stop()
        try {
            api.stats()
            fail("Old generation was allowed to run")
        } catch (_: CancellationException) {
            assertEquals(1, server.requestCount)
        }
    }
}
