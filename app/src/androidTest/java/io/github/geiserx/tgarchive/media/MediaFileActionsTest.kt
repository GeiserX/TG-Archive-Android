package io.github.geiserx.tgarchive.media

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.Session
import java.io.File
import java.io.InputStream
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Save As and cancel on the real main thread, with files from the test APK's assets. */
@RunWith(AndroidJUnit4::class)
class MediaFileActionsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val root = File(context.cacheDir, "media-file-actions-test")

    private val session = Session(
        generation = 1,
        repository = Proxy.newProxyInstance(
            ArchiveRepository::class.java.classLoader,
            arrayOf(ArchiveRepository::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "source" -> when (val request = args!![0]) {
                    is MediaRequest.Original -> MediaSource.Asset("media/${request.key}")
                    else -> MediaSource.Missing
                }
                "equals" -> proxy === args!![0]
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "assets"
                else -> error("file actions must not call ${method.name}")
            }
        } as ArchiveRepository,
        host = null,
        username = null,
        role = Role.ANONYMOUS,
        noDownload = false,
        isDemo = true,
    )

    // The asset key is the file name, so the original is the test APK's voice note.
    private val target = MediaTarget(
        "chat", 4, MessageMedia(id = "voice.ogg", type = "document", downloaded = true, fileName = "voice.ogg"),
    )

    private fun files(open: (String) -> InputStream = { instrumentation.context.assets.open(it) }) =
        MediaFiles(root, open, { null })

    @After fun clean() {
        scope.cancel()
        root.deleteRecursively()
    }

    private fun waitFor(condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < end) {
            var done = false
            instrumentation.runOnMainSync { done = condition() }
            if (done) return
            Thread.sleep(20)
        }
        throw AssertionError("timed out")
    }

    @Test fun anotherAppGetsTheCleanNameOfAFile() {
        // The server puts a number before the name. Only this folder is open to other apps.
        val folder = File(context.cacheDir, "${MediaIntents.DIRECTORY}/clean-name-test")
        try {
            val files = MediaFiles(folder, { instrumentation.context.assets.open(it) }, { null })
            val numbered = target.copy(media = target.media.copy(fileName = "12_budget.pdf"))
            val intent = MediaIntents.view(context, runBlocking { files.stage(session, numbered) { session } })
            assertEquals("budget.pdf", intent.getStringExtra(Intent.EXTRA_TITLE))
            assertEquals("budget.pdf", MediaIntents.name(context, checkNotNull(intent.data)))
        } finally {
            folder.deleteRecursively()
        }
    }

    // The system picker is replaced by the launch callback; this covers our side of it.
    @Test fun saveAsHandsTheStagedFileToThePickerAndACancelShowsNoError() {
        val files = files()
        val launched = CompletableDeferred<Pair<String, StagedFile>>()
        lateinit var actions: MediaFileActions
        instrumentation.runOnMainSync {
            actions = MediaFileActions(context, scope, files, { session }) { token, file ->
                launched.complete(token to file)
            }
            actions.saveAs(target)
        }
        val (token, staged) = runBlocking { withTimeout(5_000) { launched.await() } }
        assertEquals("voice.ogg", staged.displayName)
        waitFor { actions.busy == null }
        instrumentation.runOnMainSync { actions.saved(token, null) }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            assertNull(actions.message)
            assertNull(actions.busy)
        }
        // The cancelled pick was forgotten: the token opens nothing any more.
        assertNull(files.takeSave(token))
        // Nor does its staged copy stay behind in the cache (deleted off the main thread).
        waitFor { !staged.file.exists() }
    }

    @Test fun aSaveAsCopySurvivesTheScreenGoingAway() {
        val opens = AtomicInteger()
        val exporting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val files = files { path ->
            // The second read is the copy after the picker; hold it there.
            if (opens.incrementAndGet() == 2) {
                exporting.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
            instrumentation.context.assets.open(path)
        }
        val screen = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val launched = CompletableDeferred<String>()
        lateinit var actions: MediaFileActions
        instrumentation.runOnMainSync {
            actions = MediaFileActions(context, screen, files, { session }) { token, _ -> launched.complete(token) }
            actions.saveAs(target)
        }
        val token = runBlocking { withTimeout(5_000) { launched.await() } }
        val destination = File(context.cacheDir, "saved-voice.ogg").apply { delete() }
        try {
            instrumentation.runOnMainSync { actions.saved(token, Uri.fromFile(destination)) }
            assertTrue(exporting.await(5, TimeUnit.SECONDS))
            // A rotation: the screen and its scope go, a new screen comes.
            screen.cancel()
            lateinit var again: MediaFileActions
            instrumentation.runOnMainSync {
                again = MediaFileActions(context, scope, files, { session }) { _, _ -> }
                assertEquals(target, again.busy)
            }
            release.countDown()
            waitFor { again.busy == null }
            val expected = instrumentation.context.assets.open("media/voice.ogg").use { it.readBytes() }
            assertTrue(destination.readBytes().contentEquals(expected))
            instrumentation.runOnMainSync { assertNull(again.message) }
        } finally {
            release.countDown()
            destination.delete()
        }
    }

    @Test fun cancelBeforeStagingStartsClearsBusy() {
        // Dispatchers.Main queues the job, so cancel() lands before its body runs.
        val queued = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            instrumentation.runOnMainSync {
                val actions = MediaFileActions(context, queued, files(), { session }) { _, _ -> }
                actions.open(target)
                assertEquals(target, actions.busy)
                actions.cancel()
                assertNull(actions.busy)
            }
        } finally {
            queued.cancel()
        }
    }

    @Test fun cancelStopsStagingBeforeAnythingOpens() {
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val files = files { path ->
            reading.countDown()
            release.await(5, TimeUnit.SECONDS)
            instrumentation.context.assets.open(path)
        }
        var launched = false
        lateinit var actions: MediaFileActions
        instrumentation.runOnMainSync {
            actions = MediaFileActions(context, scope, files, { session }) { _, _ -> launched = true }
            actions.saveAs(target)
        }
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        instrumentation.runOnMainSync { actions.cancel() }
        release.countDown()
        waitFor { actions.busy == null }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            assertFalse(launched)
            assertNull(actions.message)
        }
    }

    @Test fun aSaveAsCancelledAfterItsCopyStagedDeletesTheCopyAtOnce() {
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val files = files { path ->
            reading.countDown()
            release.await(5, TimeUnit.SECONDS)
            instrumentation.context.assets.open(path)
        }
        // Dispatchers.Main (not immediate): the job resumes from staging only once the main thread is free.
        val queued = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        fun staged() = root.walkTopDown().filter { it.isFile && it.name == "voice.ogg" }.toList()
        var launched = false
        try {
            lateinit var actions: MediaFileActions
            instrumentation.runOnMainSync {
                actions = MediaFileActions(context, queued, files, { session }) { _, _ -> launched = true }
                actions.saveAs(target)
            }
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                // Hold the main thread until the copy is staged, then cancel before the job resumes.
                release.countDown()
                val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (staged().isEmpty() && System.nanoTime() < end) Thread.sleep(10)
                assertEquals(1, staged().size)
                actions.cancel()
            }
            // Deleted off the main thread, without waiting for a later trim.
            waitFor { staged().isEmpty() }
            assertFalse(launched)
        } finally {
            queued.cancel()
        }
    }
}
