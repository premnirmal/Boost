package app.aaps.ui.search

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.sync.NsClient
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SearchableContentTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var searchViewModel: SearchViewModel

    @Before
    fun setUp() {
        val nsClient: NsClient = mock {
            on { masterOrPairedClientFlow } doReturn MutableStateFlow(false)
            on { masterReachable } doReturn MutableStateFlow(true)
        }
        val configBuilder: ConfigBuilder = mock { on { activeSelectionChanges } doReturn emptyFlow() }
        searchViewModel = SearchViewModel(mock(), mock(), nsClient, mock(), configBuilder, mock())
    }

    private fun show() = compose.setContent {
        MaterialTheme {
            val state by searchViewModel.uiState.collectAsStateWithLifecycle()
            SearchableContent(searchUiState = state, searchViewModel = searchViewModel, onResultClick = {}) {
                Text("Settings list")
            }
        }
    }

    @Test
    fun `the search bar is shown above the content`() {
        show()

        compose.onNodeWithText("Search").assertIsDisplayed()
        compose.onNodeWithText("Settings list").assertIsDisplayed()
        compose.onNodeWithText("No results found").assertDoesNotExist()
    }

    @Test
    fun `a tap on the search bar opens the results and clear closes them`() {
        show()

        compose.onNodeWithText("Search").performClick()
        compose.waitForIdle()
        assertThat(searchViewModel.uiState.value.isSearchActive).isTrue()
        compose.onNodeWithText("No results found").assertIsDisplayed()

        compose.onNodeWithContentDescription("Clear").performClick()
        compose.waitForIdle()
        assertThat(searchViewModel.uiState.value.isSearchActive).isFalse()
        compose.onNodeWithText("No results found").assertDoesNotExist()
        compose.onNodeWithText("Settings list").assertIsDisplayed()
    }
}
