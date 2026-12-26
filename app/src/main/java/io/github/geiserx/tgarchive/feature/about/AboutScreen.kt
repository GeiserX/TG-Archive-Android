package io.github.geiserx.tgarchive.feature.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.geiserx.tgarchive.BuildConfig
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.feature.settings.LinkRow
import io.github.geiserx.tgarchive.feature.settings.SettingsLinks
import io.github.geiserx.tgarchive.feature.settings.rememberLinkOpener
import io.github.geiserx.tgarchive.ui.shared.AppMark
import io.github.geiserx.tgarchive.ui.shared.Group
import io.github.geiserx.tgarchive.ui.shared.GroupNote
import io.github.geiserx.tgarchive.ui.shared.GroupTitle
import io.github.geiserx.tgarchive.ui.shared.exceptBottom
import io.github.geiserx.tgarchive.ui.shared.groupRowColors
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme

/** A library the app ships, for the open-source list. Names are proper nouns and stay untranslated. */
data class OpenSourceLibrary(val name: String, val license: String, val url: String)

object AboutTags {
    const val BACK = "about.back"
    const val VERSION = "about.version"
    const val DISCLAIMER = "about.disclaimer"
    const val PRIVACY = "about.privacy"
    const val SOURCE = "about.source"
    const val LICENSE = "about.license"
    const val LIBRARY = "about.library."
    const val LIST = "about.list"
}

object About {
    /** "0.1.0 (1)": the version name and code of this build. */
    val version: String get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    private const val APACHE = "Apache License 2.0"
    private const val APACHE_URL = "https://www.apache.org/licenses/LICENSE-2.0"

    /** Every library in the release APK, from app/build.gradle.kts. Keep in step with it. */
    val libraries: List<OpenSourceLibrary> = listOf(
        OpenSourceLibrary("AndroidX (AppCompat, Activity, Core, Lifecycle, Navigation)", APACHE, APACHE_URL),
        OpenSourceLibrary("Jetpack Compose and Material 3", APACHE, APACHE_URL),
        OpenSourceLibrary("AndroidX Media3 (ExoPlayer)", APACHE, APACHE_URL),
        OpenSourceLibrary("Coil", APACHE, "https://github.com/coil-kt/coil/blob/main/LICENSE.txt"),
        OpenSourceLibrary("OkHttp", APACHE, "https://github.com/square/okhttp/blob/master/LICENSE.txt"),
        OpenSourceLibrary("Kotlin and kotlinx.coroutines", APACHE, "https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt"),
        OpenSourceLibrary("kotlinx.serialization", APACHE, "https://github.com/Kotlin/kotlinx.serialization/blob/master/LICENSE.txt"),
    )
}

/**
 * The app's name and version, the independence disclosure, and the links the
 * GPL and store review need: privacy policy, source code and license, then
 * the open-source libraries the app is built with.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val open = rememberLinkOpener(snackbar)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = ArchiveTheme.colors.page,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag(AboutTags.BACK)) {
                        Icon(painterResource(R.drawable.ic_settings_back), stringResource(R.string.settings_title))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ArchiveTheme.colors.page, scrolledContainerColor = ArchiveTheme.colors.page,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding.exceptBottom()).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = ArchiveDimens.formMaxWidth).fillMaxWidth().testTag(AboutTags.LIST),
                contentPadding = PaddingValues(bottom = 24.dp + padding.calculateBottomPadding()),
            ) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppMark(80.dp)
                        Text(
                            stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            stringResource(R.string.about_version, About.version),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag(AboutTags.VERSION),
                        )
                    }
                }
                item {
                    Group {
                        Text(
                            stringResource(R.string.about_disclaimer),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag(AboutTags.DISCLAIMER),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Group {
                        LinkRow(R.string.about_privacy, AboutTags.PRIVACY) { open(SettingsLinks.PRIVACY) }
                        LinkRow(R.string.about_source, AboutTags.SOURCE) { open(SettingsLinks.SOURCE) }
                        LinkRow(R.string.about_license, AboutTags.LICENSE) { open(SettingsLinks.LICENSE) }
                    }
                    GroupNote(stringResource(R.string.about_license_footer))
                    GroupTitle(stringResource(R.string.about_open_source))
                    Group {
                        for (library in About.libraries) {
                            ListItem(
                                content = { Text(library.name) },
                                supportingContent = { Text(library.license) },
                                colors = groupRowColors(),
                                modifier = Modifier
                                    .clickable(role = Role.Button) { open(library.url) }
                                    .heightIn(min = ArchiveDimens.minTouchTarget)
                                    .testTag(AboutTags.LIBRARY + library.name),
                            )
                        }
                    }
                    GroupNote(stringResource(R.string.about_open_source_footer))
                }
            }
        }
    }
}
