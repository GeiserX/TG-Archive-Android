package io.github.geiserx.tgarchive.feature.thread.cells

import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.feature.thread.FlowWithFooter
import io.github.geiserx.tgarchive.media.MediaTarget

@DrawableRes
private fun documentIcon(mimeType: String?): Int = when (mimeType.orEmpty().substringBefore('/').lowercase()) {
    "image" -> R.drawable.ic_kind_photo
    "video" -> R.drawable.ic_kind_video
    "audio" -> R.drawable.ic_kind_audio
    else -> R.drawable.ic_kind_document
}

/** Test tags of [DocumentCell]. */
internal object DocumentCellTags {
    const val MENU = "thread.document.menu"
    const val SAVE_AS = "thread.document.saveAs"
    const val DOWNLOAD = "thread.document.download"
}

private val MinWidth = 240.dp
private val IconBox = 44.dp
private val SaveButton = 48.dp
private val Gap = 10.dp

/**
 * A file: tap opens it in another app. The download button, a long press or
 * TalkBack's actions offer Save As to a folder the reader picks, when
 * [CellContext.onSaveAs] is set.
 */
@Composable
internal fun DocumentCell(
    target: MediaTarget, context: CellContext, modifier: Modifier, footer: (@Composable () -> Unit)?,
) {
    val file = target.media
    val reason = file.unavailable(context.noDownload)
    val busy = context.openingDocument == target
    val current by rememberUpdatedState(context)
    DisposableEffect(target) {
        onDispose { if (current.openingDocument == target) current.onDocumentDismiss(target) }
    }
    val saveAs = context.onSaveAs?.takeIf { reason == null }
    val saveLabel = stringResource(R.string.media_save_as)
    var menu by remember { mutableStateOf(false) }
    val name = file.displayName() ?: stringResource(R.string.preview_kind_document)
    val nameStyle = MaterialTheme.typography.titleSmall
    // As wide as the name on one line needs, where the bubble has the room.
    val beside = IconBox + Gap + if (saveAs != null) Gap + SaveButton else 0.dp
    val width = (beside + fileNameWidth(name, nameStyle)).coerceAtLeast(MinWidth)
    Row(
        modifier.width(width).heightIn(min = 48.dp)
            .combinedClickable(
                enabled = reason == null && context.openingDocument == null,
                role = Role.Button,
                onLongClick = saveAs?.let { { menu = true } },
            ) {
                context.onMedia(target)
            }
            .semantics {
                if (saveAs != null && context.openingDocument == null) {
                    customActions = listOf(CustomAccessibilityAction(saveLabel) { saveAs(target); true })
                }
            },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap),
    ) {
        Box(
            Modifier.size(IconBox).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp))
            else Icon(
                painterResource(documentIcon(file.mimeType)), contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FileName(name, nameStyle)
            val size = file.fileSize?.takeIf { it > 0 }?.let { Formatter.formatFileSize(LocalContext.current, it) }
            FlowWithFooter(footer, Modifier.fillMaxWidth()) {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                if (size != null) Text(size, style = MaterialTheme.typography.bodySmall, color = muted)
                if (reason != null) Text(stringResource(reason), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
        if (saveAs != null) {
            IconButton({ saveAs(target) }, Modifier.size(SaveButton).testTag(DocumentCellTags.DOWNLOAD), enabled = context.openingDocument == null) {
                Icon(painterResource(R.drawable.ic_media_save), saveLabel)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.testTag(DocumentCellTags.MENU)) {
                DropdownMenuItem(
                    text = { Text(saveLabel) },
                    onClick = {
                        menu = false
                        saveAs(target)
                    },
                    modifier = Modifier.testTag(DocumentCellTags.SAVE_AS),
                )
            }
        }
    }
}
