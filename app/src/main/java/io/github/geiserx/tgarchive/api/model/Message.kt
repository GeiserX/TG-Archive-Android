package io.github.geiserx.tgarchive.api.model

import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class Message(
    @Serializable(with = IntegerId::class)
    @SerialName("id") val id: Long,
    @Serializable(with = Timestamp::class)
    @SerialName("date") val date: Instant,
    @SerialName("text") val text: String? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("chat_id") val chatId: Long? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("created_at") val createdAt: Instant? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("sender_id") val senderId: Long? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("sender_account_id") val senderAccountId: Long? = null,
    @SerialName("sender_name") val senderName: String? = null,
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
    @SerialName("username") val username: String? = null,
    @SerialName("sender_avatar_url") val senderAvatarUrl: String? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("sender_account_deleted_at") val senderAccountDeletedAt: Instant? = null,
    @Serializable(with = DisplayFlag::class)
    @SerialName("is_outgoing") val isOutgoing: Boolean = false,
    @Serializable(with = DisplayFlag::class)
    @SerialName("is_deleted") val isDeleted: Boolean = false,
    @Serializable(with = DisplayFlag::class)
    @SerialName("is_pinned") val isPinned: Boolean = false,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("deleted_at") val deletedAt: Instant? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("edit_date") val editDate: Instant? = null,
    @Serializable(with = DisplayFlag::class)
    @SerialName("edit_hide") val editHide: Boolean? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("version_count") val versionCount: Long? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("reply_to_msg_id") val replyToMsgId: Long? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("reply_to_top_id") val replyToTopId: Long? = null,
    @SerialName("reply_to_text") val replyToText: String? = null,
    @SerialName("reply_to_sender_name") val replyToSenderName: String? = null,
    @SerialName("reply_to_media_type") val replyToMediaType: String? = null,
    @SerialName("reply_to_media_title") val replyToMediaTitle: String? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("forward_from_id") val forwardFromId: Long? = null,
    @Serializable(with = OptionalRaw::class)
    @SerialName("raw_data") val rawData: RawData? = null,
    @Serializable(with = OptionalMedia::class)
    @SerialName("media") val media: MessageMedia? = null,
    @Serializable(with = Reactions::class)
    @SerialName("reactions") val reactions: List<Reaction>? = null,
    @Serializable(with = RemovedReactions::class)
    @SerialName("removed_reactions") val removedReactions: List<RemovedReaction>? = null,
    @Serializable(with = ReactionHistory::class)
    @SerialName("reaction_history") val reactionHistory: List<ReactionState>? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("reaction_history_omitted") val reactionHistoryOmitted: Long? = null,
    @Serializable(with = OptionalSnapshots::class)
    @SerialName("snapshots") val snapshots: Snapshots? = null,
)

@Serializable
data class MessageMedia(
    @Serializable(with = OpaqueKey::class)
    @SerialName("id") val id: String? = null,
    @SerialName("type") val type: String? = null,
    @SerialName("url") val url: String? = null,
    @SerialName("file_name") val fileName: String? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("file_size") val fileSize: Long? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @Serializable(with = CheckedInt::class)
    @SerialName("width") val width: Int? = null,
    @Serializable(with = CheckedInt::class)
    @SerialName("height") val height: Int? = null,
    @SerialName("duration") val duration: Double? = null,
    @Serializable(with = Flag::class)
    @SerialName("downloaded") val downloaded: Boolean = false,
    @SerialName("skip_reason") val skipReason: String? = null,
    @Serializable(with = Flag::class)
    @SerialName("no_download") val noDownload: Boolean? = null,
    @Serializable(with = Transcripts::class)
    @SerialName("transcripts") val transcripts: List<Transcript>? = null,
    @Serializable(with = OptionalTranscript::class)
    @SerialName("transcript") val transcript: Transcript? = null,
    @SerialName("file_path") val filePath: String? = null,
)

@Serializable
data class Transcript(
    @Serializable(with = IntegerId::class)
    @SerialName("id") val id: Long? = null,
    @SerialName("status") val status: String? = null,
    @SerialName("text") val text: String? = null,
    @SerialName("language") val language: String? = null,
    @SerialName("preset") val preset: String? = null,
    @SerialName("source") val source: String? = null,
    @SerialName("engine_name") val engineName: String? = null,
    @SerialName("engine_version") val engineVersion: String? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("requested_at") val requestedAt: Instant? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("completed_at") val completedAt: Instant? = null,
    @SerialName("confidence") val confidence: Double? = null,
    @SerialName("duration_s") val durationS: Double? = null,
    @SerialName("error") val error: String? = null,
    @SerialName("turns") val turns: JsonElement? = null,
)

@Serializable
data class Reaction(
    @SerialName("emoji") val emoji: String,
    @Serializable(with = IntegerId::class)
    @SerialName("count") val count: Long,
    @Serializable(with = IdList::class)
    @SerialName("user_ids") val userIds: List<Long>? = null,
) {
    /** The document id of a custom emoji (`custom_<id>`), or null for an ordinary one. */
    val customId: String? get() = emoji.substringAfter("custom_", "").takeIf { it.length in 1..19 && it.all { c -> c in '0'..'9' } }
}

@Serializable
data class CustomEmoji(
    /** The ordinary emoji it stands for. */
    @SerialName("alt") val alt: String? = null,
)

@Serializable
data class RemovedReaction(
    @SerialName("emoji") val emoji: String,
    @Serializable(with = IntegerId::class)
    @SerialName("count") val count: Long,
    @Serializable(with = IntegerId::class)
    @SerialName("count_before") val countBefore: Long? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("removed_at") val removedAt: Instant? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("back_at") val backAt: Instant? = null,
)

@Serializable
data class ReactionState(
    @SerialName("emoji") val emoji: String,
    @Serializable(with = IntegerId::class)
    @SerialName("count") val count: Long,
    @Serializable(with = IntegerId::class)
    @SerialName("previous_count") val previousCount: Long? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("observed_at") val observedAt: Instant? = null,
    @SerialName("source") val source: String? = null,
)

@Serializable
data class Snapshots(
    @Serializable(with = OptionalPollSnapshot::class)
    @SerialName("poll") val poll: Snapshot<Poll>? = null,
    @Serializable(with = OptionalWebSnapshot::class)
    @SerialName("preview") val preview: Snapshot<Webpage>? = null,
)

@Serializable
data class Snapshot<P>(
    @SerialName("payload") val payload: P? = null,
    @Serializable(with = OptionalTimestamp::class)
    @SerialName("observed_at") val observedAt: Instant? = null,
    @SerialName("source") val source: String? = null,
    @Serializable(with = IntegerId::class)
    @SerialName("count") val count: Long? = null,
    @Serializable(with = Flag::class)
    @SerialName("differs_from_first") val differsFromFirst: Boolean? = null,
)
