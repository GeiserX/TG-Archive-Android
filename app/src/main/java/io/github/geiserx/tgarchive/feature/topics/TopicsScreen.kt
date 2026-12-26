package io.github.geiserx.tgarchive.feature.topics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.feature.chats.DateText
import io.github.geiserx.tgarchive.feature.chats.selectedRowBackground
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.EmptyState
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import io.github.geiserx.tgarchive.ui.shared.displayTitle
import io.github.geiserx.tgarchive.ui.shared.exceptBottom
import io.github.geiserx.tgarchive.ui.shared.relativeDate
import io.github.geiserx.tgarchive.ui.shared.text
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import java.text.NumberFormat

/** Test tags of the topic list. */
object TopicListTags {
    const val LIST = "topics.list"
    const val LOADING = "topics.loading"
    const val EMPTY = "topics.empty"
    const val BACK = "topics.back"
    const val TITLE = "topics.title"
    const val UNAVAILABLE_OK = "topics.unavailable.ok"
    fun row(id: Long) = "topic.row.$id"
}

/** iOS moves to its accessibility text sizes around here. */
private const val LARGE_FONT_SCALE = 1.5f

/**
 * A forum chat's topics, in the list pane. Tapping a topic opens the thread
 * filtered to it: the topic ID travels on every request of that thread, so
 * no unrelated message shows. [selected] tints the topic open beside the list.
 * [onUnavailable] runs once when the forum turns out to be gone (404), so the
 * shell can load the chat lists again; the reader then leaves with OK or Back.
 * [known] is the forum as the list had it, for the title until it loads.
 * [onTopic] gets the forum, once loaded, and the topic that opens.
 */
@Composable
fun Topics(
    session: Session,
    ref: String,
    selected: Route.Thread?,
    onOpen: (Route) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onUnavailable: () -> Unit = {},
    known: Chat? = null,
    onTopic: (Chat?, Topic) -> Unit = { _, _ -> },
) {
    val viewModel = viewModel(key = "topics-${session.generation}-$ref") {
        TopicListViewModel(session.repository, ref)
    }
    TopicsContent(viewModel.model, selected, onOpen, onBack, modifier, onUnavailable, known, onTopic)
}

/** The list for [model]; split out so tests can drive it with a fake repository. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicsContent(
    model: TopicListModel,
    selected: Route.Thread?,
    onOpen: (Route) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onUnavailable: () -> Unit = {},
    known: Chat? = null,
    onTopic: (Chat?, Topic) -> Unit = { _, _ -> },
) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model, state.unavailable) { if (state.unavailable) onUnavailable() }
    if (state.unavailable) {
        AlertDialog(
            onDismissRequest = onBack,
            text = { Text(stringResource(R.string.chat_unavailable)) },
            confirmButton = {
                TextButton(onClick = onBack, modifier = Modifier.testTag(TopicListTags.UNAVAILABLE_OK)) {
                    Text(stringResource(R.string.chat_unavailable_ok))
                }
            },
        )
    }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = (state.chat ?: known?.takeIf { !state.unavailable })?.displayTitle?.text() ?: stringResource(R.string.chats_forum),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(TopicListTags.TITLE),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag(TopicListTags.BACK)) {
                        Icon(painterResource(R.drawable.ic_chats_back), stringResource(R.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        val bottom = padding.calculateBottomPadding()
        Column(Modifier.padding(padding.exceptBottom()).fillMaxSize()) {
            state.error?.let { ErrorBanner(it, onRetry = model::retry) }
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = model::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(Modifier.fillMaxSize().testTag(TopicListTags.LIST), contentPadding = PaddingValues(bottom = bottom)) {
                    items(state.topics, key = { it.id }) { topic ->
                        val route = Route.Thread(model.ref, topicId = topic.id)
                        TopicRow(
                            topic = topic,
                            selected = selected != null && selected.ref == route.ref &&
                                selected.topicId == route.topicId && selected.anchor == null,
                            onClick = {
                                onTopic(state.chat, topic)
                                onOpen(route)
                            },
                        )
                    }
                }
                if (state.topics.isEmpty() && state.error == null && !state.unavailable) {
                    if (state.loaded && !state.loading) {
                        EmptyState(
                            icon = R.drawable.ic_chats_forum,
                            title = stringResource(R.string.topics_empty),
                            modifier = Modifier.padding(bottom = bottom).testTag(TopicListTags.EMPTY),
                        )
                    } else if (!state.refreshing) {
                        Box(Modifier.fillMaxSize().padding(bottom = bottom).testTag(TopicListTags.LOADING), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }
}

/** A topic's title, or "Untitled topic". */
@Composable
internal fun Topic.titleText(): String = title?.trim()?.ifEmpty { null } ?: stringResource(R.string.topics_untitled)

/**
 * A topic, as on iOS: its emoji or a glyph in its colour, the title, a lock
 * when closed, a pin when pinned, the date of its last message, and the
 * message count. At large font scales the date moves under the title, as in
 * the chat list.
 */
@Composable
fun TopicRow(topic: Topic, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val large = density.fontScale >= LARGE_FONT_SCALE
    val iconSize = (44.dp * density.fontScale).coerceAtMost(64.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectedRowBackground(selected)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .heightIn(min = ArchiveDimens.minTouchTarget)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(TopicListTags.row(topic.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopicIcon(topic, iconSize)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val date = topic.lastMessageDate?.let { relativeDate(it) }
            if (large) {
                Title(topic, maxLines = 3)
                date?.let { DateText(it) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Title(topic, maxLines = 1, modifier = Modifier.weight(1f))
                    if (date != null) {
                        Spacer(Modifier.width(8.dp))
                        DateText(date)
                    }
                }
            }
            topic.messageCount?.let { count ->
                Text(
                    messageCount(count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Title(topic: Topic, maxLines: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = topic.titleText(),
            style = MaterialTheme.typography.titleMedium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (topic.isClosed) Mark(R.drawable.ic_topic_lock, R.string.topics_closed)
        if (topic.isPinned) Mark(R.drawable.ic_topic_pin, R.string.topics_pinned)
    }
}

/**
 * "12 messages", with the number in the reader's locale and the plural word
 * for it. The plural resource holds only the word (lane H), so the number is
 * placed before it here, which is the order in English and Spanish.
 */
@Composable
private fun messageCount(count: Long): String {
    val locale = LocalLocale.current.platformLocale
    val quantity = count.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    return pluralStringResource(R.plurals.topics_message_count, quantity,
        NumberFormat.getIntegerInstance(locale).format(count))
}

@Composable
private fun Mark(icon: Int, label: Int) {
    Icon(
        painterResource(icon),
        contentDescription = stringResource(label),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(14.dp),
    )
}

@Composable
private fun TopicIcon(topic: Topic, size: Dp) {
    val emoji = topic.iconEmoji?.trim()?.ifEmpty { null }
    Box(
        modifier = Modifier.size(size).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (emoji != null) {
            val fontSize = with(LocalDensity.current) { (size * 0.7f).toSp() }
            Text(emoji, fontSize = fontSize, maxLines = 1)
        } else {
            Box(
                Modifier.size(size).background(topicColor(topic.iconColor) ?: MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_chats_forum),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(size * 0.6f),
                )
            }
        }
    }
}

/** The topic's RGB colour, or null (the accent colour) when it has none or it is out of range. */
internal fun topicColor(rgb: Long?): Color? {
    if (rgb == null || rgb !in 0L..0xFFFFFFL) return null
    return Color(red = ((rgb shr 16) and 0xFF).toInt(), green = ((rgb shr 8) and 0xFF).toInt(), blue = (rgb and 0xFF).toInt())
}
