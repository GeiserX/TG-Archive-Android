package io.github.geiserx.tgarchive.media

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.session.Session
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The FileProvider side of staged files: a non-exported provider scoped to
 * the staging directory (`res/xml/share_paths.xml`), and one temporary read
 * grant per content URI. The private URL and the cookie never leave the app.
 */
object MediaIntents {
    /** The staging directory inside the app's cache, matching `share_paths.xml`. */
    const val DIRECTORY = "media-files"

    /** The paths the provider exposes; lane G names it in the manifest. */
    val PATHS = R.xml.share_paths

    fun authority(context: Context) = "${context.packageName}.media"

    /** The app's staged files, under its private cache; [live] reads the active session. */
    fun files(context: Context, live: () -> Session?): MediaFiles {
        val app = context.applicationContext
        return MediaFiles(
            root = File(app.cacheDir, DIRECTORY),
            assets = { path -> app.assets.open(path) },
            byExtension = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
            live = live,
        )
    }

    fun uri(context: Context, file: StagedFile): Uri = FileProvider.getUriForFile(context, authority(context), file.file)

    /** Opens a document in an app that reads its type, under the name it was sent with. */
    fun view(context: Context, file: StagedFile): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri(context, file), file.mimeType)
            .putExtra(Intent.EXTRA_TITLE, file.displayName)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** The system share sheet, with the file's name and preview. */
    fun share(context: Context, file: StagedFile): Intent {
        val uri = uri(context, file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(file.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TITLE, file.displayName)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newUri(context.contentResolver, file.displayName, uri)
        return Intent.createChooser(send, null)
    }

    /** The name of a saved document as its provider shows it. */
    fun name(context: Context, destination: Uri): String? =
        context.contentResolver.query(destination, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    /** Deletes a document the Save As picker created, when nothing may be written to it. */
    fun discard(context: Context, destination: Uri) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, destination)
        } catch (_: Exception) {
            // Best effort: the provider may not allow deletion, or the document is already gone.
        }
    }
}

/** Save As: the system's create-document screen, with the file's own name and type. */
class SaveAsDocument : ActivityResultContract<StagedFile, Uri?>() {
    override fun createIntent(context: Context, input: StagedFile): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.mimeType)
            .putExtra(Intent.EXTRA_TITLE, input.displayName)

    /** Only a confirmed pick names a place to write. */
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

/**
 * Open, Share and Save As for one session's media, for a thread's document
 * cells and the viewer's Share button. Staging shows as [busy]; a failure
 * shows as [message] until [dismissMessage]. Picking no app or cancelling the
 * picker is not an error.
 *
 * Save As stages the file (so a refusal shows before the picker), then
 * opens the system picker. When the picker returns, the copy runs only if
 * the same session still may download the item: [MediaFiles.export] fetches
 * the original again and is cancelled with every other transfer on sign-out.
 */
@Stable
class MediaFileActions internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val files: MediaFiles,
    private val session: () -> Session?,
    private val launchSave: (token: String, file: StagedFile) -> Unit,
) {
    // The item this screen is staging.
    private var staging by mutableStateOf<MediaTarget?>(null)

    // A Save As copy of this session, which may have started on an earlier screen.
    private val export: ExportStatus?
        get() = files.exporting?.takeIf { it.generation == session()?.generation }

    /** The item being staged or copied, or null. */
    val busy: MediaTarget?
        get() = staging ?: export?.takeIf { it.notice == null }?.target

    /** The failure to show, or null. It lives in [files], so every screen of the session shows it. */
    val message: FileFailure?
        get() = files.failure(session()?.generation)

    private var job: Job? = null


    fun open(target: MediaTarget) = stageThen(target) { file ->
        context.startActivity(MediaIntents.view(context, file).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun share(target: MediaTarget) = stageThen(target) { file ->
        context.startActivity(MediaIntents.share(context, file).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Does nothing while a Save As copy runs: one at a time, so its result always shows. */
    fun saveAs(target: MediaTarget) {
        if (!files.exportBusy) saveAsNow(target)
    }

    private fun saveAsNow(target: MediaTarget) = stageThen(target, own = true) { file ->
        val active = session() ?: throw MediaFileException(FileFailure.SESSION_ENDED)
        val token = files.holdSave(active.generation, target, file.file)
        try {
            launchSave(token, file)
        } catch (e: RuntimeException) {
            files.dropSave(token)
            throw e
        }
    }

    fun dismissMessage() = files.dismissFailure()

    /**
     * Stops the Open, Share or Save As still staging its file, as when its
     * document cell scrolls away. Nothing opens and no failure shows. A Save
     * As copy the picker already started keeps going.
     */
    fun cancel() {
        job?.cancel()
        job = null
        // A job cancelled before its body ran never reaches its finally block.
        staging = null
    }

    /**
     * The picker returned [destination] (null when cancelled) for the Save
     * As [token] names. A save that is gone (process death, sign-out, Clear
     * Cache) writes nothing, and the document the picker created is deleted.
     */
    internal fun saved(token: String?, destination: Uri?) {
        if (destination == null) {
            files.dropSave(token)
            return
        }
        val save = files.takeSave(token)
        // The copy outlives this screen, so it holds the application, never the activity.
        val app = context.applicationContext
        if (save == null) {
            files.detached { MediaIntents.discard(app, destination) }
            return
        }
        files.dismissFailures()
        files.startExport(
            save = save,
            current = session,
            output = { app.contentResolver.openOutputStream(destination) },
            discard = { MediaIntents.discard(app, destination) },
            name = { MediaIntents.name(app, destination) },
        )
    }

    private fun stageThen(target: MediaTarget, own: Boolean = false, action: (StagedFile) -> Unit) {
        val active = session() ?: return
        job?.cancel()
        files.dismissFailures()
        staging = target
        job = scope.launch {
            // A Save As copy the picker does not hold yet: a cancel or an ended session deletes it here.
            var loose: StagedFile? = null
            // A job cancelled meanwhile (its cell left the screen) shows nothing.
            fun fail(failure: FileFailure) {
                if (isActive) files.fail(active.generation, failure)
            }
            try {
                val file = files.stage(active, target, own, onStaged = { if (own) loose = it }, current = session)
                action(file)
                loose = null
            } catch (e: MediaFileException) {
                fail(e.failure)
            } catch (_: ActivityNotFoundException) {
                fail(FileFailure.NO_APP)
            } catch (_: IllegalArgumentException) {
                // The provider is not declared, or the file left its directory.
                fail(FileFailure.FAILED)
            } finally {
                loose?.let { files.discard(it.file) }
                if (staging == target) staging = null
            }
        }
    }
}

/** File actions for [session]'s media, bound to this screen's lifetime. */
@Composable
fun rememberMediaFileActions(session: Session?, files: MediaFiles): MediaFileActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(session)
    // The picker can outlive a rotation. Only an opaque token is saved; the
    // item and its session stay in [files]' memory, so after process death
    // or sign-out the token finds nothing.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val holder = remember { arrayOfNulls<MediaFileActions>(1) }
    val launcher = rememberLauncherForActivityResult(SaveAsDocument()) { destination ->
        val token = pending
        pending = null
        holder[0]?.saved(token, destination)
    }
    val actions = remember(context, scope, files) {
        MediaFileActions(context, scope, files, { current }) { token, file ->
            pending = token
            launcher.launch(file)
        }
    }
    holder[0] = actions
    return actions
}

/** A file failure as the user reads it. */
@Composable
fun FileFailure.text(): String = stringResource(
    when (this) {
        FileFailure.DOWNLOADS_OFF -> R.string.media_downloads_off
        FileFailure.MISSING -> R.string.chat_file_missing
        FileFailure.SESSION_ENDED -> R.string.api_error_unauthorized
        FileFailure.NO_APP -> R.string.media_no_app
        FileFailure.FAILED -> R.string.media_failed
    },
)
