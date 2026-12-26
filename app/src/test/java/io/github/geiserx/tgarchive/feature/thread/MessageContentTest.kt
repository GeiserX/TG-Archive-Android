package io.github.geiserx.tgarchive.feature.thread

import io.github.geiserx.tgarchive.api.ArchiveDecoder
import io.github.geiserx.tgarchive.api.model.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class MessageContentTest {
    private val message = Message(1, Instant.EPOCH, text = "caption", rawData = RawData(contact = Contact()))

    @Test fun mediaOverridesRawData() {
        val expected = mapOf(
            "photo" to MessageContent.Photo::class,
            "video" to MessageContent.Video::class,
            "animation" to MessageContent.Animation::class,
            "video_note" to MessageContent.VideoNote::class,
            "voice" to MessageContent.Voice::class,
            "audio" to MessageContent.Audio::class,
            "document" to MessageContent.Document::class,
            "sticker" to MessageContent.Sticker::class,
            "contact" to MessageContent.ContactCard::class,
            "poll" to MessageContent.PollCard::class,
            "webpage" to MessageContent.None::class,
        )
        for ((kind, type) in expected) {
            assertEquals(kind, type, message.copy(media = MessageMedia(type = kind)).content()::class)
        }
        for (kind in listOf("geo", "venue", "geo_live")) {
            val media = MessageMedia(type = kind)
            val sent = message.date.takeIf { kind == "geo_live" }
            assertEquals(MessageContent.Location(kind, message.rawData, media, null, sent), message.copy(media = media).content())
        }
        for (kind in listOf("dice", "game", "invoice", "story", "giveaway", "giveaway_results", "future")) {
            assertEquals(MessageContent.Unsupported(kind), message.copy(media = MessageMedia(type = kind)).content())
        }
        assertEquals(MessageContent.None, message.copy(rawData = null).content())
    }

    @Test fun aLiveLocationKeepsTheTimeOfItsLastPosition() {
        val at = Instant.parse("2026-05-04T10:15:00Z")
        val live = message.copy(rawData = RawData(geoLive = LiveLocation(1.0, 2.0, at = at)))
        assertEquals(at, (live.content() as MessageContent.Location).at)
        assertEquals(at, (live.copy(media = MessageMedia(type = "geo_live")).content() as MessageContent.Location).at)
        val untimed = message.copy(rawData = RawData(geoLive = LiveLocation(1.0, 2.0))).content() as MessageContent.Location
        assertNull("the time it was sent is not when it was there", untimed.at)
        assertEquals(message.date, untimed.sent)
    }

    @Test fun bothWireVersionsKeepStructuredMessagesWithoutFiles() {
        for (version in listOf("v9", "v10")) {
            val json = checkNotNull(javaClass.getResource("/fixtures/$version/messages.json")).readText()
            val messages = ArchiveDecoder.messages(json).messages.associateBy(Message::id)
            assertTrue(messages.getValue(29).content() is MessageContent.Voice)
            assertNotNull((messages.getValue(28).content() as MessageContent.PollCard).poll)
            assertEquals(listOf("geo", "venue", "geo_live"), listOf(27L, 26L, 25L).map {
                (messages.getValue(it).content() as MessageContent.Location).kind
            })
            assertNotNull((messages.getValue(24).content() as MessageContent.ContactCard).contact)
        }
    }

    private val first = Webpage("https://example.org/a", "Site", "Old title", "Open until 6pm")
    private val linked = message.copy(rawData = RawData(webpage = first))

    @Test fun theNewestLinkPreviewReplacesTheFirstOne() {
        assertEquals(LinkPreview("Site", "Old title", "Open until 6pm", "https://example.org/a"), linked.linkPreview())
        // The whole newest state: a title it lost does not come back.
        val newest = Webpage(url = "https://example.org/b", description = "Open until 7pm")
        val updated = linked.copy(snapshots = Snapshots(preview = Snapshot(newest)))
        assertEquals(LinkPreview(null, null, "Open until 7pm", "https://example.org/b"), updated.linkPreview())
        assertEquals(updated.linkPreview(), updated.copy(rawData = null).linkPreview())
        assertEquals("a snapshot that cannot be read", linked.linkPreview(), linked.copy(snapshots = Snapshots(preview = Snapshot(null))).linkPreview())
    }

    @Test fun anEmptyLinkPreviewIsNone() {
        assertNull(linked.copy(rawData = RawData(webpage = Webpage("https://example.org", "Site", " ", ""))).linkPreview())
        assertNull(linked.copy(snapshots = Snapshots(preview = Snapshot(Webpage()))).linkPreview())
        assertNull(message.copy(rawData = null).linkPreview())
    }

    @Test fun anAttachmentTakesThePlaceOfALinkPreview() {
        for (kind in listOf("photo", "document", "voice", "geo", "poll", "future")) {
            assertNull(kind, linked.copy(media = MessageMedia(type = kind)).linkPreview())
        }
        assertNull(linked.copy(rawData = RawData(webpage = first, poll = Poll("?"))).linkPreview())
        // The row of the preview's own picture is no attachment.
        assertNotNull(linked.copy(media = MessageMedia(type = "webpage")).linkPreview())
    }

    @Test fun aLinkPreviewOpensOnlyWhatALinkInTheTextOpens() {
        fun url(value: String?) = linked.copy(rawData = RawData(webpage = first.copy(url = value))).linkPreview()!!.url
        assertEquals("https://example.org", url("example.org"))
        for (refused in listOf(null, "", "javascript:alert(1)", "intent://x#Intent;end", "file:///etc/hosts", "https://user@example.org")) {
            assertNull(refused, url(refused))
        }
    }

    @Test fun resultOnlySnapshotKeepsOriginalQuestion() {
        val raw = Poll(question = "?", answers = listOf(PollAnswer("A")), closed = true)
        val update = Poll(results = PollResults(3), closed = false)
        val poll = message.copy(rawData = RawData(poll = raw), snapshots = Snapshots(poll = Snapshot(update)))
        assertEquals(MessageContent.PollCard(raw.copy(results = update.results, closed = false)), poll.content())
        assertEquals(MessageContent.PollCard(update), poll.copy(rawData = null).content())
    }
}
