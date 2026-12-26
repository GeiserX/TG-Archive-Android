package io.github.geiserx.tgarchive.feature.thread.cells

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.request.maxBitmapSize
import coil3.size.Size
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.api.retryAfter
import io.github.geiserx.tgarchive.feature.thread.MessageContent
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.media.PlaybackStatus
import io.github.geiserx.tgarchive.ui.navigation.LIST_ORIGINAL_BYTES
import io.github.geiserx.tgarchive.ui.navigation.LeftForViewer
import io.github.geiserx.tgarchive.ui.navigation.ListOriginal
import io.github.geiserx.tgarchive.ui.navigation.LoadStopped
import io.github.geiserx.tgarchive.ui.navigation.LocalSessionImageLoader
import io.github.geiserx.tgarchive.ui.theme.ArchiveShape
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme
import kotlinx.coroutines.delay

/** What Coil loads for [file], or null when it may not load. Resolve opaque keys only after access checks; never use a URL from the message. */
@Composable
private fun pictureModel(file: MessageMedia, context: CellContext, thumbnail: Boolean, loader: ImageLoader?): String? =
    remember(context, file, thumbnail, loader) {
        if (loader == null || file.unavailable(context.noDownload) != null) return@remember null
        val key = file.id ?: return@remember null
        val request = if (thumbnail) MediaRequest.Thumb(context.ref, key) else MediaRequest.Original(context.ref, key)
        when (val source = context.source(request)) {
            is MediaSource.Remote -> source.url.toString()
            is MediaSource.Asset -> "file:///android_asset/${source.path.removePrefix("/")}"
            MediaSource.Missing -> null
        }
    }

private fun failureText(error: Throwable): Int = when ((error as? HttpException)?.response?.code) {
    403 -> R.string.media_downloads_off
    404 -> R.string.media_missing
    else -> if (generateSequence(error) { it.cause }.any { it is LeftForViewer }) R.string.media_open else R.string.media_failed
}

/** When the server takes the next try after [error], on `SystemClock.elapsedRealtime()`: now, or after the pause it asked for. */
private fun nextTry(error: Throwable): Long =
    SystemClock.elapsedRealtime() + (retryAfter((error as? HttpException)?.response?.headers?.get("Retry-After")) ?: 0)

/** How opaque a picture is: less in a deleted message. The words and marks over it stay solid. */
internal val LocalPictureAlpha = compositionLocalOf { 1f }

/**
 * One picture, filling its cell. With [sharpen], a photo's thumbnail shows
 * first and the original replaces it once loaded. If the original fails, the
 * thumbnail stays. A refusal (403) is final: after one for the thumbnail
 * nothing else is requested, and one for the original is always shown.
 *
 * [loading] shows until there is a picture or none is to come, once that takes
 * long enough to notice: a picture from the cache must not flicker.
 *
 * A picture that could not load tries again when the reader comes back from the viewer, but not
 * in a pause the server asked for. One that is refused or missing does not.
 *
 * An edit can replace a file under the same key. Only the URL the server
 * supplies tells, so a new one starts the picture over.
 */
@Composable
internal fun ArchivePicture(
    file: MessageMedia,
    context: CellContext,
    thumbnail: Boolean,
    scale: ContentScale = ContentScale.Crop,
    sharpen: Boolean = false,
    loading: @Composable () -> Unit = {},
    overlay: @Composable () -> Unit = {},
    fallback: @Composable (Int) -> Unit,
) = key(file.id, file.url) {
    val loader = LocalSessionImageLoader.current
    val model = pictureModel(file, context, thumbnail, loader)
    val original = if (sharpen) pictureModel(file, context, thumbnail = false, loader) else null
    // The first picture as decoded, in pixels; null until it has loaded.
    var loaded by remember(model) { mutableStateOf<IntSize?>(null) }
    var failure by remember(model) { mutableIntStateOf(0) }
    // Refused by the server, or ended by Clear Cache: the original does not load either.
    var final by remember(model) { mutableStateOf(false) }
    var originalFailure by remember(original) { mutableIntStateOf(0) }
    var originalShown by remember(original) { mutableStateOf(false) }
    var pausedUntil by remember(model) { mutableLongStateOf(0) }
    val closed = context.viewerClosed()
    var tried by remember { mutableIntStateOf(closed) }
    LaunchedEffect(closed) {
        // Not at the start: a load that failed at once must keep its answer.
        if (tried == closed) return@LaunchedEffect
        tried = closed
        if (SystemClock.elapsedRealtime() < pausedUntil) return@LaunchedEffect
        // The original can show without its thumbnail, and must not go away for it.
        if (failure == R.string.media_failed && (!originalShown || originalFailure != 0)) {
            failure = 0
            final = false
        }
        if (originalFailure == R.string.media_failed) originalFailure = 0
    }
    val problem = if (model == null || loader == null) R.string.media_missing else failure
    val refused = R.string.media_downloads_off
    val shown = loaded
    val tooBig = (file.fileSize ?: 0) > LIST_ORIGINAL_BYTES
    val sharpens = original != null && !tooBig && originalFailure == 0 && !final && (problem != 0 || shown != null)
    if (problem == 0 || sharpens) Box(Modifier.fillMaxSize().alpha(LocalPictureAlpha.current)) {
        if (problem == 0) AsyncImage(
            model = model,
            imageLoader = checkNotNull(loader),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = scale,
            onSuccess = { loaded = IntSize(it.result.image.width, it.result.image.height) },
            onError = {
                failure = failureText(it.result.throwable)
                final = failure == refused || it.result.throwable is LoadStopped
                pausedUntil = nextTry(it.result.throwable)
            },
        )
        if (sharpens) Original(checkNotNull(original), checkNotNull(loader), file, shown, scale, { originalShown = true }) {
            originalFailure = failureText(it)
            pausedUntil = maxOf(pausedUntil, nextTry(it))
        }
    }
    if (problem != 0) {
        if (!sharpens) fallback(when {
            originalFailure == refused -> refused
            // There is a file, and a tap on the picture opens it.
            problem == R.string.media_missing && original != null && (tooBig || originalFailure == R.string.media_open) -> R.string.media_open
            else -> problem
        })
    } else {
        if (originalFailure == refused) Box(Modifier.fillMaxSize().padding(6.dp)) { Badge(stringResource(refused), Modifier) }
        if (shown != null) overlay()
    }
    // Without a thumbnail the original is the first picture.
    if (shown == null && !originalShown && (problem == 0 || sharpens)) {
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(LOADING_AFTER_MS)
            slow = true
        }
        if (slow) loading()
    }
}

private const val LOADING_AFTER_MS = 300L

/** Says that a picture is on its way. The picture's own description is enough for a screen reader. */
@Composable
internal fun PictureLoading(color: Color, size: Dp = 36.dp) {
    CircularProgressIndicator(Modifier.size(size).clearAndSetSemantics { testTag = PICTURE_LOADING_TAG }, color = color)
}

internal const val PICTURE_LOADING_TAG = "picture.loading"

/** Around the play button, which stands in the middle. */
private val LOADING_AROUND_PLAY = 60.dp

/** The original over a thumbnail of [shown] pixels, unless that one already fills the cell. */
@Composable
private fun Original(
    model: String, loader: ImageLoader, file: MessageMedia, shown: IntSize?, scale: ContentScale,
    onSuccess: () -> Unit, onError: (Throwable) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stretched = shown == null || shown.width < constraints.maxWidth || shown.height < constraints.maxHeight
        val larger = shown == null || (file.width?.takeIf { it > 0 } ?: Int.MAX_VALUE) > shown.width
        if (!stretched || !larger) return@BoxWithConstraints
        val platform = LocalPlatformContext.current
        // Rounded up, so that a divider the reader drags does not start the picture over at every pixel.
        val width = constraints.maxWidth.roundUp()
        val height = constraints.maxHeight.roundUp()
        val request = remember(model, platform, width, height) {
            ImageRequest.Builder(platform).data(model).apply { extras[ListOriginal] = true }
                .size(width, height)
                // Coil decodes to cover the cell. A panorama covers it at many times
                // its width, so no side may pass twice the cell's, rounded up like the size.
                .maxBitmapSize(Size(width * 2, height * 2))
                .build()
        }
        // Coil sees no new request in a new maxBitmapSize, so a resized cell starts over here.
        key(width, height) {
            AsyncImage(
                model = request, imageLoader = loader, contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = scale, onSuccess = { onSuccess() }, onError = { onError(it.result.throwable) },
            )
        }
    }
}

private fun Int.roundUp() = (this + CELL_STEP - 1) / CELL_STEP * CELL_STEP

/** A resized cell loads its original again once a side passes a multiple of this many pixels. */
private const val CELL_STEP = 128

/** A photo, a video or an animation on its own: as wide as the bubble allows, and never taller than a phone's half. */
@Composable
internal fun PictureCell(target: MediaTarget, context: CellContext, modifier: Modifier, footer: (@Composable () -> Unit)?) {
    val file = target.media
    val reason = file.unavailable(context.noDownload)
    if (reason != null) {
        MediaPlaceholder(stringResource(reason), modifier, footer = footer)
        return
    }
    val ratio = file.ratio()
    // A picture of a few pixels stays small instead of turning into blocks.
    val full = if ((file.width ?: Int.MAX_VALUE) in 1..160 && ratio < 2) 180f else PICTURE_WIDTH
    val height = (full / ratio).coerceIn(150f, PICTURE_HEIGHT)
    val width = (height * ratio).coerceIn(minOf(full, PICTURE_MIN_WIDTH), full)
    Box(modifier.widthIn(max = width.dp).fillMaxWidth().aspectRatio(width / height)) {
        PictureTile(target, context, Modifier.fillMaxSize())
        if (footer != null) Box(Modifier.align(Alignment.BottomEnd).padding(6.dp)) { footer() }
    }
}

private const val PICTURE_WIDTH = 320f
private const val PICTURE_MIN_WIDTH = 220f
private const val PICTURE_HEIGHT = 380f

/** The picture itself, a button that opens it. Alone in a bubble, or one of an album. */
@Composable
internal fun PictureTile(target: MediaTarget, context: CellContext, modifier: Modifier) {
    val file = target.media
    val photo = file.type == "photo"
    val faded = LocalPictureAlpha.current < 1f
    val name = stringResource(when (file.type) {
        "photo" -> R.string.preview_kind_photo
        "animation" -> R.string.preview_kind_animation
        else -> R.string.preview_kind_video
    })
    Box(
        modifier.then(if (faded) Modifier else Modifier.background(PictureBackground)).clickable(role = Role.Button) { context.onMedia(target) }
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        val words = if (faded) LocalContentColor.current else Color.White
        ArchivePicture(
            file, context, thumbnail = true, sharpen = photo,
            loading = { if (photo) PictureLoading(words) else PictureLoading(words, LOADING_AROUND_PLAY) },
        ) {
            if (photo) Text(
                stringResource(it), Modifier.padding(12.dp), color = words, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!photo) {
            PlayGlyph(false)
            val badge = if (file.type == "animation") name else duration(file.duration)
            if (badge != null) Badge(badge, Modifier.align(Alignment.TopStart).padding(6.dp))
        }
    }
}

/** Behind a picture until it has loaded, in light and dark: white text on it stays readable. */
private val PictureBackground = Color(0xff262626)

/** How many pictures stand in each row of an album of [count]. */
internal fun albumRows(count: Int): List<Int> = when (count) {
    0 -> emptyList()
    1, 2 -> listOf(count)
    3 -> listOf(1, 2)
    4 -> listOf(2, 2)
    5 -> listOf(2, 3)
    7 -> listOf(2, 2, 3)
    8 -> listOf(2, 3, 3)
    10 -> listOf(2, 2, 3, 3)
    else -> List(count / 3) { 3 } + listOfNotNull((count % 3).takeIf { it > 0 })
}

/** An album as one grid. Every row fills the width, and each picture gets a share that suits its shape. */
@Composable
internal fun AlbumCell(
    album: List<Message>, context: CellContext, anchor: Long?, onAnchor: (Long, LayoutCoordinates) -> Unit,
    modifier: Modifier, footer: (@Composable () -> Unit)?,
) {
    val ratios = album.map { (it.media?.ratio() ?: 1f).coerceIn(0.7f, 1.6f) }
    Box(modifier) {
        Layout(
            content = {
                for (message in album) {
                    val media = message.media ?: continue
                    val chosen = message.id == anchor
                    PictureTile(
                        MediaTarget(context.ref, message.id, media), context,
                        Modifier.testTag("message.${message.id}").semantics { selected = chosen }.then(
                            if (chosen) Modifier.border(3.dp, ArchiveTheme.colors.anchorStroke)
                                .onGloballyPositioned { onAnchor(message.id, it) } else Modifier,
                        ),
                    )
                }
            },
        ) { tiles, constraints ->
            val gap = 2.dp.roundToPx()
            val width = minOf(constraints.maxWidth, PICTURE_WIDTH.dp.roundToPx())
            val placed = mutableListOf<Triple<Placeable, Int, Int>>()
            var next = 0
            var y = 0
            for (count in albumRows(tiles.size)) {
                val row = next until next + count
                val space = width - gap * (count - 1)
                val shares = row.map { ratios[it] }
                val least = minOf(48.dp.roundToPx(), space / count)
                val height = (space / shares.sum()).coerceIn(width * 0.28f, width * 0.75f).toInt().coerceAtLeast(48.dp.roundToPx())
                // By shape alone a tall picture between wide ones can get too narrow to tap.
                val floor = if (space * shares.min() / shares.sum() < least) least else 0
                if (y > 0) y += gap
                var x = 0
                row.forEachIndexed { i, tile ->
                    val w = if (i == count - 1) width - x else floor + ((space - floor * count) * shares[i] / shares.sum()).toInt()
                    placed += Triple(tiles[tile].measure(Constraints.fixed(w, height)), x, y)
                    x += w + gap
                }
                y += height
                next += count
            }
            layout(width, y) { for ((tile, x, top) in placed) tile.placeRelative(x, top) }
        }
        if (footer != null) Box(Modifier.align(Alignment.BottomEnd).padding(6.dp)) { footer() }
    }
}

/** Behind white words on a picture: at least 4.5:1 even over pure white. */
internal val CapsuleScrim = Color.Black.copy(alpha = 0.6f)

@Composable
internal fun OverlayCapsule(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.background(CapsuleScrim, ArchiveShape.capsule).padding(horizontal = 8.dp, vertical = 2.dp),
    ) { content() }
}

@Composable
private fun Badge(text: String, modifier: Modifier) {
    OverlayCapsule(modifier) { Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall) }
}

@Composable
private fun PlayGlyph(playing: Boolean) {
    Box(
        Modifier.size(48.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play), contentDescription = null,
            modifier = Modifier.size(28.dp), tint = Color.White,
        )
    }
}

@Composable
internal fun VideoNoteCell(target: MediaTarget, context: CellContext, modifier: Modifier, footer: (@Composable () -> Unit)?) {
    val file = target.media
    val reason = file.unavailable(context.noDownload)
    Column(modifier.widthIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (reason != null) {
            MediaPlaceholder(stringResource(reason), compact = true, footer = footer)
        } else {
            val state = playbackFor(target, context.playback)
            val playing = state?.status == PlaybackStatus.PLAYING
            val label = stringResource(R.string.preview_kind_video_note)
            val action = stringResource(if (playing) R.string.chat_pause else R.string.chat_play)
            Box(Modifier.width(220.dp)) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape)
                        .then(if (LocalPictureAlpha.current < 1f) Modifier else Modifier.background(PictureBackground))
                        .clickable(onClickLabel = action, role = Role.Button) { context.playback.toggle(target) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    if (context.videoSurface != null && (playing || state?.status == PlaybackStatus.PAUSED)) {
                        context.videoSurface(target)
                    } else {
                        val ring = if (LocalPictureAlpha.current < 1f) LocalContentColor.current else Color.White
                        ArchivePicture(file, context, thumbnail = true, loading = {
                            if (state?.status != PlaybackStatus.LOADING) PictureLoading(ring, LOADING_AROUND_PLAY)
                        }) {}
                    }
                    if (state?.status == PlaybackStatus.LOADING) CircularProgressIndicator(color = Color.White)
                    else if (!playing || context.videoSurface == null) PlayGlyph(playing)
                }
                // The circle leaves the corners of its square free.
                timeText(file, state)?.let { Badge(it, Modifier.align(Alignment.BottomStart)) }
                if (footer != null) Box(Modifier.align(Alignment.BottomEnd)) { footer() }
                IconButton({ context.onMedia(target) }, Modifier.align(Alignment.TopEnd)) {
                    Box(
                        Modifier.size(36.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_full_screen), stringResource(R.string.chat_open_full_screen),
                            tint = Color.White,
                        )
                    }
                }
            }
            PlaybackProblem(file, state?.status)
        }
        Transcript(file, context.noDownload)
    }
}

internal fun MessageMedia.drawableSticker(): Boolean {
    val name = fileName.orEmpty().lowercase()
    val mime = mimeType.orEmpty().lowercase()
    if (mime == "application/x-tgsticker" || mime == "video/webm" ||
        name.endsWith(".tgs") || name.endsWith(".webm")) return false
    return mime.startsWith("image/") || name.endsWith(".webp") || name.endsWith(".png")
}

private const val STICKER_SIDE = 172f

@Composable
internal fun StickerCell(
    sticker: MessageContent.Sticker, context: CellContext, modifier: Modifier, footer: (@Composable () -> Unit)?,
) {
    val file = sticker.media
    val reason = file.unavailable(context.noDownload)
    if (file.drawableSticker() && reason != null) {
        MediaPlaceholder(stringResource(reason), modifier, compact = true, footer = footer)
        return
    }
    val label = listOfNotNull(stringResource(R.string.preview_kind_sticker), sticker.emoji).joinToString(" ")
    val emoji: @Composable (Modifier) -> Unit = {
        Text(sticker.emoji ?: "☺", it.alpha(LocalPictureAlpha.current), fontSize = 64.sp, lineHeight = 72.sp, maxLines = 1)
    }
    if (!file.drawableSticker()) {
        // Only the emoji shows, so the time stands right under that.
        Column(modifier, horizontalAlignment = Alignment.End) {
            emoji(Modifier.clearAndSetSemantics { contentDescription = label })
            footer?.invoke()
        }
        return
    }
    val w = file.width ?: 0
    val h = file.height ?: 0
    // As wide or high as before, and the other side only as long as the sticker. The least width leaves room for the time.
    val ratio = if (w > 0 && h > 0) w.toFloat() / h else 1f
    val width = (STICKER_SIDE * ratio).coerceIn(STICKER_SIDE * 0.6f, STICKER_SIDE)
    val height = (STICKER_SIDE / ratio).coerceIn(STICKER_SIDE * 0.4f, STICKER_SIDE)
    var failed by remember(file, context) { mutableStateOf(false) }
    // At a larger font the emoji outgrows the box of the sticker and runs into the time in its corner.
    // Then the time stands under it. The picture keeps its place in the code, and so what it knows about its failure.
    val under = failed && LocalDensity.current.fontScale > 1f
    Column(modifier, horizontalAlignment = Alignment.End) {
        Box(if (under) Modifier else Modifier.size(width.dp, height.dp)) {
            Box(
                (if (under) Modifier else Modifier.fillMaxSize()).clearAndSetSemantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                // The session loader supplies AnimatedImageDecoder on API 28+.
                val color = LocalContentColor.current
                ArchivePicture(file, context, thumbnail = false, ContentScale.Fit, loading = { PictureLoading(color) }) {
                    emoji(Modifier)
                    DisposableEffect(Unit) {
                        failed = true
                        onDispose { failed = false }
                    }
                }
            }
            if (footer != null && !under) Box(Modifier.align(Alignment.BottomEnd)) { footer() }
        }
        if (under) footer?.invoke()
    }
}
