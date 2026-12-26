package io.github.geiserx.tgarchive.feature.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.ui.shared.Avatar
import io.github.geiserx.tgarchive.ui.shared.DeletedAccountMarker
import io.github.geiserx.tgarchive.ui.shared.PreviewLine
import io.github.geiserx.tgarchive.ui.shared.PreviewText
import io.github.geiserx.tgarchive.ui.shared.relativeDate
import io.github.geiserx.tgarchive.ui.shared.showsDeletedAccountMarker
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens

/** iOS moves to its accessibility text sizes around here; the row then stacks title and date. */
private const val LARGE_FONT_SCALE = 1.5f

/** Above and below every row: the space between rows is what separates them, not a line. */
internal val ChatRowPadding = 10.dp

/** From this window width (Material's medium class) the row's title may take two lines. */
private val WIDE_WINDOW = 600.dp

/**
 * One chat in the list, as on iOS: avatar, title (with the forum glyph and
 * the deleted-account marker), the relative date of the newest message, and
 * the preview line. At large font scales the date moves under the title and
 * the title and preview get more lines.
 *
 * TalkBack reads the row as one element; [selected] marks the chat open
 * beside the list.
 */
@Composable
fun ChatRow(chat: Chat, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val large = density.fontScale >= LARGE_FONT_SCALE
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    // Phones keep one title line as on iOS; tablets and large text allow two, so a narrow pane does not cut names.
    val titleLines = if (large || windowWidth >= WIDE_WINDOW) 2 else 1
    val title = chat.titleText()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectedRowBackground(selected)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .heightIn(min = ArchiveDimens.minTouchTarget)
            .padding(horizontal = 16.dp, vertical = ChatRowPadding)
            .testTag(ChatListTags.row(chat.ref)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(ref = chat.ref, title = title, messageId = null, enabled = chat.avatarUrl != null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val date = chat.preview?.date?.let { relativeDate(it) }
            if (large) {
                Title(chat, title, maxLines = titleLines)
                date?.let { DateText(it) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Title(chat, title, maxLines = titleLines, modifier = Modifier.weight(1f))
                    if (date != null) {
                        Spacer(Modifier.width(8.dp))
                        DateText(date)
                    }
                }
            }
            PreviewText(PreviewLine.of(chat.preview))
        }
    }
}

@Composable
private fun Title(chat: Chat, title: String, maxLines: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (chat.isForum) {
            Icon(
                painterResource(R.drawable.ic_chats_forum),
                contentDescription = stringResource(R.string.chats_forum),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            // Unweighted, so it is measured first: on a short line the marker gives way before the name.
        )
        if (chat.showsDeletedAccountMarker) {
            DeletedAccountMarker(Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
internal fun DateText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}
