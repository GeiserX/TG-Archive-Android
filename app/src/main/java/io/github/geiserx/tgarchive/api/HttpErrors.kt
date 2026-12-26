package io.github.geiserx.tgarchive.api

import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Headers
import okhttp3.Headers.Companion.headersOf

internal enum class Operation { GET, CHECK, PASSWORD, TOKEN, LOGOUT }
internal class PublicAddress : UnknownHostException()

internal fun IOException.failure() = when (this) {
    is PublicAddress -> ApiError.HttpsRequired
    is InterruptedIOException -> ApiError.Timeout
    // Only a refused certificate is one. Any other TLS failure means that nothing speaks https there.
    is SSLException -> if (this is SSLPeerUnverifiedException || generateSequence<Throwable>(this) { it.cause }.take(8).any { it is CertificateException }) {
        ApiError.Tls
    } else ApiError.Offline
    else -> ApiError.Offline
}

/** How many milliseconds a `Retry-After` header, seconds or a date, asks to wait. Null when there is nothing to wait for. */
internal fun retryAfter(headers: Headers, now: Long = System.currentTimeMillis()): Long? {
    val value = headers["Retry-After"]?.trim() ?: return null
    val seconds = value.toLongOrNull()
    val wait = if (seconds != null) seconds.coerceIn(0, 366L * 24 * 3600) * 1000 else headers.getDate("Retry-After")?.let { it.time - now }
    return wait?.takeIf { it > 0 }
}

/** [retryAfter] for the value of the header alone. */
internal fun retryAfter(value: String?): Long? = value?.let { retryAfter(headersOf("Retry-After", it)) }

internal fun statusError(status: Int, operation: Operation, body: String, retryAt: Long? = null): ApiError = when (status) {
    400, 422 -> ApiError.InvalidRequest
    401 -> when (operation) {
        Operation.PASSWORD -> ApiError.WrongCredentials
        Operation.TOKEN -> ApiError.InvalidLink
        else -> ApiError.SessionEnded
    }
    403 -> ApiError.AccessDenied
    404 -> if (operation == Operation.CHECK) ApiError.WrongServer else ApiError.NotFound
    429 -> if (operation == Operation.PASSWORD || operation == Operation.TOKEN) ApiError.RateLimited else ApiError.TooManyRequests(retryAt)
    500, 503 -> {
        val detail = try {
            val json = ArchiveDecoder.json.parseToJsonElement(body) as? JsonObject
            (json?.get("detail") as? JsonPrimitive)?.content
        } catch (_: IllegalArgumentException) {
            null
        }
        when {
            detail?.contains("not configured", ignoreCase = true) == true -> ApiError.SetupRequired
            status == 503 || detail == "Database not available" -> ApiError.DatabaseUnavailable
            else -> ApiError.Http(status)
        }
    }
    else -> ApiError.Http(status)
}
