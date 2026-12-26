package io.github.geiserx.tgarchive.feature.chats

import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.Cursor
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.MessagePage
import io.github.geiserx.tgarchive.api.model.ArchiveStats
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Folder
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.SearchPage
import io.github.geiserx.tgarchive.api.model.Topic
import kotlinx.coroutines.CompletableDeferred

/** One `chats` call as the list made it. */
data class ChatsCall(val limit: Int, val offset: Int, val search: String?, val archived: Boolean?, val folderId: Long?)

/**
 * The device tests' copy of the JVM fake (test source sets share nothing).
 *
 * A repository whose list answers the test decides. Every `chats` call is
 * recorded; [gate], when set, holds each answer until the test completes it,
 * so a test can race two loads. [sideGate] does the same for the archived
 * count and the folders.
 */
class FakeListRepository(
    var chats: (ChatsCall) -> ChatsPage = { ChatsPage(emptyList()) },
    var archivedCount: () -> Long = { 0 },
    var folders: () -> List<Folder> = { emptyList() },
    var topics: (String) -> List<Topic> = { emptyList() },
    var chat: (String) -> Chat = { throw ArchiveException(ApiError.NotFound) },
    var messages: () -> List<Message> = { emptyList() },
    var source: (MediaRequest) -> MediaSource = { MediaSource.Missing },
) : ArchiveRepository {
    val calls: MutableList<ChatsCall> = java.util.Collections.synchronizedList(mutableListOf())
    @Volatile var sideCalls = 0
    @Volatile var topicCalls = 0
    var gate: CompletableDeferred<Unit>? = null
    var sideGate: CompletableDeferred<Unit>? = null

    override suspend fun chats(limit: Int, offset: Int, search: String?, archived: Boolean?, folderId: Long?): ChatsPage {
        val call = ChatsCall(limit, offset, search, archived, folderId)
        calls += call
        gate?.await()
        return chats(call)
    }

    override suspend fun archivedCount(): Long {
        sideCalls++
        sideGate?.await()
        return archivedCount.invoke()
    }

    override suspend fun folders(): List<Folder> {
        sideCalls++
        sideGate?.await()
        return folders.invoke()
    }

    override suspend fun topics(ref: String): List<Topic> {
        topicCalls++
        gate?.await()
        return topics.invoke(ref)
    }

    override suspend fun chat(ref: String): Chat = chat.invoke(ref)
    override suspend fun messages(ref: String, limit: Int, cursor: Cursor, topicId: Long?): MessagePage =
        MessagePage(messages.invoke(), 0)
    override suspend fun search(query: String, limit: Int, offset: Int): SearchPage = error("unused")
    override suspend fun stats(): ArchiveStats = ArchiveStats()
    override fun source(request: MediaRequest): MediaSource = source.invoke(request)
}

fun chat(ref: String, title: String = ref, forum: Boolean = false) = Chat(ref = ref, title = title, isForum = forum)

fun session(repository: ArchiveRepository) = io.github.geiserx.tgarchive.session.Session(
    generation = 1, repository = repository, host = "archive.example", username = "reader",
    role = io.github.geiserx.tgarchive.session.Role.VIEWER, noDownload = false, isDemo = false,
)

fun page(vararg refs: String, hasMore: Boolean = false) = ChatsPage(refs.map { chat(it) }, hasMore = hasMore)
