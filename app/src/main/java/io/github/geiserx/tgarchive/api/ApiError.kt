package io.github.geiserx.tgarchive.api

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface ApiError {
    data object InvalidServer : ApiError
    data object WrongServer : ApiError
    data object HttpsRequired : ApiError
    data object LocalNetworkDenied : ApiError
    data object SetupRequired : ApiError
    data object ProxyAuth : ApiError
    data object InvalidRequest : ApiError
    data object WrongCredentials : ApiError
    data object InvalidLink : ApiError
    data object DifferentServer : ApiError
    data object SessionEnded : ApiError
    data object AccessDenied : ApiError
    data object DownloadsDisabled : ApiError
    data object NotFound : ApiError
    /** Too many sign-ins. Both ways to sign in wait. */
    data object RateLimited : ApiError

    /**
     * Too many requests of another kind. The server takes the next one after [until], when it said so:
     * a time on `SystemClock.elapsedRealtime()`, which a change of the device's date does not move.
     */
    data class TooManyRequests(val until: Long? = null) : ApiError
    data object DatabaseUnavailable : ApiError
    data object Timeout : ApiError
    data object Tls : ApiError
    data object Offline : ApiError

    /** Connect tried https at a local address typed without a scheme, and nothing answered. */
    data object NoHttps : ApiError
    data object Decoding : ApiError
    data object Storage : ApiError

    /** Cached pictures of an ended session could not be deleted. */
    data object CacheKept : ApiError
    data class Http(val status: Int) : ApiError
}

/** The same try can work later, so the reader gets a Retry. Anything else needs another input or another server. */
val ApiError.canRetry: Boolean
    get() = when (this) {
        ApiError.Offline, ApiError.Timeout, ApiError.NoHttps, ApiError.DatabaseUnavailable,
        ApiError.Decoding, ApiError.Storage, ApiError.CacheKept, ApiError.LocalNetworkDenied -> true
        // 408: the server gave up on a slow request.
        is ApiError.Http -> status >= 500 || status == 408
        is ApiError.TooManyRequests -> true
        else -> false
    }

/** The server asked for a pause that is not over yet, so nothing may ask again by itself. */
internal fun ApiError?.pauses(elapsed: () -> Long): Boolean {
    val until = (this as? ApiError.TooManyRequests)?.until ?: return false
    return until > elapsed()
}

/** How long a retry shows that it tries, even when it fails at once. */
internal const val RETRY_SHOWS_MS = 700L

/** Runs [work]. As a [retry] it fails only after the reader could see that it tried; a success shows at once. */
internal suspend fun <T> showingRetry(retry: Boolean, work: suspend () -> T): T {
    if (!retry) return work()
    return coroutineScope {
        val shown = launch { delay(RETRY_SHOWS_MS) }
        try {
            work()
        } catch (failure: ArchiveException) {
            shown.join()
            throw failure
        } finally {
            shown.cancel()
        }
    }
}

// Never retain a response body, exception message, URL or credentials in a diagnostic.
class ArchiveException(val error: ApiError) : Exception(error.toString())
