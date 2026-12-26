package io.github.geiserx.tgarchive.feature.thread

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.geiserx.tgarchive.api.*
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.api.showingRetry
import io.github.geiserx.tgarchive.ui.navigation.Route
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal sealed interface Load {
    data class Open(val anchor: Long?, val manual: Boolean = false) : Load
    data object Older : Load
    data object Newer : Load
}

/** Only deliberate navigation changes placement. Appending a page never replays a scroll. */
internal data class Placement(val serial: Long, val anchor: Long?)

internal data class ThreadState(
    val window: MessageWindow = MessageWindow.Empty,
    val chat: Chat? = null,
    /** The topic this thread shows. */
    val topic: Topic? = null,
    val placement: Placement? = null,
    val loading: Load? = null,
    val failed: Load? = null,
    val error: ApiError? = null,
    val unavailable: Boolean = false,
    /** The ordinary emoji that each custom one stands for, by its id. */
    val emoji: Map<String, String> = emptyMap(),
) {
    val showsSenders get() = chat?.type?.let { it != "private" && it != "channel" } == true
}

internal class ThreadViewModel(
    private val repository: ArchiveRepository,
    private val route: Route.Thread,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    /** The topic as its list had it. */
    topic: Topic? = null,
) : ViewModel() {
    private val current = MutableStateFlow(ThreadState(topic = topic))
    val state = current.asStateFlow()
    private var request: Job? = null
    private var naming: Job? = null
    private val gate = Mutex()
    private val asked = mutableSetOf<String>()

    init {
        viewModelScope.launch { state.map { it.window }.distinctUntilChanged().collect { nameEmoji(it.messages) } }
    }

    /** Beside the messages, like the topic's name: a failure, or a server without this, leaves the common sign. */
    private suspend fun nameEmoji(messages: List<Message>) {
        val ids = messages.flatMap { it.reactions.orEmpty() }.mapNotNull { it.customId }
            .distinct().filter { it !in asked }
        for (some in ids.chunked(CUSTOM_EMOJI_IDS)) {
            asked += some
            val known = try {
                repository.customEmoji(some)
            } catch (e: ArchiveException) {
                // The next page asks again, unless the server is too old to know these.
                if (e.error != ApiError.NotFound) asked -= some.toSet()
                return
            }
            val named = known.mapNotNull { (id, emoji) -> emoji.alt.nonBlank()?.let { id to it } }
            current.value = current.value.copy(emoji = current.value.emoji + named)
        }
    }

    fun open(restoredTop: Long? = null) {
        if (current.value.placement == null && current.value.failed == null) {
            loadTopic()
            start(Load.Open(restoredTop ?: route.anchor, manual = restoredTop != null))
        }
    }

    fun older() {
        val now = current.value
        if (now.window.hasOlder && now.failed == null) start(Load.Older)
    }

    fun newer() {
        val now = current.value
        if (now.window.hasNewer && now.failed == null) start(Load.Newer)
    }

    fun retry() {
        val failed = current.value.failed ?: return
        loadTopic()
        start(failed, retry = true)
    }

    /** The topic's name, beside the messages: a failure costs the name only. */
    private fun loadTopic() {
        val id = route.topicId ?: return
        if (current.value.topic != null || naming?.isActive == true) return
        naming = viewModelScope.launch {
            val topic = try {
                repository.topics(route.ref).firstOrNull { it.id == id }
            } catch (_: ArchiveException) {
                null
            }
            if (!current.value.unavailable) current.value = current.value.copy(topic = topic)
        }
    }

    fun latest() = navigate(null)

    fun jumpTo(id: Long) = navigate(id)

    private fun navigate(id: Long?) {
        val now = current.value
        if (now.unavailable) return
        // A user jump supersedes a speculative edge fetch. The mutex waits for cleanup.
        request?.cancel()
        if (id != null && now.window.indexOf(id) >= 0 &&
            !(now.window.hasNewer && now.window.messages.lastOrNull()?.id == id)
        ) {
            current.value = now.placed(now.window, id).copy(loading = null, failed = null, error = null)
        } else {
            start(Load.Open(id), replace = true)
        }
    }

    private fun start(load: Load, replace: Boolean = false, retry: Boolean = false) {
        val before = current.value
        if (before.unavailable || (!replace && before.loading != null)) return
        current.value = before.copy(loading = load, failed = null, error = null)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                showingRetry(retry) { gate.withLock {
                    when (load) {
                        is Load.Open -> openWindow(load)
                        Load.Older -> {
                            val page = page(checkNotNull(before.window.older))
                            val window = withContext(worker) { before.window.prepend(page) }
                            current.value = current.value.copy(window = window)
                        }
                        Load.Newer -> {
                            val page = page(checkNotNull(before.window.newer))
                            val window = withContext(worker) { before.window.append(page) }
                            current.value = current.value.copy(window = window)
                        }
                    }
                } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ArchiveException) {
                ensureActive()
                fail(load, failure.error)
            } finally {
                // A cancelled predecessor must never clear the newer request's loading flag.
                if (request === coroutineContext.job) current.value = current.value.copy(loading = null)
            }
        }
        request?.start()
    }

    private suspend fun openWindow(load: Load.Open) = coroutineScope {
        val id = load.anchor
        val info = async { current.value.chat ?: metadata() }
        val cursor = if (id == null || id == Long.MAX_VALUE) Cursor.Newest else Cursor.BeforeId(id + 1)
        val first = page(cursor)
        var window = MessageWindow.first(first, cursor is Cursor.BeforeId)
        if (cursor is Cursor.BeforeId && window.messages.isEmpty()) {
            window = MessageWindow.first(page(Cursor.Newest), anchored = false)
        }
        val hit = id?.takeIf { window.indexOf(it) >= 0 }
        // A restored row needs the same context as a jump, without a search highlight.
        val highlight = hit.takeUnless { load.manual }
        val chat = info.await()
        ensureActive()
        if (hit != null && window.hasNewer && window.messages.last().id == hit) {
            // Without this context the hit can only sit at the bottom. On failure preserve
            // the first page and retry just the missing side.
            try {
                window = window.append(page(checkNotNull(window.newer)))
            } catch (failure: ArchiveException) {
                ensureActive()
                current.value = current.value.placed(window, highlight).copy(chat = chat)
                fail(Load.Newer, failure.error)
                return@coroutineScope
            }
        }
        ensureActive()
        current.value = current.value.placed(window, highlight).copy(chat = chat)
    }

    private fun ThreadState.placed(window: MessageWindow, hit: Long?) = copy(
        window = window,
        placement = Placement((placement?.serial ?: 0) + 1, hit),
    )

    private fun fail(load: Load, error: ApiError) {
        current.value = if (error == ApiError.NotFound) ThreadState(unavailable = true)
        else current.value.copy(failed = load, error = error)
    }

    private suspend fun metadata(): Chat? = try {
        repository.chat(route.ref)
    } catch (failure: ArchiveException) {
        if (failure.error == ApiError.SessionEnded || failure.error == ApiError.NotFound) throw failure
        null
    }

    private suspend fun page(cursor: Cursor) =
        repository.messages(route.ref, PageSize, cursor, route.topicId).also { currentCoroutineContext().ensureActive() }
}
