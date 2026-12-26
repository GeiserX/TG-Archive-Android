package io.github.geiserx.tgarchive.api

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.geiserx.tgarchive.R

/** The sentence a reader sees. [connecting]: on the server page, where the address itself can be wrong. */
@Composable
fun ApiError.message(connecting: Boolean = false): String =
    if (this is ApiError.Http) stringResource(messageId(), status) else stringResource(messageId(connecting))

/** The sentence of [message]. The one of [ApiError.Http] takes the status. */
@StringRes
internal fun ApiError.messageId(connecting: Boolean = false): Int = when (this) {
    ApiError.InvalidServer -> R.string.session_error_invalid_address
    ApiError.WrongServer -> R.string.api_error_not_an_archive_server
    ApiError.HttpsRequired -> R.string.api_error_https_required
    ApiError.LocalNetworkDenied -> R.string.local_network_permission_explanation
    ApiError.SetupRequired -> R.string.api_error_setup_required
    ApiError.ProxyAuth -> R.string.session_error_proxy_auth_unsupported
    ApiError.InvalidRequest -> R.string.api_error_bad_request
    ApiError.WrongCredentials -> R.string.session_error_wrong_credentials
    ApiError.InvalidLink -> R.string.session_error_invalid_link
    ApiError.DifferentServer -> R.string.session_error_other_server
    ApiError.SessionEnded -> R.string.api_error_unauthorized
    ApiError.AccessDenied -> R.string.api_error_access_denied
    ApiError.DownloadsDisabled -> R.string.api_error_forbidden
    ApiError.NotFound -> R.string.api_error_not_found
    ApiError.RateLimited -> R.string.api_error_rate_limited
    is ApiError.TooManyRequests -> R.string.api_error_too_many_requests
    ApiError.DatabaseUnavailable -> R.string.api_error_server_unavailable
    ApiError.Timeout -> if (connecting) R.string.connect_error_timed_out else R.string.api_error_timed_out
    ApiError.Tls -> R.string.api_error_certificate
    ApiError.NoHttps -> R.string.connect_error_no_https
    ApiError.Offline -> if (connecting) R.string.connect_error_offline else R.string.api_error_offline
    ApiError.Decoding -> R.string.api_error_decoding
    ApiError.Storage -> R.string.api_error_storage
    ApiError.CacheKept -> R.string.api_error_cache_kept
    is ApiError.Http -> if (status >= 500) R.string.api_error_server else R.string.api_error_status
}
