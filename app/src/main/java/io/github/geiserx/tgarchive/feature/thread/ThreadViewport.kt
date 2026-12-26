package io.github.geiserx.tgarchive.feature.thread

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlin.math.abs

internal fun IntSize.changedFrom(other: IntSize, density: Float): Boolean =
    width > 0 && height > 0 && (abs(width - other.width) > density || abs(height - other.height) > density)

/** Save ID and pixel offset only. The window itself stays in the route's ViewModel. */
internal class ThreadViewport(
    manual: Boolean = false,
    var top: Long? = null,
    var offset: Int = 0,
) : NestedScrollConnection {
    var manual by mutableStateOf(manual)
        private set
    val manualTop: Long? get() = if (manual) top else null
    var ready by mutableStateOf(false)
    var measured by mutableStateOf(IntSize.Zero)
    var takeover by mutableIntStateOf(0)
        private set

    /** The messages stand in their place, so they can be drawn. A resize does not hide them again. */
    val shown: Boolean get() = ready || measured != IntSize.Zero

    /** How high the newest message is, without the day over it. */
    var newest by mutableIntStateOf(0)

    /** How far the reader has moved the list, added up. */
    var dragged = 0f
        private set

    /** The list, and the album picture the thread was opened at, as last laid out. */
    var area: LayoutCoordinates? = null
    var picture: Pair<Long, LayoutCoordinates>? = null

    /** The caption of that picture, when it has one. */
    var caption: Pair<Long, LayoutCoordinates>? = null

    /**
     * How far to scroll so that picture [id] and its caption show, or 0 when
     * they do. The caption wins when both do not fit: a search finds words. One
     * taller than the screen shows from its first line.
     */
    fun toPicture(id: Long?, info: LazyListLayoutInfo): Float {
        val area = area?.takeIf { it.isAttached } ?: return 0f
        val top = info.beforeContentPadding.toFloat()
        val bottom = (info.viewportSize.height - info.afterContentPadding).toFloat()
        fun bounds(part: Pair<Long, LayoutCoordinates>?) = part?.takeIf { it.first == id && it.second.isAttached }
            ?.let { area.localBoundingBoxOf(it.second, clipBounds = false) }
        val tile = bounds(picture) ?: return 0f
        val words = bounds(caption)
        val both = if (words == null) tile else Rect(tile.left, tile.top, tile.right, words.bottom)
        val target = if (words == null || both.height <= bottom - top) both else words
        return when {
            target.top >= top && target.bottom <= bottom -> 0f
            target.height > bottom - top -> target.top - top
            else -> target.center.y - (top + bottom) / 2
        }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y != 0f) {
            if (!manual || !ready) takeover++
            manual = true
            ready = true
        }
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        dragged += consumed.y
        return Offset.Zero
    }

    companion object {
        val Saver = listSaver<ThreadViewport, Any>(
            save = { listOf(it.manual, it.top != null, it.top ?: 0L, it.offset) },
            restore = { ThreadViewport(it[0] as Boolean, if (it[1] as Boolean) it[2] as Long else null, it[3] as Int) },
        )
    }
}

/**
 * Placement is driven by navigation, measured size and the members of the
 * target's album, never by the list's scroll offset. Paging can complete an
 * album around the target, which moves it.
 */
@Composable
internal fun PlaceMessages(
    viewport: ThreadViewport,
    list: LazyListState,
    placement: Placement,
    window: MessageWindow,
    rows: ThreadRows,
) {
    HoldPlace(viewport, list, placement.anchor, rows, complete = !window.hasOlder)
    val density = LocalDensity.current.density
    val latest by rememberUpdatedState(window)
    val latestRows by rememberUpdatedState(rows)
    LaunchedEffect(list, viewport, density) {
        var handled = viewport.takeover
        fun album(): List<Long> {
            val index = placement.anchor?.let(latest::indexOf)?.takeIf { it >= 0 } ?: return emptyList()
            return latestRows.rows[latestRows.host(index)].album.map { it.id }
        }
        var placed = album()
        snapshotFlow { Triple(list.layoutInfo.viewportSize, viewport.takeover, album()) }
            .filter { (size) -> size.width > 0 && size.height > 0 }
            .collectLatest { (size, takeover, album) ->
                if (handled != takeover) {
                    handled = takeover
                    viewport.measured = size
                    viewport.ready = true
                    return@collectLatest
                }
                val manual = viewport.manual
                if (viewport.ready && !size.changedFrom(viewport.measured, density) && (manual || album == placed)) return@collectLatest
                viewport.ready = false
                // Cancel this placement on another size change and keep the original target.
                withFrameNanos { }
                do {
                    snapshotFlow { list.layoutInfo.totalItemsCount == latest.messages.size }.first { it }
                    val loaded = latest
                    val id = if (manual) viewport.top else placement.anchor
                    val index = id?.let(loaded::indexOf)?.takeIf { it >= 0 }?.let(latestRows::host)
                    val target = index ?: loaded.messages.lastIndex
                    if (manual && index != null) {
                        list.scrollToItem(index, viewport.offset)
                    } else {
                        list.place(target, loaded.messages.getOrNull(target)?.id, center = index != null)
                        // An album can be taller than the screen; its row alone does not show the picture.
                        if (index != null) {
                            withFrameNanos { }
                            list.scrollBy(viewport.toPicture(id, list.layoutInfo))
                        }
                    }
                    // Nothing holds the list until it is ready, so a page that came in meanwhile asks for another round.
                } while (loaded !== latest)
                placed = album
                viewport.measured = size
                viewport.ready = true
            }
    }
    LaunchedEffect(list, viewport, density) {
        snapshotFlow {
            val info = list.layoutInfo
            val top = info.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
            if (!viewport.ready || info.viewportSize.changedFrom(viewport.measured, density) || top == null) null
            else (top.key as? Long)?.let { it to list.firstVisibleItemScrollOffset }
        }.collect { position ->
            if (position != null) {
                viewport.top = position.first
                viewport.offset = position.second
            }
        }
    }
}

/** What stays still on the screen while the rows change. */
private class Held {
    /** The row that drew the target last, which can be another message of its album. */
    var target: Long? = null

    /** The row held through this change, and where it ended before. */
    var row: Long? = null
    var bottom = 0

    /** [ThreadViewport.dragged] at that moment. */
    var dragged = 0f

    /** Nothing older was left to load, so the first row said so. */
    var complete = false
}

/**
 * Keeps the reader's place while pages arrive: the message the thread was
 * opened at, and after a scroll the row in the middle of the screen. Any page
 * can put rows above it. A newer page goes by ID, and in a forum or an imported
 * chat a higher ID can have an older date. The list itself holds only its first
 * visible row, so rows that come in below that one push the rest away.
 *
 * The line for the start of the archive is the exception. When the last page
 * turns out empty, that line is all that comes, over the first row. A reader who
 * scrolled to the top and waits there sees it, instead of a list that looks unfinished.
 */
@Composable
private fun HoldPlace(viewport: ThreadViewport, list: LazyListState, anchor: Long?, rows: ThreadRows, complete: Boolean) {
    val held = remember(list, viewport, anchor) { Held() }
    // An effect without a coroutine runs before the new rows are laid out, so the list never draws them elsewhere.
    DisposableEffect(held, rows) {
        fun host(id: Any?) = rows.rows.indexOfFirst { it.message.id == id }.takeIf { it >= 0 }?.let(rows::host)
        val info = list.layoutInfo
        val before = info.visibleItemsInfo
        val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
        val row = if (viewport.manual) {
            // The rows of a list shorter than the screen can all stand below its middle.
            before.lastOrNull { it.offset <= middle } ?: before.firstOrNull()
        } else before.firstOrNull { it.key == held.target }
        val index = if (viewport.manual) host(row?.key) else host(anchor)
        held.target = host(anchor)?.let { rows.rows[it].message.id }
        held.row = null
        // The list is between two sizes: PlaceMessages puts this row back where it was.
        if (viewport.manual && !viewport.ready && row != null) {
            viewport.top = row.key as? Long
            viewport.offset = -row.offset
        }
        val startCame = complete && !held.complete
        held.complete = complete
        if (viewport.ready && row != null && index != null) {
            val top = before.first()
            val moved = rows.rows.indexOfFirst { it.message.id == top.key }.let { it < 0 || index - it != row.index - top.index }
            // A list shorter than the screen stands at its bottom, and would jump to the top.
            val short = top.offset > 0
            // The list keeps its first row's top at the top by itself, with the new line in it.
            val showsStart = startCame && viewport.manual && !moved && !short && !list.canScrollBackward
            // The request ends a scroll, so a moving list gets it only when it would lose its place.
            if (!showsStart && (moved || short || !list.isScrollInProgress)) {
                list.requestScrollToItem(index, -row.offset)
                held.row = rows.rows[index].message.id
                held.bottom = row.offset + row.size
                held.dragged = viewport.dragged
            }
        }
        onDispose { }
    }
    // The row grows or shrinks at its top when its day header or its sender's name comes or goes.
    LaunchedEffect(held, rows) {
        val key = held.row ?: return@LaunchedEffect
        withFrameNanos { }
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@LaunchedEffect
        // Not a scroll of its own: a finger on the list would refuse that.
        if (viewport.ready) {
            // What the reader moved it since then stays.
            val expected = held.bottom + (viewport.dragged - held.dragged)
            val _ = list.dispatchRawDelta(row.offset + row.size - expected)
        }
    }
}

/** Finds the row by its [key]: a page that arrives meanwhile can move its [index]. */
private suspend fun LazyListState.place(index: Int, key: Long?, center: Boolean) {
    if (index < 0) return
    scrollToItem(index)
    // Measure the actual row, including its day header and any variable-height caption.
    repeat(2) {
        withFrameNanos { }
        val info = layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val space = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding - row.size
        val desired = if (center) (space / 2).coerceAtLeast(0) else space
        val delta = row.offset - desired
        if (abs(delta) <= 1 || abs(scrollBy(delta.toFloat())) < 1f) return
    }
}
