package app.aaps.ui.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.AapsSpacing

/**
 * A search bar with [content] below it. While the search is active, the results cover the content.
 *
 * The content stays composed under the results, so its scroll position is kept when the search closes.
 *
 * @param searchUiState Current state of [searchViewModel]
 * @param searchViewModel Runs the search and switches plugins from the results
 * @param onResultClick Called when a result is clicked
 * @param modifier Modifier for the whole area
 * @param content The screen to show while the search is not active
 */
@Composable
fun SearchableContent(
    searchUiState: SearchUiState,
    searchViewModel: SearchViewModel,
    onResultClick: (SearchIndexEntry) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(modifier = modifier.fillMaxSize()) {
        M3SearchBar(
            query = searchUiState.query,
            isActive = searchUiState.isSearchActive,
            onQueryChange = { searchViewModel.onQueryChanged(it) },
            onClearClick = { searchViewModel.clearQuery() },
            onActiveChange = { active ->
                if (active) searchViewModel.onSearchModeActivated()
                else searchViewModel.onSearchModeDeactivated()
            },
            modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.medium)
        )
        Box(modifier = Modifier.weight(1f)) {
            content()
            if (searchUiState.isSearchActive) {
                SearchResults(
                    results = searchUiState.results,
                    wikiResults = searchUiState.wikiResults,
                    isSearching = searchUiState.isSearching,
                    isSearchingWiki = searchUiState.isSearchingWiki,
                    wikiOffline = searchUiState.wikiOffline,
                    revision = searchUiState.revision,
                    onResultClick = onResultClick,
                    onPluginToggle = { plugin -> searchViewModel.togglePlugin(plugin) }
                )
            }
        }
    }
    SearchPluginSwitchDialogs(searchUiState, searchViewModel)
}
