package io.github.geiserx.tgarchive.demo

import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.Cursor
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.Message
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Runs the bundled demo archive through the same tolerant models the server
 * uses, so it doubles as a fixture test: every row must decode, every chat
 * must page to its first message, and every downloadable media row must point
 * at a real bundled file.
 */
class DemoArchiveRepositoryTest {
    /** Gradle runs unit tests from the module directory. */
    private val assets = File("src/main/assets")
    private val folder = File(assets, DemoArchiveRepository.DIRECTORY)

    private val demo: DemoArchiveRepository = runBlocking {
        DemoArchiveRepository.load(
            json = { File(folder, DemoArchiveRepository.ARCHIVE_FILE).readText() },
            fileNames = { folder.list().orEmpty().toList() },
        )
    }

    private val hikers = "C9uWzfb7MCkzaP28_9kOKA"
    private val juniper = "bn9xLPViyAyVGYJEkdhCkg"
    private val makerSpace = "UtB4DrfIxOJyfIL1mRcO0w"
    private val orson = "ayAAiA_FNCO6oF9I2WnHjg"
    private val bookClub = "62CLdN3oC13zajv4KawzYw"
    private val mirela = "OSfFwN6Q8NG6o8CSFfajXg"

    private suspend fun allChats() =
        demo.chats(limit = 200).chats + demo.chats(limit = 200, archived = true).chats

    /** Pages a chat from newest to oldest the way the thread does: by date and ID. */
    private suspend fun readToTop(ref: String, pageSize: Int = 7, topicId: Long? = null): List<Message> {
        val read = mutableListOf<Message>()
        var cursor: Cursor = Cursor.Newest
        while (true) {
            val page = demo.messages(ref, pageSize, cursor, topicId)
            assertEquals(0, page.dropped)
            if (page.messages.isEmpty()) break
            read += page.messages
            val oldest = page.messages.last()
            cursor = Cursor.Before(oldest.date, oldest.id)
            if (page.messages.size < pageSize) break
        }
        return read
    }

    @Test fun noBundledPdfCarriesAnArchiveNumberInItsOwnTitle() {
        // A reader app shows this title and not the file's name.
        val files = File(assets, DemoArchiveRepository.DIRECTORY).listFiles { file -> file.extension == "pdf" }.orEmpty()
        assertTrue("there is a PDF", files.isNotEmpty())
        for (file in files) {
            val text = file.readBytes().toString(Charsets.ISO_8859_1)
            val title = text.substringAfter("/Title (").substringBefore(")").toByteArray(Charsets.ISO_8859_1).toString(Charsets.UTF_16)
            assertEquals("cabin-trip-budget", title)
        }
    }

    @Test fun everyRowDecodesWithTheServerModels() = runBlocking {
        assertEquals(0, demo.droppedRows)
        val chats = allChats()
        assertEquals(15L, demo.chats(limit = 200).total)
        assertEquals(1L, demo.archivedCount())
        assertEquals(16, chats.map { it.ref }.toSet().size)
        assertEquals(2, demo.folders().size)
        assertEquals(5, demo.topics(makerSpace).size)
        val stats = demo.stats()
        assertEquals(true, stats.showStats)
        // The totals count the bundled rows a reader can page through (docs/API.md: counts reflect access).
        assertEquals(16L, stats.chats)
        assertEquals(allChats().sumOf { chat -> readToTop(chat.ref).size }.toLong(), stats.messages)
        assertEquals(402L, stats.messages)
        assertNotNull(stats.lastBackupTime)
    }

    @Test fun everyChatPagesToItsFirstMessage() = runBlocking {
        var total = 0
        for (chat in allChats()) {
            val read = readToTop(chat.ref)
            assertTrue("${chat.ref} has messages", read.isNotEmpty())
            assertEquals("${chat.ref} has no repeats", read.size, read.map { it.id }.toSet().size)
            val order = read.zipWithNext().all { (newer, older) ->
                newer.date > older.date || (newer.date == older.date && newer.id > older.id)
            }
            assertTrue("${chat.ref} is newest first", order)
            total += read.size
        }
        assertEquals(402, total)
    }

    @Test fun cursorsMatchTheServer() = runBlocking {
        val newest = demo.messages(hikers, 50).messages
        assertEquals(50, newest.size)
        // Equal dates exist in this chat: Before must break the tie by ID, not skip rows.
        assertEquals(76, readToTop(hikers, pageSize = 3).size)

        val middle = newest[20]
        val newer = demo.messages(hikers, 5, Cursor.After(middle.id)).messages
        assertEquals(5, newer.size)
        assertTrue(newer.all { it.id > middle.id })
        assertEquals(newer.sortedByDescending { it.id }, newer)
        assertEquals(newer.minOf { it.id }, newest.filter { it.id > middle.id }.minOf { it.id })

        val byId = demo.messages(hikers, 4, Cursor.BeforeId(middle.id + 1)).messages
        assertEquals(middle.id, byId.first().id)
        assertEquals(4, byId.size)
        assertTrue(demo.messages(hikers, 10, Cursor.After(newest.first().id)).messages.isEmpty())
        assertEquals(1, demo.messages(hikers, 0).messages.size)
    }

    @Test fun topicsFilterLikeTheServerIncludingGeneral() = runBlocking {
        val topics = demo.topics(makerSpace)
        var sum = 0
        for (topic in topics) {
            val read = readToTop(makerSpace, pageSize = 4, topicId = topic.id)
            assertEquals(topic.title, topic.messageCount?.toInt(), read.size)
            sum += read.size
        }
        assertEquals(readToTop(makerSpace).size, sum)
        assertTrue(demo.topics(hikers).isEmpty())
    }

    @Test fun foldersSearchAndArchivedFilterChats() = runBlocking {
        val friends = demo.chats(folderId = 2)
        assertEquals(6, friends.chats.size)
        assertTrue(friends.chats.any { it.ref == juniper })
        assertEquals(0, demo.chats(folderId = 99).chats.size)

        val found = demo.chats(search = "HIKERS")
        assertEquals(listOf(hikers), found.chats.map { it.ref })
        assertEquals(listOf(juniper), demo.chats(search = "juniper vale").chats.map { it.ref })
        // Usernames match too, with or without @.
        assertEquals(listOf(juniper), demo.chats(search = "@juniper_vale").chats.map { it.ref })
        assertEquals(listOf(juniper), demo.chats(search = "juniper_v").chats.map { it.ref })
        assertEquals(listOf(mirela), demo.chats(search = "Mirela", archived = true).chats.map { it.ref })
        assertTrue(demo.chats(search = "Mirela").chats.isEmpty())
        assertEquals(listOf(mirela), demo.chats(search = "Mirela", archived = null).chats.map { it.ref })

        // No archived filter means both sets, like the server: 15 active plus 1 archived.
        val both = demo.chats(limit = 200, archived = null)
        assertEquals(16, both.chats.map { it.ref }.toSet().size)
        assertEquals(16L, both.total)
        assertEquals(allChats().map { it.ref }.toSet(), both.chats.map { it.ref }.toSet())
        assertEquals(15, demo.chats(limit = 200, archived = false).chats.size)
        assertEquals(listOf(mirela), demo.chats(limit = 200, archived = true).chats.map { it.ref })

        val first = demo.chats(limit = 10)
        assertTrue(first.hasMore)
        assertEquals(10, first.chats.size)
        val rest = demo.chats(limit = 10, offset = 10)
        assertFalse(rest.hasMore)
        assertEquals(5, rest.chats.size)
        assertTrue((first.chats.map { it.ref } intersect rest.chats.map { it.ref }.toSet()).isEmpty())
    }

    @Test fun searchFindsKnownMessagesNewestFirst() = runBlocking {
        val ferry = demo.search("FERRY")
        assertTrue(ferry.indexed)
        assertEquals(3, ferry.results.size)
        assertTrue(ferry.results.all { it.matchedIn == "transcript" || it.text!!.contains("ferry", ignoreCase = true) })
        val order = ferry.results.zipWithNext().all { (a, b) -> a.date > b.date || (a.date == b.date && a.id > b.id) }
        assertTrue(order)

        // Accents fold both ways, like the server's search.
        assertTrue(demo.search("cafe").results.isNotEmpty())
        assertEquals(demo.search("cafe").results, demo.search("café").results)

        val forum = demo.search("petg").results.single()
        assertEquals(makerSpace, forum.chat.ref)
        assertTrue(forum.chat.isForum)
        assertEquals("3D printing", forum.topicTitle)
        // A forum message with no topic sits in General, as on the server.
        assertEquals("General", demo.search("welcome to everyone").results.single().topicTitle)
        assertNull(demo.search("ferry").results.first().topicTitle)

        val page = demo.search("the", limit = 5)
        assertTrue(page.hasMore)
        val next = demo.search("the", limit = 5, offset = 5)
        assertTrue((page.results.map { it.chat.ref to it.id } intersect next.results.map { it.chat.ref to it.id }.toSet()).isEmpty())
        assertTrue(demo.search("").results.isEmpty())
        assertTrue(demo.search("zzzz-not-in-demo").results.isEmpty())
    }

    @Test fun searchMatchesWordPrefixesAndTranscripts() = runBlocking {
        // Word prefixes, like the server: "solder" finds "soldering", "older" finds neither it nor "folder".
        assertTrue(demo.search("solder").results.isNotEmpty())
        assertTrue(demo.search("older").results.isEmpty())
        // A voice note with no text is found by its finished transcript.
        val rolls = demo.search("cinnamon rolls").results.single()
        assertEquals("transcript", rolls.matchedIn)
        assertEquals(921L, rolls.id)
    }

    @Test fun everyDownloadableMediaRowHasItsBundledFile() = runBlocking {
        var checked = 0
        val kinds = mutableSetOf<String>()
        for (chat in allChats()) {
            for (message in readToTop(chat.ref, pageSize = 50)) {
                val media = message.media ?: continue
                val key = media.id ?: continue
                val source = demo.source(MediaRequest.Original(chat.ref, key))
                val expectsFile = media.downloaded && key != FERRY_CLIP &&
                    media.mimeType !in ANIMATED_STICKERS
                if (!expectsFile) {
                    assertEquals("$key is not bundled", MediaSource.Missing, source)
                    continue
                }
                val path = (source as? MediaSource.Asset)?.path
                    ?: throw AssertionError("$key in ${chat.ref} has no bundled file")
                assertTrue("$path exists", File(assets, path).isFile)
                val thumb = demo.source(MediaRequest.Thumb(chat.ref, key))
                if (media.type in VISUAL) {
                    val still = (thumb as? MediaSource.Asset)?.path
                    assertNotNull("$key has a preview", still)
                    assertTrue("$still exists", File(assets, still!!).isFile)
                    assertTrue("$still is a picture", still.substringAfterLast('.') in setOf("jpg", "png", "webp"))
                }
                kinds += media.type.orEmpty()
                checked++
            }
        }
        // iOS #36: every playable kind, not just photos, must resolve offline.
        assertTrue(kinds.containsAll(setOf("photo", "video", "animation", "video_note", "voice", "sticker", "document", "geo", "venue")))
        assertEquals(42, checked)
    }

    @Test fun missingFilesAvatarsAndBadRequestsResolveLocally() {
        assertEquals(MediaSource.Missing, demo.source(MediaRequest.Original(orson, FERRY_CLIP)))
        assertEquals(MediaSource.Missing, demo.source(MediaRequest.Thumb(orson, FERRY_CLIP)))
        assertEquals(MediaSource.Missing, demo.source(MediaRequest.Avatar(hikers)))
        assertEquals(MediaSource.Missing, demo.source(MediaRequest.Original("../$hikers", "1274_photo")))
        assertEquals(MediaSource.Missing, demo.source(MediaRequest.Original(hikers, "1268_sticker")))
        // A PDF has no still: Thumb must not hand a document to the image loader.
        assertEquals(MediaSource.Missing, demo.source(MediaRequest.Thumb(orson, "426_document")))
        val video = demo.source(MediaRequest.Thumb(bookClub, "203_video")) as MediaSource.Asset
        assertTrue(video.path.endsWith("203_video-thumb.jpg"))
    }

    @Test fun unknownChatsAreNotFound() = runBlocking {
        for (call in listOf<suspend () -> Unit>(
            { demo.chat("missing") },
            { demo.topics("missing") },
            { demo.messages("missing") },
        )) {
            try {
                call()
                fail("Expected NotFound")
            } catch (error: ArchiveException) {
                assertEquals(ApiError.NotFound, error.error)
            }
        }
        assertEquals("Weekend Hikers", demo.chat(hikers).title)
    }

    @Test fun unreadableBundleIsAStorageError() = runBlocking {
        for (json in listOf("", "[]", "{\"stats\": 3}", "{")) {
            try {
                DemoArchiveRepository.load(json = { json }, fileNames = { emptyList() })
                fail("Expected Storage for '$json'")
            } catch (error: ArchiveException) {
                assertEquals(ApiError.Storage, error.error)
            }
        }
    }

    private companion object {
        /** The fixture leaves this clip out on purpose; its row still says downloaded. */
        const val FERRY_CLIP = "434_video"
        val ANIMATED_STICKERS = setOf("application/x-tgsticker", "video/webm")
        val VISUAL = setOf("photo", "video", "animation", "video_note", "geo", "venue")
    }
}
