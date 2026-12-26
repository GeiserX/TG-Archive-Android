package io.github.geiserx.tgarchive.feature.thread

import io.github.geiserx.tgarchive.api.model.Contact
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.api.model.Poll
import io.github.geiserx.tgarchive.api.model.RawData
import java.time.Instant

/** The attachment only. Text, including a caption, stays on the original message. */
sealed interface MessageContent {
    data object None : MessageContent
    data class Photo(val media: MessageMedia) : MessageContent
    data class Video(val media: MessageMedia) : MessageContent
    data class Animation(val media: MessageMedia) : MessageContent
    data class VideoNote(val media: MessageMedia) : MessageContent
    data class Voice(val media: MessageMedia) : MessageContent
    data class Audio(val media: MessageMedia) : MessageContent
    data class Document(val media: MessageMedia) : MessageContent
    data class Sticker(val media: MessageMedia, val emoji: String?) : MessageContent
    /** For a live location, [at] is when it was there, if the archive knows, and [sent] when its message was sent. */
    data class Location(
        val kind: String, val raw: RawData?, val media: MessageMedia?, val at: Instant? = null, val sent: Instant? = null,
    ) : MessageContent
    data class ContactCard(val contact: Contact?) : MessageContent
    data class PollCard(val poll: Poll?) : MessageContent
    data class Unsupported(val kind: String) : MessageContent
}

internal fun String?.nonBlank() = this?.trim()?.takeIf(String::isNotEmpty)

fun Message.content(): MessageContent {
    val raw = rawData
    val file = media
    val update = snapshots?.poll?.payload
    if (file == null) return when {
        update != null || raw?.poll != null -> MessageContent.PollCard(newestPoll(raw?.poll, update))
        raw?.venue != null -> MessageContent.Location("venue", raw, null)
        raw?.geoLive != null -> MessageContent.Location("geo_live", raw, null, raw.geoLive.at, date)
        raw?.geo != null -> MessageContent.Location("geo", raw, null)
        raw?.contact != null -> MessageContent.ContactCard(raw.contact)
        else -> MessageContent.None
    }
    return when (val kind = file.type.orEmpty()) {
        "photo" -> MessageContent.Photo(file)
        "video" -> MessageContent.Video(file)
        "animation" -> MessageContent.Animation(file)
        "video_note" -> MessageContent.VideoNote(file)
        "voice" -> MessageContent.Voice(file)
        "audio" -> MessageContent.Audio(file)
        "document" -> MessageContent.Document(file)
        "sticker" -> MessageContent.Sticker(file, raw?.sticker?.emoji.nonBlank())
        "geo_live" -> MessageContent.Location(kind, raw, file, raw?.geoLive?.at, date)
        "geo", "venue" -> MessageContent.Location(kind, raw, file)
        "contact" -> MessageContent.ContactCard(raw?.contact)
        "poll" -> MessageContent.PollCard(newestPoll(raw?.poll, update))
        "webpage" -> MessageContent.None
        else -> MessageContent.Unsupported(kind)
    }
}

/** What the archive knows of a page that the text links to. */
internal data class LinkPreview(
    val site: String?,
    val title: String?,
    val description: String?,
    /** Null when a link in the text could not open it either. */
    val url: String?,
)

/** The preview of a message without an attachment, or null when there is nothing to read in it. */
internal fun Message.linkPreview(): LinkPreview? {
    if (content() != MessageContent.None) return null
    // A snapshot holds the whole newest state. Unlike a poll's, it is not completed from the first one.
    val page = snapshots?.preview?.payload ?: rawData?.webpage ?: return null
    val title = page.title.nonBlank()
    val description = page.description.nonBlank()
    if (title == null && description == null) return null
    return LinkPreview(page.siteName.nonBlank(), title, description, page.url?.let(::safeLink))
}

private fun newestPoll(raw: Poll?, update: Poll?): Poll? {
    if (update == null) return raw
    if (raw == null) return update
    return Poll(
        question = update.question ?: raw.question,
        answers = update.answers ?: raw.answers,
        closed = update.closed ?: raw.closed,
        publicVoters = update.publicVoters ?: raw.publicVoters,
        multipleChoice = update.multipleChoice ?: raw.multipleChoice,
        quiz = update.quiz ?: raw.quiz,
        results = update.results ?: raw.results,
    )
}
