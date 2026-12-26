package io.github.geiserx.tgarchive.feature.thread

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.feature.thread.cells.AlbumCell
import io.github.geiserx.tgarchive.feature.thread.cells.CellContext
import io.github.geiserx.tgarchive.feature.thread.cells.LocalPictureAlpha
import io.github.geiserx.tgarchive.feature.thread.cells.MediaCell
import io.github.geiserx.tgarchive.feature.thread.cells.OverlayCapsule
import io.github.geiserx.tgarchive.feature.thread.cells.map
import io.github.geiserx.tgarchive.feature.thread.cells.unavailable
import io.github.geiserx.tgarchive.ui.shared.Avatar
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import io.github.geiserx.tgarchive.ui.theme.ArchiveShape
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme
import java.text.NumberFormat
import java.time.ZoneId
import java.util.Date

private val SenderAvatar = 34.dp

/** The free side of a message, across from its sender's. The centred lines keep it free on both sides. */
internal val RowMargin = 44.dp

@Composable
internal fun MessageRow(
    row: ThreadRow,
    context: CellContext,
    topic: Long?,
    showSenders: Boolean,
    anchor: Long?,
    onAnchor: (Long, LayoutCoordinates) -> Unit = { _, _ -> },
    onCaption: (Long, LayoutCoordinates) -> Unit = { _, _ -> },
    /** Nothing older is in the archive. */
    first: Boolean = false,
    /** How far own messages stand from the end, so that the arrow to the newest one covers none. Up to [RowMargin]. */
    aside: () -> Dp = { 0.dp },
    /** Hears the height of the message itself, without the day or the line over it. */
    onHeight: ((Int) -> Unit)? = null,
    jump: (Long) -> Unit,
) {
    if (row.hidden) return
    val message = row.lead
    val avatar = showSenders && !message.isOutgoing
    Column(
        Modifier.fillMaxWidth().padding(top = if (row.startsRun) 8.dp else 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (first) Text(
            stringResource(if (topic == null) R.string.chat_start else R.string.chat_topic_start),
            Modifier.padding(start = RowMargin, end = RowMargin, top = 8.dp, bottom = 12.dp), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (row.startsDay) {
            // As a service message, so the arrow covers no part of a long date.
            Box(Modifier.padding(horizontal = RowMargin)) {
                DayHeader(row.message.date.atZone(ZoneId.systemDefault()).toLocalDate())
            }
            Spacer(Modifier.height(8.dp))
        }
        val shape = bubbleShape(message.isOutgoing, row.startsRun, row.endsRun)
        // An album's pictures carry their own tags and outline.
        val highlight = row.album.isEmpty() && anchor == message.id
        val tag = if (row.album.isEmpty()) Modifier.testTag("message.${message.id}").semantics { selected = highlight }
        else Modifier
        val outline = if (highlight) {
            Modifier.border(2.dp, ArchiveTheme.colors.anchorStroke, if (message.service) ArchiveShape.capsule else shape)
        } else Modifier
        val measured = if (onHeight != null) Modifier.onSizeChanged { onHeight(it.height) } else Modifier
        if (message.service) {
            // Both sides stay free, so the arrow covers none, and a long one keeps its lines when the arrow comes.
            Box(measured.padding(horizontal = RowMargin).then(tag).then(outline)) { ServiceRow(message) }
        } else {
            Row(
                // Moved, not made narrower, so no line breaks elsewhere and no message moves up or down. Read as the
                // row is placed: the arrow then never shows a frame before the room is there.
                if (message.isOutgoing) measured.fillMaxWidth().padding(start = RowMargin).offset { IntOffset(-aside().roundToPx(), 0) }
                else measured.fillMaxWidth().padding(end = RowMargin),
                horizontalArrangement = if (message.isOutgoing) Arrangement.End else Arrangement.Start,
            ) {
                if (avatar) {
                    if (row.startsRun) Avatar(
                        ref = context.ref, title = message.sender.orEmpty(), messageId = message.id,
                        enabled = !message.senderAvatarUrl.isNullOrBlank(),
                        modifier = Modifier.size(SenderAvatar),
                        seed = message.senderId?.toString() ?: message.sender.orEmpty(),
                    ) else Spacer(Modifier.width(SenderAvatar))
                    Spacer(Modifier.width(6.dp))
                }
                MessageBubble(
                    message, row.album, context, topic, avatar && row.startsRun, anchor, onAnchor, onCaption, jump,
                    shape = shape,
                    modifier = tag.widthIn(max = ArchiveDimens.bubbleMaxWidth).then(outline),
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(
    message: Message,
    album: List<Message>,
    context: CellContext,
    topic: Long?,
    showSender: Boolean,
    anchor: Long?,
    onAnchor: (Long, LayoutCoordinates) -> Unit,
    onCaption: (Long, LayoutCoordinates) -> Unit,
    jump: (Long) -> Unit,
    shape: Shape,
    modifier: Modifier,
) {
    val content = remember(message) { message.content() }
    val quote = remember(message, topic) { message.quote(topic) }
    val forwarded = message.rawData?.forwardFromName.nonBlank()
    val text = message.text?.takeIf(String::isNotBlank)
    val preview = remember(message) { message.linkPreview() }
    val reactions = message.reactions.orEmpty().any { it.count > 0 } || message.takenBack > 0
    val footer: @Composable () -> Unit = { MessageFooter(message) }
    val onPicture: @Composable () -> Unit = { OverlayCapsule { MessageFooter(message, Color.White) } }
    // A deleted message is quieter, but its words, marks and time stay readable.
    val color = if (message.isDeleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    // Only the picture fades: the time over it needs its full contrast.
    val pictureAlpha = if (message.isDeleted) 0.6f else 1f

    if (text == null && quote == null && forwarded == null &&
        (content is MessageContent.Sticker || content is MessageContent.VideoNote)
    ) {
        // Stands on the thread itself, without a bubble.
        Column(modifier, horizontalAlignment = if (message.isOutgoing) Alignment.End else Alignment.Start) {
            if (showSender) Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) { SenderHeader(message) }
            CompositionLocalProvider(LocalPictureAlpha provides pictureAlpha) {
                MediaCell(content, message.id, context, Modifier, onPicture)
            }
            if (reactions) FlowWithFooter(null, Modifier.padding(top = 4.dp)) { ReactionChips(message, context, onThread = true) }
        }
        return
    }
    val after = text != null || reactions
    CompositionLocalProvider(LocalContentColor provides color, LocalPictureAlpha provides pictureAlpha) {
        val fill = if (message.isOutgoing) ArchiveTheme.colors.bubbleOutgoing else ArchiveTheme.colors.bubbleIncoming
        BubbleColumn(modifier.clip(shape).background(fill)) {
            if (showSender) SenderHeader(message)
            if (forwarded != null) Text(
                stringResource(R.string.chat_forwarded_from, forwarded),
                style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (quote != null) ReplyQuote(quote, jump, Modifier.bubbleStretch())
            if (album.isNotEmpty()) {
                AlbumCell(album, context, anchor, onAnchor, Modifier.bubbleEdge(), if (after) null else onPicture)
            } else {
                val shown = message.media?.unavailable(context.noDownload) == null
                val picture = content.isPicture && shown
                val slot = when {
                    picture || content is MessageContent.Location && content.map(context) != null -> Modifier.bubbleEdge()
                    // The download button stands at the bubble's end.
                    content is MessageContent.Document -> Modifier.bubbleStretch()
                    // The box that says why a file is missing is as wide as its caption.
                    after && content.isPicture -> Modifier.bubbleStretch()
                    else -> Modifier
                }
                MediaCell(content, message.id, context, slot, if (after) null else if (picture) onPicture else footer)
            }
            if (text != null) {
                val entities = message.rawData?.entities
                val place = if (album.isNotEmpty() && anchor == message.id) {
                    Modifier.onGloballyPositioned { onCaption(message.id, it) }
                } else Modifier
                if (reactions || preview != null) Box(place) { EntityText(text, entities) }
                else TextWithFooter(footer, place) { line -> EntityText(text, entities) { line.result = it } }
            }
            if (preview != null) LinkCard(preview, Modifier.bubbleStretch())
            if (reactions) FlowWithFooter(footer) { ReactionChips(message, context) }
            // The time stands under a card. A message with nothing to show still says when it was sent.
            else if (preview != null || !after && album.isEmpty() && content == MessageContent.None) FlowWithFooter(footer) {}
        }
    }
}

/** Fills the bubble from edge to edge. */
private val MessageContent.isPicture: Boolean
    get() = this is MessageContent.Photo || this is MessageContent.Video || this is MessageContent.Animation

/** The accent bar at the start of a quote or a link card, and the room for the words beside it. */
@Composable
internal fun Modifier.quoteBar(): Modifier {
    val bar = ArchiveTheme.colors.quoteBar
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return drawBehind {
        val width = 3.dp.toPx()
        drawRect(bar, Offset(if (rtl) size.width - width else 0f, 0f), Size(width, size.height))
    }.padding(start = 11.dp, end = 10.dp, top = 5.dp, bottom = 5.dp)
}

@Composable
private fun ReplyQuote(quote: Quote, jump: (Long) -> Unit, modifier: Modifier) {
    val text = quote.text ?: stringResource(quote.label ?: R.string.preview_kind_message)
    val label = stringResource(R.string.chat_reply_to, quote.author.orEmpty(), text)
    Column(
        modifier.heightIn(min = 48.dp).clip(ArchiveShape.quote)
            .background(ArchiveTheme.colors.bubbleInset)
            .clickable(role = Role.Button) { jump(quote.id) }
            .testTag("reply.${quote.id}").semantics { contentDescription = label }
            .quoteBar(),
        verticalArrangement = Arrangement.Center,
    ) {
        quote.author?.let {
            Text(it, style = MaterialTheme.typography.titleSmall, color = ArchiveTheme.colors.insetAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReactionChips(message: Message, context: CellContext, onThread: Boolean = false) {
    val removed = message.takenBack
    val locale = LocalConfiguration.current.locales[0]
    val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val colors = ArchiveTheme.colors
    val style = MaterialTheme.typography.labelMedium
    for (chip in message.reactions.orEmpty()) {
        if (chip.count <= 0) continue
        Row(
            Modifier.background(if (onThread) colors.serviceCapsule else colors.bubbleInset, ArchiveShape.capsule)
                .padding(horizontal = 8.dp, vertical = 4.dp).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (chip.emoji.startsWith("custom_")) {
                val stand = chip.customId?.let(context.emoji)
                val label = listOfNotNull(stringResource(R.string.chat_reaction_custom), stand).joinToString(" ")
                Text(stand ?: "✨", Modifier.clearAndSetSemantics { contentDescription = label }, style = style)
            } else Text(chip.emoji, style = style)
            Text(numbers.format(chip.count), style = style)
        }
    }
    if (removed > 0) Text(
        stringResource(R.string.chat_reactions_taken_back, removed),
        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, ArchiveShape.capsule)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        style = style, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The time, after the marks for deleted, pinned and edited. */
@Composable
internal fun MessageFooter(message: Message, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val time = remember(message.date, context, configuration) {
        android.text.format.DateFormat.getTimeFormat(context).format(Date.from(message.date))
    }
    val style = MaterialTheme.typography.labelSmall.copy(color = color)
    FlowRow(
        Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (message.isDeleted) {
            Mark(R.drawable.ic_trash, null, color)
            Text(stringResource(R.string.chat_deleted), style = style)
        }
        if (message.isPinned) Mark(R.drawable.ic_topic_pin, stringResource(R.string.chat_pinned), color)
        if (message.edited) Text(stringResource(R.string.chat_edited), style = style)
        Text(time, style = style, maxLines = 1)
    }
}

@Composable
private fun Mark(@DrawableRes icon: Int, label: String?, color: Color) {
    val size = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() * 0.8f }
    Icon(painterResource(icon), label, Modifier.size(size), tint = color)
}
