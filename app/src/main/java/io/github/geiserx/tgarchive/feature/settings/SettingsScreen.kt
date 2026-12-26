package io.github.geiserx.tgarchive.feature.settings

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import io.github.geiserx.tgarchive.ui.shared.Group
import io.github.geiserx.tgarchive.ui.shared.GroupNote
import io.github.geiserx.tgarchive.ui.shared.GroupTitle
import io.github.geiserx.tgarchive.ui.shared.exceptBottom
import io.github.geiserx.tgarchive.ui.shared.groupRowColors
import io.github.geiserx.tgarchive.ui.theme.AppTheme
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme
import io.github.geiserx.tgarchive.ui.theme.ThemeMode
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
    const val IOS_APP = "https://github.com/GeiserX/TG-Archive-iOS"
    const val PRIVACY = "https://github.com/GeiserX/Archive-TG-Android/blob/main/PRIVACY.md"
    const val SOURCE = "https://github.com/GeiserX/Archive-TG-Android"
    const val LICENSE = "https://github.com/GeiserX/Archive-TG-Android/blob/main/LICENSE"
}

object SettingsTags {
    const val SERVER = "settings.server"
    const val SIGNED_IN_AS = "settings.signedInAs"
    const val NO_DOWNLOAD = "settings.noDownload"
    const val ARCHIVE = "settings.archive"
    const val FIGURES = "settings.figures"
    const val HIDDEN = "settings.figures.hidden"
    const val LOADING = "settings.loading"
    const val CLEAR_CACHE = "settings.clearCache"
    const val CACHE_CLEARED = "settings.clearCache.done"
    const val LANGUAGE = "settings.language."
    const val THEME = "settings.theme."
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
 * The Settings tab: where the app is connected and as whom, light or dark, the
 * app language, the cache, links, About, the way out and the archive's figures.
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
    var theme by remember { mutableStateOf(AppTheme.current(context)) }
    SettingsContent(
        session = session,
        state = state,
        language = language,
        theme = theme,
        onRefresh = { model.load(refresh = true) },
        onRetry = model::retry,
        onRetryStats = model::retryStats,
        onPullFailureShown = model::pullFailureShown,
        onClearCache = { model.clearCache() },
        onLanguage = {
            language = it
            AppLanguage.select(it)
        },
        onTheme = {
            theme = it
            AppTheme.select(context, it)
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
    theme: ThemeMode,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onRetryStats: () -> Unit,
    onClearCache: () -> Unit,
    onLanguage: (String?) -> Unit,
    onTheme: (ThemeMode) -> Unit,
    onOpen: (Route) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    onPullFailureShown: () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    val open = rememberLinkOpener(snackbar)
    // The section that says it stands at the end of the page, and the reader pulled at the top.
    state.pullFailure?.message()?.let { message ->
        val shown by rememberUpdatedState(onPullFailureShown)
        LaunchedEffect(message) {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message, duration = SnackbarDuration.Long)
            shown()
        }
    }
    val exit = SettingsViewModel.exitAction(session)
    var confirming by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = ArchiveTheme.colors.page,
        topBar = {
            // As wide as the cards and centred like them. The insets go first, as they do for the page.
            Box(
                Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Horizontal)),
                contentAlignment = Alignment.TopCenter,
            ) {
                TopAppBar(
                    title = { Text(stringResource(R.string.settings_title)) },
                    modifier = Modifier.widthIn(max = ArchiveDimens.formMaxWidth),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = ArchiveTheme.colors.page, scrolledContainerColor = ArchiveTheme.colors.page,
                    ),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding.exceptBottom()).fillMaxSize()) {
            // Figures that did not load say so in their own section, so no control moves.
            state.error?.let { ErrorBanner(it, onRetry = onRetry) }
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        Modifier.widthIn(max = ArchiveDimens.formMaxWidth).fillMaxWidth().testTag(SettingsTags.LIST),
                        contentPadding = PaddingValues(bottom = 24.dp + padding.calculateBottomPadding()),
                    ) {
                        connection(session)
                        appearance(theme, onTheme)
                        languages(language, onLanguage)
                        storage(state, onClearCache)
                        section(R.string.settings_section_links)
                        item {
                            Group {
                                LinkRow(R.string.connect_docs, SettingsTags.DOCS) { open(SettingsLinks.TELEGRAM_ARCHIVE) }
                                LinkRow(R.string.settings_ios_app, SettingsTags.IOS) { open(SettingsLinks.IOS_APP) }
                                LinkRow(R.string.about_privacy, SettingsTags.PRIVACY) { open(SettingsLinks.PRIVACY) }
                                LinkRow(R.string.about_source, SettingsTags.SOURCE) { open(SettingsLinks.SOURCE) }
                                LinkRow(R.string.settings_about, SettingsTags.ABOUT, leaves = false) { onOpen(Route.About) }
                            }
                        }
                        item {
                            Group(Modifier.padding(top = 20.dp)) { ListItem(
                                content = {
                                    Text(stringResource(exit.label), color = MaterialTheme.colorScheme.error)
                                },
                                trailingContent = {
                                    if (state.leaving) CircularProgressIndicator(Modifier.size(24.dp))
                                },
                                colors = groupRowColors(),
                                modifier = Modifier
                                    .clickable(enabled = !state.leaving, role = SemanticsRole.Button) {
                                        if (exit.confirms) confirming = true else onLeave()
                                    }
                                    .heightIn(min = ArchiveDimens.minTouchTarget)
                                    .testTag(SettingsTags.EXIT),
                            ) }
                        }
                        archive(state, onRetryStats)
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
        GroupTitle(stringResource(title))
    }
}

private fun LazyListScope.connection(session: Session) {
    section(R.string.settings_section_connection)
    item {
        Group {
            ListItem(
                content = { Text(stringResource(R.string.settings_server)) },
                supportingContent = {
                    Text(if (session.isDemo) stringResource(R.string.demo_server) else session.host.orEmpty())
                },
                colors = groupRowColors(),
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
                    colors = groupRowColors(),
                    modifier = Modifier.testTag(SettingsTags.SIGNED_IN_AS),
                )
            }
            if (session.noDownload) {
                ListItem(
                    content = { Text(stringResource(R.string.settings_no_download)) },
                    colors = groupRowColors(),
                    modifier = Modifier.testTag(SettingsTags.NO_DOWNLOAD),
                )
            }
        }
    }
}

/**
 * The archive's figures come from the server after the page shows, so they stand last: nothing under them can move.
 * What takes the place of the progress sign is never lower than it, or a reader at the end would see the page slide.
 */
private fun LazyListScope.archive(state: SettingsState, onRetry: () -> Unit) {
    section(R.string.settings_section_archive)
    item(key = "archive") {
        Column(Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(SettingsTags.FIGURES)) {
            if (state.loading) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(32.dp).testTag(SettingsTags.LOADING))
                }
            }
            state.visibleStats?.let { Figures(it) }
            if (state.statsHidden) {
                GroupNote(stringResource(R.string.settings_stats_hidden), Modifier.testTag(SettingsTags.HIDDEN))
            }
            state.statsError?.let { ErrorBanner(it, onRetry = onRetry) }
        }
    }
}

@Composable
private fun Figures(stats: ArchiveStats) {
    val locale = LocalLocale.current.platformLocale
    val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    Group(Modifier.testTag(SettingsTags.ARCHIVE)) {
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

private fun LazyListScope.storage(state: SettingsState, onClearCache: () -> Unit) {
    section(R.string.settings_section_storage)
    item {
        val context = LocalContext.current
        Group {
            ListItem(
                content = { Text(stringResource(R.string.settings_clear_cache)) },
                // The line stands empty until the size is measured, so the rows below keep their place.
                supportingContent = { Text(state.cacheBytes?.let { Formatter.formatShortFileSize(context, it) }.orEmpty()) },
                trailingContent = {
                    if (state.clearing) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    } else if (state.cacheCleared) {
                        Icon(
                            painterResource(R.drawable.ic_settings_check),
                            stringResource(R.string.settings_clear_cache_done),
                            Modifier.testTag(SettingsTags.CACHE_CLEARED),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                colors = groupRowColors(),
                modifier = Modifier
                    .clickable(enabled = !state.clearing, role = SemanticsRole.Button, onClick = onClearCache)
                    .testTag(SettingsTags.CLEAR_CACHE),
            )
        }
        GroupNote(stringResource(R.string.settings_clear_cache_footer))
        // Clear Cache and sign-out reach only the app's own copies (docs/DESIGN.md "Documents and export").
        GroupNote(stringResource(R.string.media_saved_copy_note))
    }
}

private fun LazyListScope.appearance(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    section(R.string.settings_appearance)
    item {
        Group(Modifier.selectableGroup()) {
            for (mode in ThemeMode.entries) {
                val label = stringResource(when (mode) {
                    ThemeMode.SYSTEM -> R.string.settings_language_system
                    ThemeMode.LIGHT -> R.string.settings_theme_light
                    ThemeMode.DARK -> R.string.settings_theme_dark
                })
                ChoiceRow(label, mode == selected, SettingsTags.THEME + mode.name.lowercase()) { onSelect(mode) }
            }
        }
    }
}

private fun LazyListScope.languages(selected: String?, onSelect: (String?) -> Unit) {
    section(R.string.settings_language)
    item {
        Group(Modifier.selectableGroup()) {
            for (tag in AppLanguage.choices) {
                val label = tag?.let(AppLanguage::nativeName) ?: stringResource(R.string.settings_language_system)
                ChoiceRow(label, tag == selected, SettingsTags.LANGUAGE + (tag ?: "system")) { onSelect(tag) }
            }
        }
    }
}

/** One of a group's choices. The whole row is the radio button. */
@Composable
private fun ChoiceRow(label: String, selected: Boolean, tag: String, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = ArchiveDimens.minTouchTarget)
            .selectable(selected = selected, role = SemanticsRole.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

/** A name and its value on one line, or the value under the name when they do not fit. */
@Composable
private fun Figure(label: Int, value: String) {
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.padding(end = 16.dp), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A row that opens something. [leaves] marks one that opens the browser, so the reader knows before the tap. */
@Composable
internal fun LinkRow(label: Int, tag: String, leaves: Boolean = true, onClick: () -> Unit) {
    ListItem(
        content = { Text(stringResource(label)) },
        trailingContent = {
            Icon(
                painterResource(if (leaves) R.drawable.ic_open_in_new else R.drawable.ic_chevron), contentDescription = null,
                modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = groupRowColors(),
        modifier = Modifier
            .clickable(role = SemanticsRole.Button, onClick = onClick)
            .heightIn(min = ArchiveDimens.minTouchTarget)
            .testTag(tag),
    )
}
