package io.github.geiserx.tgarchive.feature.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.ui.shared.Avatar
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme
import java.text.NumberFormat

/** The line under a chat's name: only what the archive says about it. */
internal sealed interface ChatSubtitle {
    data object DeletedAccount : ChatSubtitle
    data class Members(val count: Long) : ChatSubtitle
    data class Subscribers(val count: Long) : ChatSubtitle
    data class Username(val name: String) : ChatSubtitle
}

/** The first of these the archive has, or null: nothing is made up. */
internal val Chat.subtitle: ChatSubtitle?
    get() {
        if (accountDeletedAt != null) return ChatSubtitle.DeletedAccount
        val count = participantsCount?.takeIf { it > 0 }
        if (count != null) when (type) {
            "channel" -> return ChatSubtitle.Subscribers(count)
            "group", "supergroup", "forum" -> return ChatSubtitle.Members(count)
        }
        val user = username.nonBlank() ?: return null
        // A chat without a name already shows its username as the title.
        return ChatSubtitle.Username(user).takeIf { keptTitle != "@$user" }
    }

@Composable
private fun ChatSubtitle.text(): String {
    val locale = LocalLocale.current.platformLocale
    val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    @Composable fun counted(plural: Int, count: Long) =
        pluralStringResource(plural, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), numbers.format(count))
    return when (this) {
        ChatSubtitle.DeletedAccount -> stringResource(R.string.chat_deleted_account)
        is ChatSubtitle.Members -> counted(R.plurals.chat_members, count)
        is ChatSubtitle.Subscribers -> counted(R.plurals.chat_subscribers, count)
        is ChatSubtitle.Username -> "@$name"
    }
}

/** Test tags of the thread's title bar. */
internal object ThreadHeaderTags {
    const val HEADER = "thread.header"
    const val SUBTITLE = "thread.subtitle"
}

/**
 * Who the thread is with: the [topic] with its group under it, or the chat.
 * Its own surface, up behind the status bar, sets it apart from the messages.
 */
@Composable
internal fun ThreadHeader(chat: Chat?, topic: String?, onBack: (() -> Unit)?) {
    val name = chat?.keptTitle
    Row(
        Modifier.fillMaxWidth().background(ArchiveTheme.colors.threadHeader)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .heightIn(min = 60.dp).padding(start = if (onBack != null) 4.dp else 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp)
            .testTag(ThreadHeaderTags.HEADER),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_chats_back), stringResource(R.string.common_back))
        }
        Spacer(Modifier.width(4.dp))
        if (chat != null) Avatar(
            ref = chat.ref, title = name.orEmpty(), messageId = null, enabled = chat.avatarUrl != null,
            modifier = Modifier.size(40.dp),
        ) else Spacer(Modifier.size(40.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp).semantics(mergeDescendants = true) { heading() }) {
            (topic ?: name)?.let {
                Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            }
            val subtitle = chat?.subtitle ?: ChatSubtitle.DeletedAccount.takeIf { chat != null && name == null }
            val under = if (topic != null) name else subtitle?.text()
            // Without words the line still takes its room: they can come after the name, which must not move for them.
            Text(
                under.orEmpty(), if (under != null) Modifier.testTag(ThreadHeaderTags.SUBTITLE) else Modifier.clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
