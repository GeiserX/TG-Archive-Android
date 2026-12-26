package io.github.geiserx.tgarchive.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.model.SearchResult
import io.github.geiserx.tgarchive.ui.shared.Avatar
import io.github.geiserx.tgarchive.ui.shared.displayTitle
import io.github.geiserx.tgarchive.ui.shared.relativeDate
import io.github.geiserx.tgarchive.ui.shared.showsDeletedAccountMarker
import io.github.geiserx.tgarchive.ui.shared.text
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme

/** Test tags for the Search screen. A row is `search.row.<chat ref>.<message id>`, as on iOS. */
object SearchTags {
    const val FIELD = "search.field"
    const val CLEAR = "search.clear"
    const val LIST = "search.list"
    const val START = "search.start"
    const val NO_RESULTS = "search.noResults"
    const val LOADING = "search.loading"
    const val LOADING_MORE = "search.loadingMore"
    const val LIMIT = "search.limit"
    const val NOT_INDEXED = "search.notIndexed"
    const val SNIPPET = "search.snippet"
    const val DELETED = "search.deleted"
    const val TRANSCRIPT = "search.transcript"
    const val NO_TEXT = "search.noText"
    const val ACCOUNT_DELETED = "search.accountDeleted"

    fun row(ref: String, id: Long) = "search.row.$ref.$id"
}

/** From this font scale on, the row stacks title over date and allows more lines (iOS accessibility sizes). */
private const val LARGE_FONT_SCALE = 1.5f

/**
 * One hit: the chat's avatar and title, the date, the sender (and the topic
 * in a forum), and the text with the matched words marked. Tapping it opens
 * the chat at the message.
 */
@Composable
fun SearchRow(
    hit: SearchResult,
    query: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val large = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    val title = hit.chat.displayTitle.text()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.background(ArchiveTheme.colors.selectedRow) else Modifier)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(SearchTags.row(hit.chat.ref, hit.id)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(ref = hit.chat.ref, title = title, messageId = null, enabled = hit.chat.avatarUrl != null)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (large) {
                RowTitle(title, hit, maxLines = 2)
                RowDate(hit)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f)) { RowTitle(title, hit, maxLines = 1) }
                    Spacer(Modifier.width(8.dp))
                    RowDate(hit)
                }
            }
            Byline(hit, title)
            Snippet(hit, query, maxLines = if (large) 6 else 3)
            if (hit.isDeleted) {
                Label(
                    SearchIcons.Trash, stringResource(R.string.chat_deleted),
                    MaterialTheme.typography.bodySmall, Modifier.testTag(SearchTags.DELETED),
                )
            }
        }
    }
}

@Composable
private fun RowTitle(title: String, hit: SearchResult, maxLines: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (hit.chat.showsDeletedAccountMarker) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.testTag(SearchTags.ACCOUNT_DELETED),
            ) {
                Icon(
                    SearchIcons.DeletedAccount, contentDescription = null,
                    tint = secondaryText, modifier = Modifier.size(14.dp),
                )
                Text(
                    stringResource(R.string.chat_deleted_account),
                    style = MaterialTheme.typography.labelSmall,
                    color = secondaryText,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun RowDate(hit: SearchResult) {
    Text(
        // The chat list's own date: device zone, 12- or 24-hour setting.
        text = relativeDate(hit.date),
        style = MaterialTheme.typography.bodySmall,
        color = secondaryText,
        maxLines = 1,
    )
}

/** The sender, and the topic for a forum hit. A direct chat already has the other person's name as its [title]. */
@Composable
private fun Byline(hit: SearchResult, title: String) {
    val sender = hit.senderName?.trim()?.takeIf { it.isNotEmpty() && !(hit.chat.type == "private" && it == title.trim()) }
    val topic = hit.topicTitle?.trim()?.takeIf { it.isNotEmpty() }
    if (sender == null && topic == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (sender != null) {
            Text(
                sender,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (topic != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Icon(SearchIcons.Hash, contentDescription = null, tint = secondaryText, modifier = Modifier.size(14.dp))
                Text(
                    topic,
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The text with the matched words marked. A hit found only in a voice
 * message's transcript says so, since the transcript is not part of the hit.
 */
@Composable
private fun Snippet(hit: SearchResult, query: String, maxLines: Int) {
    val text = hit.text?.trim()?.takeIf { it.isNotEmpty() }
    if (text != null) {
        val highlight = SpanStyle(
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            background = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
        )
        val annotated = remember(text, query, highlight) { highlighted(SearchSnippet.of(text, query), highlight) }
        Text(
            annotated,
            style = MaterialTheme.typography.bodyMedium,
            color = secondaryText,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(SearchTags.SNIPPET),
        )
    }
    val style = MaterialTheme.typography.bodyMedium
    if (hit.matchedIn == "transcript") {
        Label(
            SearchIcons.Waveform, stringResource(R.string.search_matched_transcript),
            style, Modifier.testTag(SearchTags.TRANSCRIPT),
        )
    } else if (text == null) {
        Label(SearchIcons.TextBubble, stringResource(R.string.search_no_text), style, Modifier.testTag(SearchTags.NO_TEXT))
    }
}

@Composable
private fun Label(icon: ImageVector, text: String, style: TextStyle, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = secondaryText, modifier = Modifier.size(16.dp))
        Text(text, style = style, color = secondaryText)
    }
}

/** The snippet with every matched word in bold, in the primary text colour, on a tint of the accent colour. */
internal fun highlighted(snippet: SearchSnippet, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    append(snippet.text)
    for (mark in snippet.marks) addStyle(style, mark.first, mark.last + 1)
}
