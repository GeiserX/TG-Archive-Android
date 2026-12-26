package io.github.geiserx.tgarchive.feature.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.media.key
import io.github.geiserx.tgarchive.media.sameItem

/**
 * The items the open viewer shows, kept above the thread (docs/DESIGN.md
 * "Shared Kotlin contracts"): only ref, message ID and key travel in the
 * route, and the whole media rows stay here in memory.
 *
 * The thread calls [open] with the tapped item and the media items around it,
 * then navigates to the viewer route. The viewer finds them again with
 * [items]. After process death the memory is empty, so the viewer closes
 * instead of guessing. One instance per session: the shell drops it with the session.
 */
class ViewerTargets {
    /** The items to swipe through and the one on screen. */
    data class Items(val all: List<MediaTarget>, val selected: MediaTarget)

    private var opened by mutableStateOf<Items?>(null)

    /** Grows each time the viewer closes: the thread under it then tries its failed pictures again. */
    var closed by mutableIntStateOf(0)
        private set

    /** Remember [selected] and its neighbours (in thread order, [selected] among them) for the viewer route. */
    fun open(selected: MediaTarget, neighbours: List<MediaTarget> = listOf(selected)) {
        val viewable = neighbours.filter { it.isViewable() }.distinctBy { Triple(it.ref, it.messageId, it.key) }
        val all = if (viewable.any { it.sameItem(selected) }) viewable else listOf(selected)
        opened = Items(all, selected)
    }

    /** The items for a viewer route, or null when they are no longer known. */
    fun items(ref: String, messageId: Long, key: String): Items? =
        opened?.takeIf { items -> items.all.any { it.ref == ref && it.messageId == messageId && it.key == key } }

    /** The user swiped to [target]: a recreated viewer opens there. */
    fun select(target: MediaTarget) {
        val now = opened ?: return
        now.all.firstOrNull { it.sameItem(target) }?.let { opened = now.copy(selected = it) }
    }

    fun close() {
        opened = null
        closed++
    }

    companion object {
        private val viewerTypes = setOf("photo", "video", "animation", "video_note")

        /** The kinds the full-screen viewer shows; voice, audio and files play or open elsewhere. */
        fun MediaTarget.isViewable(): Boolean = media.type in viewerTypes && key != null
    }
}
