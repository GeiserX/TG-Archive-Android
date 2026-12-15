package io.github.geiserx.tgarchive.feature.settings

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.message
import io.github.geiserx.tgarchive.api.model.ArchiveStats
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.session.SessionActions
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import java.io.File
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Links Settings and About open in the browser. */
object SettingsLinks {
    const val TELEGRAM_ARCHIVE = "https://github.com/GeiserX/Archive-TG"
    const val IOS_APP = "https://github.com/GeiserX/Archive-TG-iOS"
    const val PRIVACY = "https://github.com/GeiserX/Archive-TG-Android/blob/main/PRIVACY.md"
    const val SOURCE = "https://github.com/GeiserX/Archive-TG-Android"
    const val LICENSE = "https://github.com/GeiserX/Archive-TG-Android/blob/main/LICENSE"
}

object SettingsTags {
    const val SERVER = "settings.server"
    const val SIGNED_IN_AS = "settings.signedInAs"
    const val NO_DOWNLOAD = "settings.noDownload"
    const val ARCHIVE = "settings.archive"
    const val LOADING = "settings.loading"
    const val CLEAR_CACHE = "settings.clearCache"
    const val CACHE_CLEARED = "settings.clearCache.done"
    const val LANGUAGE = "settings.language."
    const val ABOUT = "settings.about"
    const val DOCS = "settings.docs"
    const val IOS = "settings.ios"
    const val PRIVACY = "settings.privacy"
    const val SOURCE = "settings.source"
    const val EXIT = "settings.exit"
    const val CONFIRM = "settings.exit.confirm"
    const val LIST = "settings.list"
}

/** Everything under the app's cache folder: media, thumbnails, staged files. Null if it cannot be read. */
suspend fun cacheSize(context: Context): Long? = withContext(Dispatchers.IO) {
    try {
        context.cacheDir.walkBottomUp().filter(File::isFile).sumOf(File::length)
    } catch (_: SecurityException) {
        null
    }
}

/**
 * The Settings tab: where the app is connected and as whom, the archive's
 * figures, the cache, the app language, links, About and the way out.
 * Lane G wires it: `SettingsScreen(session, container.sessionStore, onOpen)`.
 */
@Composable
fun SettingsScreen(
    session: Session,
    actions: SessionActions,
    onOpen: (Route) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val model: SettingsViewModel = viewModel { SettingsViewModel(session, actions) { cacheSize(context) } }
    val state by model.state.collectAsStateWithLifecycle()
    var language by remember { mutableStateOf(AppLanguage.current()) }
    SettingsContent(
        session = session,
        state = state,
        language = language,
        onRefresh = { model.load(refresh = true) },
        onRetry = model::retry,
        onClearCache = model::clearCache,
        onLanguage = {
            language = it
            AppLanguage.select(it)
        },
        onOpen = onOpen,
        onLeave = model::leave,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsContent(
    session: Session,
    state: SettingsState,
    language: String?,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onClearCache: () -> Unit,
    onLanguage: (String?) -> Unit,
    onOpen: (Route) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbar = remember { SnackbarHostState() }
    val open = rememberLinkOpener(snackbar)
    val exit = SettingsViewModel.exitAction(session)
    var confirming by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.settings_title)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            state.error?.let { ErrorBanner(it.message(), onRetry = onRetry) }
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        Modifier.widthIn(max = ArchiveDimens.formMaxWidth).fillMaxWidth().testTag(SettingsTags.LIST),
                    ) {
                        connection(session)
                        if (state.loading) {
                            item {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(32.dp).testTag(SettingsTags.LOADING))
                                }
                            }
                        }
                        state.visibleStats?.let { archive(it) }
                        storage(state, onClearCache)
                        languages(language, onLanguage)
                        section(R.string.settings_section_links)
                        item {
                            LinkRow(R.string.connect_docs, SettingsTags.DOCS) { open(SettingsLinks.TELEGRAM_ARCHIVE) }
                            LinkRow(R.string.settings_ios_app, SettingsTags.IOS) { open(SettingsLinks.IOS_APP) }
                            LinkRow(R.string.about_privacy, SettingsTags.PRIVACY) { open(SettingsLinks.PRIVACY) }
                            LinkRow(R.string.about_source, SettingsTags.SOURCE) { open(SettingsLinks.SOURCE) }
                            HorizontalDivider()
                            LinkRow(R.string.settings_about, SettingsTags.ABOUT) { onOpen(Route.About) }
                            HorizontalDivider()
                        }
                        item {
                            ListItem(
                                content = {
                                    Text(stringResource(exit.label), color = MaterialTheme.colorScheme.error)
                                },
                                trailingContent = {
                                    if (state.leaving) CircularProgressIndicator(Modifier.size(24.dp))
                                },
                                modifier = Modifier
                                    .clickable(enabled = !state.leaving, role = SemanticsRole.Button) {
                                        if (exit.confirms) confirming = true else onLeave()
                                    }
                                    .heightIn(min = ArchiveDimens.minTouchTarget)
                                    .testTag(SettingsTags.EXIT),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirming) {
        val anonymous = exit == ExitAction.DISCONNECT
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = {
                Text(stringResource(
                    if (anonymous) R.string.settings_disconnect_confirm_title else R.string.settings_sign_out_confirm_title
                ))
            },
            text = {
                Text(stringResource(
                    if (anonymous) R.string.settings_disconnect_confirm_message else R.string.settings_sign_out_confirm_message
                ))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onLeave()
                    },
                    modifier = Modifier.testTag(SettingsTags.CONFIRM),
                ) { Text(stringResource(exit.label), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

private fun LazyListScope.section(title: Int) {
    item(key = "section-$title") {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)
                .semantics { heading() },
        )
    }
}

private fun LazyListScope.connection(session: Session) {
    section(R.string.settings_section_connection)
    item {
        ListItem(
            content = { Text(stringResource(R.string.settings_server)) },
            supportingContent = {
                Text(if (session.isDemo) stringResource(R.string.demo_server) else session.host.orEmpty())
            },
            // ListItem merges its texts into one node for TalkBack, so the tag sits on the row.
            modifier = Modifier.testTag(SettingsTags.SERVER),
        )
        if (!session.isDemo) {
            val name = SettingsViewModel.accountName(session)
            val link = SettingsViewModel.shareLinkName(session.username)
            val role = if (session.role == Role.TOKEN && link != null) {
                stringResource(R.string.settings_role_token_named, link)
            } else {
                stringResource(SettingsViewModel.roleLabel(session.role))
            }
            ListItem(
                content = { Text(stringResource(R.string.settings_signed_in_as)) },
                supportingContent = {
                    Text(listOfNotNull(name, role).joinToString("\n"))
                },
                modifier = Modifier.testTag(SettingsTags.SIGNED_IN_AS),
            )
        }
        if (session.noDownload) {
            ListItem(
                content = { Text(stringResource(R.string.settings_no_download)) },
                modifier = Modifier.testTag(SettingsTags.NO_DOWNLOAD),
            )
        }
    }
}

private fun LazyListScope.archive(stats: ArchiveStats) {
    section(R.string.settings_section_archive)
    item {
        val locale = LocalLocale.current.platformLocale
        val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
        Column(Modifier.testTag(SettingsTags.ARCHIVE)) {
            stats.chats?.let { Figure(R.string.settings_stats_chats, numbers.format(it)) }
            stats.messages?.let { Figure(R.string.settings_stats_messages, numbers.format(it)) }
            stats.mediaFiles?.let { Figure(R.string.settings_stats_media, numbers.format(it)) }
            stats.lastBackupTime?.let { last ->
                val formatter = remember(locale) {
                    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                        .withLocale(locale)
                        .withZone(ZoneId.systemDefault())
                }
                Figure(R.string.settings_stats_last_backup, formatter.format(last))
            }
        }
    }
}

private fun LazyListScope.storage(state: SettingsState, onClearCache: () -> Unit) {
    section(R.string.settings_section_storage)
    item {
        val context = LocalContext.current
        ListItem(
            content = { Text(stringResource(R.string.settings_clear_cache)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.cacheBytes?.let { Text(Formatter.formatShortFileSize(context, it)) }
                    Text(stringResource(R.string.settings_clear_cache_footer))
                    // Clear Cache and sign-out reach only the app's own copies (docs/DESIGN.md "Documents and export").
                    Text(stringResource(R.string.media_saved_copy_note))
                }
            },
            trailingContent = {
                if (state.clearing) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                } else if (state.cacheCleared) {
                    Icon(
                        painterResource(R.drawable.ic_settings_check),
                        stringResource(R.string.settings_clear_cache_done),
                        Modifier.testTag(SettingsTags.CACHE_CLEARED),
                    )
                }
            },
            modifier = Modifier
                .clickable(enabled = !state.clearing, role = SemanticsRole.Button, onClick = onClearCache)
                .testTag(SettingsTags.CLEAR_CACHE),
        )
    }
}

private fun LazyListScope.languages(selected: String?, onSelect: (String?) -> Unit) {
    section(R.string.settings_language)
    item {
        Column(Modifier.selectableGroup()) {
            for (tag in AppLanguage.choices) {
                val label = tag?.let(AppLanguage::nativeName) ?: stringResource(R.string.settings_language_system)
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = ArchiveDimens.minTouchTarget)
                        .selectable(selected = tag == selected, role = SemanticsRole.RadioButton) { onSelect(tag) }
                        .padding(horizontal = 16.dp)
                        .testTag(SettingsTags.LANGUAGE + (tag ?: "system")),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = tag == selected, onClick = null)
                    Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun Figure(label: Int, value: String) {
    ListItem(
        content = { Text(stringResource(label)) },
        trailingContent = { Text(value, style = MaterialTheme.typography.bodyLarge) },
    )
}

@Composable
internal fun LinkRow(label: Int, tag: String, onClick: () -> Unit) {
    ListItem(
        content = { Text(stringResource(label), color = MaterialTheme.colorScheme.primary) },
        modifier = Modifier
            .clickable(role = SemanticsRole.Button, onClick = onClick)
            .heightIn(min = ArchiveDimens.minTouchTarget)
            .testTag(tag),
    )
}
