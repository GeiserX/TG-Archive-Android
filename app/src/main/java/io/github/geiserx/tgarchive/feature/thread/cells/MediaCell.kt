package io.github.geiserx.tgarchive.feature.thread.cells

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.media.MediaPolicy
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.feature.thread.FlowWithFooter
import io.github.geiserx.tgarchive.feature.thread.MessageContent
import io.github.geiserx.tgarchive.media.Playback
import io.github.geiserx.tgarchive.feature.thread.nonBlank
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme
import kotlin.math.roundToLong

internal class CellContext(
    val ref: String,
    val noDownload: Boolean,
    val source: (MediaRequest) -> MediaSource,
    val playback: Playback,
    val onMedia: (MediaTarget) -> Unit,
    val openingDocument: MediaTarget? = null,
    val onDocumentDismiss: (MediaTarget) -> Unit = {},
    val videoSurface: (@Composable (MediaTarget) -> Unit)? = null,
    /** Save As for a document, or null where the screen offers none. */
    val onSaveAs: ((MediaTarget) -> Unit)? = null,
    /** The ordinary emoji that a custom one stands for, by its id, once the server told. */
    val emoji: (String) -> String? = { null },
    /** Grows each time the reader comes back from the viewer. */
    val viewerClosed: () -> Int = { 0 },
)

/**
 * The attachment of message [id]. [footer] is the message's time when nothing
 * stands under the attachment: a picture lays it over its corner, a file puts
 * it on its last line.
 */
@Composable
internal fun MediaCell(
    content: MessageContent,
    id: Long,
    context: CellContext,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    fun target(file: MessageMedia) = MediaTarget(context.ref, id, file)
    when (content) {
        MessageContent.None -> Unit
        is MessageContent.Photo -> PictureCell(target(content.media), context, modifier, footer)
        is MessageContent.Video -> PictureCell(target(content.media), context, modifier, footer)
        is MessageContent.Animation -> PictureCell(target(content.media), context, modifier, footer)
        is MessageContent.VideoNote -> VideoNoteCell(target(content.media), context, modifier, footer)
        is MessageContent.Audio -> AudioCell(target(content.media), context, modifier, footer)
        is MessageContent.Voice -> VoiceCell(target(content.media), context, modifier, footer)
        is MessageContent.Document -> DocumentCell(target(content.media), context, modifier, footer)
        is MessageContent.Sticker -> StickerCell(content, context, modifier, footer)
        is MessageContent.ContactCard -> FlowWithFooter(footer, modifier) { ContactCell(content.contact) }
        is MessageContent.Location -> LocationCell(content, context, modifier, footer)
        is MessageContent.PollCard -> PollCell(content.poll, modifier, footer)
        is MessageContent.Unsupported -> UnsupportedCell(content.kind, modifier, footer)
    }
}

@StringRes
internal fun MessageMedia.unavailable(noDownload: Boolean): Int? = when (MediaPolicy.unavailable(noDownload, this)) {
    MediaPolicy.Unavailable.DOWNLOADS_OFF -> R.string.media_downloads_off
    MediaPolicy.Unavailable.TOO_LARGE -> R.string.chat_media_too_large
    MediaPolicy.Unavailable.FILTERED -> R.string.chat_media_filtered
    MediaPolicy.Unavailable.NOT_DOWNLOADED -> R.string.chat_media_not_downloaded
    null -> null
}

internal fun MessageMedia.ratio(): Float {
    val w = width ?: 0
    val h = height ?: 0
    return if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.5f, 2.2f) else 4f / 3
}

internal fun duration(seconds: Double?): String? {
    if (seconds == null || !seconds.isFinite() || seconds < 0) return null
    val total = seconds.roundToLong()
    val minutes = total / 60
    val time = if (minutes < 60) "$minutes" else "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
    return "$time:${(total % 60).toString().padStart(2, '0')}"
}

private val storagePrefix = Regex("^[0-9]+_(?=.)")
internal fun MessageMedia.displayName() = fileName.nonBlank()?.replaceFirst(storagePrefix, "")

@Composable
internal fun MediaPlaceholder(
    title: String, modifier: Modifier = Modifier, compact: Boolean = false, footer: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.widthIn(min = 240.dp).heightIn(min = if (compact) 72.dp else 120.dp)
            .background(ArchiveTheme.colors.bubbleInset, MaterialTheme.shapes.medium).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // The empty line above balances the time below, so the reason stays in the middle.
        Spacer(Modifier.height(if (footer != null) 16.dp else 0.dp))
        Text(
            title, Modifier.align(Alignment.CenterHorizontally), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.align(Alignment.End)) { footer?.invoke() }
    }
}

@StringRes
internal fun kindLabel(kind: String?): Int? = when (kind) {
    "photo" -> R.string.preview_kind_photo
    "video" -> R.string.preview_kind_video
    "video_note" -> R.string.preview_kind_video_note
    "animation" -> R.string.preview_kind_animation
    "sticker" -> R.string.preview_kind_sticker
    "voice" -> R.string.preview_kind_voice
    "audio" -> R.string.preview_kind_audio
    "document" -> R.string.preview_kind_document
    "contact" -> R.string.preview_kind_contact
    "poll" -> R.string.preview_kind_poll
    "geo" -> R.string.preview_kind_location
    "geo_live" -> R.string.preview_kind_live_location
    "venue" -> R.string.preview_kind_venue
    "webpage" -> R.string.preview_kind_link
    "dice" -> R.string.preview_kind_dice
    "game" -> R.string.preview_kind_game
    "invoice" -> R.string.preview_kind_invoice
    "story" -> R.string.preview_kind_story
    "giveaway", "giveaway_results" -> R.string.preview_kind_giveaway
    "unsupported" -> R.string.preview_kind_unsupported
    else -> null
}

@Composable
private fun UnsupportedCell(kind: String, modifier: Modifier, footer: (@Composable () -> Unit)?) {
    val label = kindLabel(kind)?.let { stringResource(it) }
    val unsupported = stringResource(R.string.preview_kind_unsupported)
    MediaPlaceholder(listOfNotNull(label, unsupported).distinct().joinToString(" · "), modifier, compact = true, footer = footer)
}
