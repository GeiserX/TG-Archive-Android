package io.github.geiserx.tgarchive.api

import android.os.SystemClock
import io.github.geiserx.tgarchive.api.model.*
import io.github.geiserx.tgarchive.session.ServerAddress
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

class HttpArchiveApi internal constructor(
    private val server: ServerAddress,
    cacheDir: File? = null,
    internal val jar: ViewerCookieJar = ViewerCookieJar(server),
    // JSON is parsed here, never on the caller's thread: a page of messages can be large.
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val onUnauthorized: () -> Unit = {},
) : ArchiveApi, Closeable {
    private val endpoint = Endpoint(server)
    private val stopped = AtomicBoolean()
    private val notified = AtomicBoolean()
    @Volatile internal var active = false
    @Volatile internal var noDownload = false

    private val connections = ConnectionPool()

    // The same client is passed to Coil, Media3 and document downloads.
    val client: OkHttpClient = OkHttpClient.Builder().apply {
        cookieJar(jar)
        followRedirects(false)
        followSslRedirects(false)
        // Connections die while they wait: Android closes them soon after the app leaves
        // the screen, and servers close idle ones. OkHttp then sends the request again on
        // another one, never a OneShotBody and never once an answer has started.
        retryOnConnectionFailure(true)
        connectionPool(connections)
        readTimeout(30, TimeUnit.SECONDS)
        cacheDir?.let { cache(Cache(it, 300L * 1024 * 1024)) }
        if (!server.url.isHttps) {
            proxy(Proxy.NO_PROXY)
            dns { name ->
                Dns.SYSTEM.lookup(name).also { addresses ->
                    if (addresses.any { !ServerAddress.isLocalAddress(it) }) throw PublicAddress()
                }
            }
        }
        addInterceptor { chain ->
            val request = chain.request()
            val operation = request.tag<Operation>()
            if (stopped.get() && operation != Operation.LOGOUT) throw IOException("Session closed")
            if (!server.contains(request.url)) throw IOException("Outside archive")
            if (operation == null && noDownload && !isAvatar(request.url)) throw IOException("Restricted")
            // A OneShotBody gets no second try, so it never starts on a connection that waited.
            // This runs on OkHttp's thread: closing a TLS connection writes to the network.
            if (request.body?.isOneShot() == true) connections.evictAll()
            val bypass = operation != null || request.header("Range") != null
            val response = try {
                chain.proceed(if (bypass) {
                    request.newBuilder().header("Cache-Control", "no-store").build()
                } else request)
            } catch (error: IllegalStateException) {
                // A sign-out closed the cache under this call.
                throw if (stopped.get()) IOException("Session closed", error) else error
            }
            if (active && response.code == 401 && notified.compareAndSet(false, true)) onUnauthorized()
            response
        }
        addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            // Even a cacheable media response must be authorized again before reuse.
            if (response.request.tag<Operation>() == null && response.code == 200 &&
                !response.cacheControl.noStore && response.request.header("Range") == null
            ) response.newBuilder().header("Cache-Control", "private, no-cache").build()
            else response
        }
        TestTrust.apply(this)
    }.build()

    private fun isAvatar(url: HttpUrl) = url.encodedPath.startsWith("${server.prefix}/media/avatar/")

    override fun source(request: MediaRequest): MediaSource =
        if (stopped.get() || (noDownload && request !is MediaRequest.Avatar)) MediaSource.Missing
        else endpoint.source(request)

    override suspend fun health(): Health = get(endpoint.path("api", "health"))

    override suspend fun authCheck(): AuthCheck = try {
        decoded<AuthCheck>(request(endpoint.path("api", "auth", "check"), Operation.CHECK))
    } catch (error: ArchiveException) {
        if (!active && error.error == ApiError.Decoding) throw ArchiveException(ApiError.WrongServer)
        throw error
    }

    override suspend fun login(username: String, password: String): LoginResponse =
        decoded(request(endpoint.path("api", "login"), Operation.PASSWORD,
            buildJsonObject { put("username", username); put("password", password) }.toString()))

    override suspend fun tokenLogin(token: String): LoginResponse =
        decoded(request(endpoint.path("auth", "token"), Operation.TOKEN,
            buildJsonObject { put("token", token) }.toString()))

    override suspend fun logout() {
        val reply = decoded<LogoutResponse>(
            request(endpoint.path("api", "logout"), Operation.LOGOUT, "{}")
        )
        if (!reply.success) throw ArchiveException(ApiError.AccessDenied)
    }

    override suspend fun chats(limit: Int, offset: Int, search: String?, archived: Boolean?, folderId: Long?): ChatsPage =
        get(endpoint.path("api", "chats").query("limit" to limit, "offset" to offset,
            "search" to search, "archived" to archived, "folder_id" to folderId))

    override suspend fun chat(ref: String): Chat = get(endpoint.path("api", "chats", ref))
    override suspend fun folders() = get<FoldersResponse>(endpoint.path("api", "folders")).folders
    override suspend fun archivedCount() = get<ArchivedCount>(endpoint.path("api", "archived", "count")).count
    override suspend fun topics(ref: String) =
        get<TopicsResponse>(endpoint.path("api", "chats", ref, "topics")).topics

    override suspend fun messages(ref: String, limit: Int, cursor: Cursor, topicId: Long?): MessagePage {
        val path = endpoint.path("api", "chats", ref, "messages").query("limit" to limit, "topic_id" to topicId)
        val url = when (cursor) {
            Cursor.Newest -> path
            is Cursor.Before -> path.query("before_date" to cursor.date.toString(), "before_id" to cursor.id)
            is Cursor.BeforeId -> path.query("before_id" to cursor.id)
            is Cursor.After -> path.query("after_id" to cursor.id)
        }
        val body = request(url)
        return withContext(decoding) { ArchiveDecoder.messages(body) }
    }

    override suspend fun search(query: String, limit: Int, offset: Int): SearchPage =
        get(endpoint.path("api", "search", "messages").query("q" to query, "limit" to limit, "offset" to offset))

    override suspend fun customEmoji(ids: List<String>): Map<String, CustomEmoji> =
        get(endpoint.path("api", "custom-emoji").query("ids" to ids.joinToString(",")))

    override suspend fun stats(): ArchiveStats = get(endpoint.path("api", "stats"))

    private suspend inline fun <reified T> get(url: HttpUrl) = decoded<T>(request(url))

    private suspend inline fun <reified T> decoded(body: String): T = withContext(decoding) { ArchiveDecoder.decode<T>(body) }

    private suspend fun request(url: HttpUrl, operation: Operation = Operation.GET, json: String? = null): String {
        if (stopped.get() && operation != Operation.LOGOUT) throw CancellationException("Session closed")
        val request = Request.Builder().url(url).tag(Operation::class, operation)
            .header("Accept", "application/json").apply {
                if (json != null) post(OneShotBody(json))
            }.build()
        // Sign-out deletes and closes the cache while the logout runs.
        val calls = if (operation == Operation.LOGOUT) client.newBuilder().cache(null).build() else client
        val call = calls.newCall(request)
        val budget = if (operation == Operation.LOGOUT) 5L else 30L
        call.timeout().timeout(budget, TimeUnit.SECONDS)
        // OkHttp starts the call timeout only when the dispatcher runs the call, so
        // a call queued behind other requests could wait longer than its budget.
        // This deadline starts at enqueue, on the same real clock as OkHttp's.
        val expired = AtomicBoolean()
        val deadline = deadlines.schedule({ expired.set(true); call.cancel() }, budget, TimeUnit.SECONDS)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { deadline.cancel(false); call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    deadline.cancel(false)
                    val failure = if (stopped.get() && operation != Operation.LOGOUT) {
                        CancellationException("Session closed")
                    } else if (expired.get()) {
                        ArchiveException(ApiError.Timeout)
                    } else ArchiveException(e.failure())
                    continuation.resumeWith(Result.failure(failure))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            when {
                                stopped.get() && operation != Operation.LOGOUT ->
                                    Result.failure(CancellationException("Session closed"))
                                it.code != 200 -> {
                                    val detail = if (it.code == 500 || it.code == 503) it.peekBody(4096).string() else ""
                                    Result.failure(ArchiveException(statusError(it.code, operation, detail, retryAfter(it.headers)?.plus(elapsed()))))
                                }
                                else -> Result.success(it.body.string())
                            }
                        }
                        deadline.cancel(false)
                        continuation.resumeWith(result)
                    } catch (e: IOException) {
                        onFailure(call, e)
                    }
                }
            })
        }
    }

    private companion object {
        // One daemon thread for every request deadline in the process.
        val deadlines = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "archive-request-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }

    internal fun stop() {
        active = false
        stopped.set(true)
        client.dispatcher.cancelAll()
    }

    internal fun clearCache() = client.cache?.evictAll()

    /** Deletes the cached answers for good: a load still running cannot write one back. */
    internal fun deleteCache() = client.cache?.delete()

    override fun close() {
        stop()
        jar.disable()
        client.connectionPool.evictAll()
        deleteCache()
    }
}

// A 408 or a 503 with Retry-After must never cause a second login.
private class OneShotBody(json: String) : RequestBody() {
    private val content = json.toRequestBody("application/json".toMediaType())
    override fun contentType() = content.contentType()
    override fun contentLength() = content.contentLength()
    override fun writeTo(sink: BufferedSink) = content.writeTo(sink)
    override fun isOneShot() = true
}
