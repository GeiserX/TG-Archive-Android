package io.github.geiserx.tgarchive.feature.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.model.SearchResult
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.EmptyState
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import io.github.geiserx.tgarchive.ui.shared.SearchField

/**
 * The Search tab, as the shell places it (`ShellScreens.Search`): every
 * message the login sees, searched on the server. A hit opens its chat at the
 * message through [onOpen]; the shell shows it on top of the results on a
 * phone and beside them on a wide window. [onHit] gets that hit first. [selected] is the thread open
 * beside the list, for the selected-row tint; null on a phone.
 *
 * The ViewModel holds the query and the rows, so both survive rotation and
 * tab switches (the shell scopes it to this route). The list position is
 * saved UI state.
 */
@Composable
fun SearchScreen(
    session: Session,
    selected: Route.Thread?,
    onOpen: (Route) -> Unit,
    modifier: Modifier = Modifier,
    onHit: (SearchResult) -> Unit = {},
) {
    val viewModel = viewModel { SearchViewModel(session.repository) }
    SearchScreen(viewModel, selected, onOpen, modifier, onHit = onHit)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    selected: Route.Thread?,
    onOpen: (Route) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onHit: (SearchResult) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // A new search starts at its first hit. Only an opaque revision of the
    // list is saved (never the query), so rotation, Back and next pages keep
    // the position.
    var listedRevision by rememberSaveable { mutableLongStateOf(state.listRevision) }
    LaunchedEffect(state.listRevision) {
        if (state.listRevision == listedRevision) return@LaunchedEffect
        listedRevision = state.listRevision
        if (state.appliedQuery != null) listState.scrollToItem(0)
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            // The results end above the keyboard, so it never hides a row.
            .imePadding(),
    ) {
        TopAppBar(
            title = { Text(stringResource(R.string.tab_search)) },
            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        )
        SearchField(
            value = viewModel.query,
            onChange = viewModel::onQueryChange,
            prompt = stringResource(R.string.search_prompt),
            clearLabel = stringResource(R.string.search_clear),
            clearTag = SearchTags.CLEAR,
            onSubmit = { keyboard?.hide() },
            modifier = Modifier.testTag(SearchTags.FIELD),
        )
        state.error?.let { error ->
            ErrorBanner(error, onRetry = viewModel::retry)
        }
        if (!state.indexed) {
            ErrorBanner(stringResource(R.string.search_not_indexed), Modifier.testTag(SearchTags.NOT_INDEXED))
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag(SearchTags.LIST),
            ) {
                items(state.results, key = { "${it.id}@${it.chat.ref}" }) { hit ->
                    val route = hit.route
                    SearchRow(
                        hit = hit,
                        query = state.appliedQuery.orEmpty(),
                        selected = route == selected,
                        onClick = {
                            // One tap opens the hit; the keyboard goes away with it.
                            keyboard?.hide()
                            focus.clearFocus()
                            onHit(hit)
                            onOpen(route)
                        },
                    )
                }
                if (state.canLoadMore) {
                    item(key = "loading-more") {
                        Box(
                            Modifier.fillMaxWidth().padding(16.dp).testTag(SearchTags.LOADING_MORE),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                        // Also when the field returns to the listed query, or a load ends.
                        LaunchedEffect(state.appliedQuery, state.results.size, state.nextOffset, viewModel.query, state.isLoading) {
                            viewModel.loadMore()
                        }
                    }
                }
                if (state.reachedOffsetLimit) {
                    item(key = "limit") {
                        Text(
                            stringResource(R.string.search_limit),
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(16.dp).testTag(SearchTags.LIMIT),
                        )
                    }
                }
                // The last row rests above the system bar. Nothing is left of this over the app's own bar or the keyboard.
                if (state.results.isNotEmpty()) {
                    item(key = "system-bar") { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
                }
            }
            Placeholder(state, viewModel.query)
        }
    }
}

/** What shows when there are no rows: loading, no matches, or how to start. Errors show in the banner. */
@Composable
private fun Placeholder(state: SearchState, typed: String) {
    if (state.results.isNotEmpty() || state.error != null) return
    when {
        state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.testTag(SearchTags.LOADING))
        }
        // A server without the index answers empty; its banner explains why.
        state.appliedQuery != null -> if (state.indexed) {
            EmptyState(
                icon = R.drawable.ic_chats_search,
                title = stringResource(R.string.search_no_results, state.appliedQuery),
                hint = stringResource(R.string.search_no_results_hint),
                modifier = Modifier.testTag(SearchTags.NO_RESULTS),
            )
        }
        typed.isBlank() -> EmptyState(
            icon = R.drawable.ic_chats_search,
            title = stringResource(R.string.search_start_title),
            hint = stringResource(R.string.search_start_description),
            modifier = Modifier.testTag(SearchTags.START),
        )
    }
}
