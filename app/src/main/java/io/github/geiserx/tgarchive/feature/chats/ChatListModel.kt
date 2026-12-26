package io.github.geiserx.tgarchive.feature.chats

import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.pauses
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.api.model.Folder
import io.github.geiserx.tgarchive.api.showingRetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the list shows: the server-side title search and the folder filter. */
data class ChatQuery(val search: String = "", val folderId: Long? = null) {
    /** The query as the server gets it: a trimmed search, and no folder on the archived list. */
    fun normalized(archived: Boolean) = ChatQuery(search.trim(), if (archived) null else folderId)
}

/**
 * What the chat list shows.
 *
 * @property appliedQuery the query the shown rows answer, null before the first answer.
 * @property nextOffset where the next page starts: the server rows read so
 *   far, counted before duplicates are dropped, so a page of repeats still
 *   moves the list on.
 * @property loading a load is running (first page, refresh, next page or retry).
 * @property refreshing the running load is a pull to refresh, for the pull indicator.
 * @property archivedCount the "Archived (n)" row; zero hides it. Only the main list asks.
 * @property folders the folder menu; empty hides it. Only the main list asks.
 */
@Immutable
data class ChatListState(
    val chats: List<Chat> = emptyList(),
    val hasMore: Boolean = false,
    val nextOffset: Int = 0,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: ApiError? = null,
    val archivedCount: Long = 0,
    val folders: List<Folder> = emptyList(),
    val appliedQuery: ChatQuery? = null,
)

/**
 * The chat list's pages, as on iOS: the first page on open, the next one when
 * the end of the list shows, and the first again on pull to refresh, a new
 * search or a folder change. One load runs at a time; a newer load replaces
 * an older one, and an answer for an older one is dropped.
 *
 * Typing waits [DEBOUNCE_MS] for a pause; the first load and a folder change
 * do not wait. The archived count and the folders ride along with the
 * unfiltered first page of the main list (the folders also with a folder
 * filter while none are known, as after process death). They run beside the
 * page and land on their own: a slow or failed one never holds back or hides
 * the chats. A failed refresh keeps the rows it would have replaced, and
 * Retry then asks for the first page again; a failed new query shows none. A 401 is not shown: the transport already ended the
 * session, and the shell is replaced.
 */
class ChatListModel(
    private val repository: ArchiveRepository,
    val archived: Boolean,
    private val scope: CoroutineScope,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    private val _state = MutableStateFlow(ChatListState())
    val state: StateFlow<ChatListState> = _state.asStateFlow()

    /**
     * The search field's text. It lives here, in memory, so it survives
     * rotation without entering a saved bundle (docs/DESIGN.md).
     */
    var searchText: String by mutableStateOf("")

    /** The next rows start at the top: the place the list remembers belongs to another search or folder. */
    private var startOver = false

    /** Whether the list has to go to its top now. Says so once, so a rotation keeps the reader's place. */
    fun takeStartOver(): Boolean = startOver.also { startOver = false }

    /** How often the reader had left the Chats tab when the list last showed. */
    private var left = 0

    /**
     * The list shows, after the reader left the tab [left] times. A new number
     * clears an old search with its rows. Opening a chat or a rotation is no new
     * one, so there the search stays.
     */
    fun shown(left: Int) {
        if (left == this.left) return
        this.left = left
        searchText = ""
        if (_state.value.appliedQuery?.search.isNullOrEmpty()) return
        startOver = true
        job?.cancel()
        requested = null
        _state.update {
            it.copy(chats = emptyList(), hasMore = false, nextOffset = 0, error = null, appliedQuery = null)
        }
    }

    private var job: Job? = null
    /** The archived count and folders requests, apart from [job] so paging never cancels them. */
    private var sideJob: Job? = null
    /** Bumped by every side load; an answer for an older one is dropped. */
    private var sideGeneration = 0L
    /** The last load failed on the first page (a refresh or a new query), not on a later page. */
    private var firstPageFailed = false
    /** Bumped by every load; an answer for an older one is dropped. */
    private var generation = 0L
    /** The query the screen asked for last, applied or still waiting. */
    private var requested: ChatQuery? = null

    /**
     * Shows [query]. Does nothing when it already shows (coming back to the
     * list keeps its pages), unless the last attempt at it failed with no rows
     * and the server asked for no pause since.
     */
    fun open(query: ChatQuery) {
        val wanted = query.normalized(archived)
        val current = _state.value
        if (wanted == requested) {
            val failedWithNoRows = current.appliedQuery == wanted && current.chats.isEmpty() && current.error != null
            if (!failedWithNoRows || current.error.pauses(elapsed)) return
        }
        val typing = current.appliedQuery != null && wanted.folderId == current.appliedQuery.folderId &&
            wanted.search != current.appliedQuery.search
        requested = wanted
        run(refreshing = false) { generation ->
            if (typing) delay(DEBOUNCE_MS)
            loadFirstPage(wanted, generation)
        }
    }

    /** Pull to refresh: the first page again, with the archived count and the folders. */
    fun refresh() {
        val query = requested ?: ChatQuery()
        requested = query
        run(refreshing = true) { generation -> loadFirstPage(query, generation) }
    }

    /** The next page, when the server has one and nothing else is loading. */
    fun loadMore() {
        val current = _state.value
        val query = current.appliedQuery ?: return
        if (!current.hasMore || job?.isActive == true || current.error != null || query != requested) return
        run(refreshing = false) { generation -> loadPage(query, current.nextOffset, generation) }
    }

    /** After an error: the page that failed, so the first one after a failed refresh. */
    fun retry() {
        val query = requested ?: ChatQuery()
        val current = _state.value
        val first = firstPageFailed || current.chats.isEmpty() || current.appliedQuery != query
        _state.update { it.copy(error = null) }
        // Rows that stay hide the loading state, so the pull indicator shows the try.
        run(refreshing = first && current.chats.isNotEmpty()) { generation ->
            if (first) loadFirstPage(query, generation, retry = true)
            else loadPage(query, current.nextOffset, generation, retry = true)
        }
    }

    private fun run(refreshing: Boolean, work: suspend (Long) -> Unit) {
        job?.cancel()
        val current = ++generation
        _state.update { it.copy(loading = true, refreshing = refreshing) }
        job = scope.launch {
            try {
                work(current)
            } finally {
                if (current == generation) _state.update { it.copy(loading = false, refreshing = false) }
            }
        }
    }

    private suspend fun loadFirstPage(query: ChatQuery, generation: Long, retry: Boolean = false) {
        loadSideData(query)
        try {
            val page = showingRetry(retry) {
                repository.chats(
                    limit = PAGE_SIZE, offset = 0, search = query.search.ifEmpty { null },
                    archived = archived, folderId = query.folderId,
                )
            }
            if (generation != this.generation) return
            firstPageFailed = false
            // The first answer of all is no change: after a rotation or a restart the list keeps its place.
            if (_state.value.appliedQuery.let { it != null && it != query }) startOver = true
            _state.update {
                it.copy(
                    chats = unique(page.chats),
                    hasMore = page.hasMore && page.chats.isNotEmpty(),
                    nextOffset = page.chats.size,
                    appliedQuery = query,
                    error = null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArchiveException) {
            if (generation != this.generation) return
            firstPageFailed = true
            _state.update {
                val sameQuery = it.appliedQuery == query
                it.copy(
                    chats = if (sameQuery) it.chats else emptyList(),
                    hasMore = if (sameQuery) it.hasMore else false,
                    nextOffset = if (sameQuery) it.nextOffset else 0,
                    appliedQuery = query,
                    error = e.error.shown(),
                )
            }
        }
    }

    /**
     * Starts the archived count and the folders [query] needs, beside the page.
     * Each lands on its own as soon as it answers; a newer side load replaces
     * this one, and its late answers are dropped.
     */
    private fun loadSideData(query: ChatQuery) {
        if (archived) return
        val root = query == ChatQuery()
        val count = root
        val folders = root || (query.folderId != null && _state.value.folders.isEmpty())
        if (!count && !folders) return
        sideJob?.cancel()
        val side = ++sideGeneration
        sideJob = scope.launch {
            if (count) launch {
                val counted = optional { repository.archivedCount() } ?: return@launch
                if (side == sideGeneration) _state.update { it.copy(archivedCount = counted) }
            }
            if (folders) launch {
                val listed = optional { repository.folders() } ?: return@launch
                if (side == sideGeneration) _state.update { it.copy(folders = listed.sharedIdsCombined()) }
            }
        }
    }

    private suspend fun loadPage(query: ChatQuery, offset: Int, generation: Long, retry: Boolean = false) {
        try {
            val page = showingRetry(retry) {
                repository.chats(
                    limit = PAGE_SIZE, offset = offset, search = query.search.ifEmpty { null },
                    archived = archived, folderId = query.folderId,
                )
            }
            if (generation != this.generation) return
            _state.update { state ->
                if (state.appliedQuery != query) return@update state
                val known = state.chats.mapTo(HashSet()) { it.ref }
                state.copy(
                    chats = state.chats + unique(page.chats).filter { it.ref !in known },
                    // An empty page ends the list even if the server says more.
                    hasMore = page.hasMore && page.chats.isNotEmpty(),
                    nextOffset = offset + page.chats.size,
                    error = null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArchiveException) {
            if (generation != this.generation) return
            firstPageFailed = false
            _state.update { it.copy(error = e.error.shown()) }
        }
    }

    /** A side request whose failure leaves the list alone. */
    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: ArchiveException) {
        null
    }

    companion object {
        const val PAGE_SIZE = 50
        const val DEBOUNCE_MS = 300L

        /**
         * Offset paging can repeat a row when the list moves between pages, so
         * a ref shows once. Rows with different refs are never merged.
         */
        fun unique(chats: List<Chat>): List<Chat> {
            val seen = HashSet<String>()
            return chats.filter { seen.add(it.ref) }
        }
    }
}

/** The error a list shows for [this], or null for the ones it never shows (the session already ended). */
internal fun ApiError.shown(): ApiError? = if (this == ApiError.SessionEnded) null else this

/** Keeps a [ChatListModel] through rotation, scoped to its route by the shell. */
class ChatListViewModel(repository: ArchiveRepository, archived: Boolean) : ViewModel() {
    val model = ChatListModel(repository, archived, viewModelScope)
}

/**
 * Folder ids belong to one Telegram account, and the server does not say which
 * (Archive-TG issue 719), so two accounts can list the same id. The
 * server answers a folder id with the chats of every folder that has it, so
 * those folders are one filter: one menu entry named after all of them, with
 * no count, since their chats can overlap.
 */
internal fun List<Folder>.sharedIdsCombined(): List<Folder> =
    groupBy(Folder::id).values.map { same ->
        if (same.size == 1) same.single()
        else Folder(
            id = same.first().id,
            // Each member shows its title, or its emoticon when it has none, so no member goes missing.
            title = same.mapNotNull { (it.title?.trim()?.ifEmpty { null }) ?: it.emoticon?.trim()?.ifEmpty { null } }
                .distinct().joinToString(" + ").ifEmpty { null },
            emoticon = null,
            sortOrder = same.mapNotNull(Folder::sortOrder).minOrNull(),
            chatCount = null,
        )
    }
