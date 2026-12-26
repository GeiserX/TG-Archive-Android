package io.github.geiserx.tgarchive.api

import io.github.geiserx.tgarchive.api.model.*
import java.time.Instant
import okhttp3.HttpUrl

sealed interface Cursor {
    data object Newest : Cursor
    data class Before(val date: Instant, val id: Long) : Cursor
    data class BeforeId(val id: Long) : Cursor
    data class After(val id: Long) : Cursor
}
data class MessagePage(val messages: List<Message>, val dropped: Int)
sealed interface MediaRequest {
    data class Original(val ref: String, val key: String) : MediaRequest
    data class Thumb(val ref: String, val key: String, val size: Int = 400) : MediaRequest
    data class Avatar(val ref: String, val messageId: Long? = null) : MediaRequest
}
sealed interface MediaSource {
    data class Remote(val url: HttpUrl) : MediaSource
    data class Asset(val path: String) : MediaSource
    data object Missing : MediaSource
}
internal const val CUSTOM_EMOJI_IDS = 100
interface ArchiveRepository {
    suspend fun chats(limit: Int = 50, offset: Int = 0, search: String? = null,
                      archived: Boolean? = false, folderId: Long? = null): ChatsPage
    suspend fun chat(ref: String): Chat
    suspend fun folders(): List<Folder>
    suspend fun archivedCount(): Long
    suspend fun topics(ref: String): List<Topic>
    suspend fun messages(ref: String, limit: Int = 50, cursor: Cursor = Cursor.Newest,
                         topicId: Long? = null): MessagePage
    suspend fun search(query: String, limit: Int = 20, offset: Int = 0): SearchPage
    suspend fun stats(): ArchiveStats
    /** What the archive knows of custom emoji, by document id. At most [CUSTOM_EMOJI_IDS] at once. */
    suspend fun customEmoji(ids: List<String>): Map<String, CustomEmoji> = emptyMap()
    fun source(request: MediaRequest): MediaSource
}
interface ArchiveApi : ArchiveRepository {
    suspend fun health(): Health
    suspend fun authCheck(): AuthCheck
    suspend fun login(username: String, password: String): LoginResponse
    suspend fun tokenLogin(token: String): LoginResponse
    suspend fun logout()
}
