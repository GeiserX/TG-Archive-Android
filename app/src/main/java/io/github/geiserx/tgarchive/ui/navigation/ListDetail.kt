package io.github.geiserx.tgarchive.ui.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.ui.shared.EmptyState
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme

/**
 * The pane directive for the current window: Material 3 adaptive's own rule,
 * from the window size and any separating hinge. Compact and medium widths get
 * one pane, expanded and wider two (docs/DESIGN.md, "Adaptive layout and
 * input").
 *
 * The scaffold moves focus into the pane it shows. With a keyboard or D-pad
 * that is what the person needs, so it stays. On touch it put the caret in the
 * list's search field and raised the keyboard each time the list appeared
 * (#57); the iOS app focuses nothing until the person taps a field.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun rememberPaneDirective(): PaneScaffoldDirective {
    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())
    val touch = LocalInputModeManager.current.inputMode == InputMode.Touch
    return if (touch) directive.withAutoFocus(false) else directive
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
private fun PaneScaffoldDirective.withAutoFocus(autoFocus: Boolean) = PaneScaffoldDirective(
    maxHorizontalPartitions = maxHorizontalPartitions,
    horizontalPartitionSpacerSize = horizontalPartitionSpacerSize,
    maxVerticalPartitions = maxVerticalPartitions,
    verticalPartitionSpacerSize = verticalPartitionSpacerSize,
    defaultPanePreferredWidth = defaultPanePreferredWidth,
    defaultPanePreferredHeight = defaultPanePreferredHeight,
    excludedBounds = excludedBounds,
    shouldAutoFocusCurrentDestination = autoFocus,
)

internal val PaneScaffoldDirective.isTwoPane: Boolean
    get() = maxHorizontalPartitions > 1

/**
 * A list beside its detail when the window has room, otherwise one of the
 * two. [showDetail] says the detail holds something: on one pane it then
 * covers the list, on two the list stays beside it. The caller keeps every
 * piece of state, so the panes can come and go with the window size without
 * losing anything.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun ListDetailPanes(
    directive: PaneScaffoldDirective,
    showDetail: Boolean,
    modifier: Modifier = Modifier,
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit,
) {
    val destination = ThreePaneScaffoldDestinationItem<Nothing>(
        if (showDetail) ListDetailPaneScaffoldRole.Detail else ListDetailPaneScaffoldRole.List,
    )
    val value = calculateThreePaneScaffoldValue(
        maxHorizontalPartitions = directive.maxHorizontalPartitions,
        adaptStrategies = ListDetailPaneScaffoldDefaults.adaptStrategies(),
        currentDestination = destination,
    )
    ListDetailPaneScaffold(
        directive = directive,
        value = value,
        modifier = modifier,
        listPane = {
            AnimatedPane(
                modifier = Modifier
                    .preferredWidth(ArchiveDimens.listPaneWidth)
                    .testTag(ShellTags.LIST_PANE),
            ) { list() }
        },
        detailPane = {
            AnimatedPane(modifier = Modifier.testTag(ShellTags.DETAIL_PANE)) { detail() }
        },
    )
}

/** What a list-detail tab's detail pane says before anything is open. */
internal enum class EmptyDetail(val title: Int, val message: Int, val tag: String) {
    CHATS(R.string.split_chats_empty_title, R.string.split_chats_empty_message, ShellTags.CHATS_EMPTY_DETAIL),
    SEARCH(R.string.split_search_empty_title, R.string.split_search_empty_message, ShellTags.SEARCH_EMPTY_DETAIL),
}

@Composable
internal fun EmptyDetailPrompt(kind: EmptyDetail, modifier: Modifier = Modifier) {
    val title = stringResource(kind.title)
    val message = stringResource(kind.message)
    Surface(modifier = modifier.fillMaxSize(), color = ArchiveTheme.colors.threadBackground) {
        EmptyState(
            icon = R.drawable.ic_tab_chats,
            title = title,
            hint = message,
            // Centred over the keyboard, which the list's search field opens.
            modifier = Modifier.imePadding().testTag(kind.tag)
                .semantics(mergeDescendants = true) { contentDescription = "$title. $message" },
        )
    }
}
