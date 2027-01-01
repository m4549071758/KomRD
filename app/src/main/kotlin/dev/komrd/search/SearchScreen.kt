package dev.komrd.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import coil3.ImageLoader
import dev.komrd.R
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.ButtonVariant
import dev.komrd.core.designsystem.components.DropdownMenu
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.SelectableDropdownMenuItem
import dev.komrd.core.designsystem.components.StatusMessage
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.card.OutlinedCard
import dev.komrd.core.designsystem.components.textfield.OutlinedTextField
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.Book
import dev.komrd.core.model.Library
import dev.komrd.core.model.Series
import dev.komrd.core.model.Server
import dev.komrd.feature.library.BookGrid
import dev.komrd.feature.library.SeriesGrid

@Composable
fun SearchRoute(
    onAddServer: () -> Unit,
    onOpenSeries: (Series) -> Unit,
    onOpenBook: (Book) -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val series = viewModel.seriesPaging.collectAsLazyPagingItems()
    val books = viewModel.booksPaging.collectAsLazyPagingItems()

    Scaffold(
        topBar = {
            ScreenTopBar(title = stringResource(R.string.search_title)) {
                if (state.servers.size > 1) {
                    ServerSelector(
                        activeServer = state.activeServer,
                        servers = state.servers,
                        onSelect = viewModel::onSelectServer,
                    )
                }
            }
        },
    ) { padding ->
        val contentModifier = Modifier.fillMaxSize().padding(padding)
        if (state.loading) {
            LoadingIndicator(contentModifier)
        } else if (state.servers.isEmpty()) {
            StatusMessage(
                message = stringResource(R.string.search_no_server),
                actionLabel = stringResource(R.string.search_add_server),
                onAction = onAddServer,
                modifier = contentModifier,
            )
        } else {
            SearchContent(
                state = state,
                series = series,
                books = books,
                imageLoaderFor = viewModel::imageLoaderFor,
                onQueryChanged = viewModel::onQueryChanged,
                onTabSelected = viewModel::onTabSelected,
                onSelectLibrary = viewModel::onSelectLibrary,
                onOpenSeries = onOpenSeries,
                onOpenBook = onOpenBook,
                modifier = contentModifier,
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
internal fun SearchContent(
    state: SearchUiState,
    series: LazyPagingItems<Series>,
    books: LazyPagingItems<Book>,
    imageLoaderFor: (Server) -> ImageLoader,
    onQueryChanged: (String) -> Unit,
    onTabSelected: (SearchTab) -> Unit,
    onSelectLibrary: (String?) -> Unit,
    onOpenSeries: (Series) -> Unit,
    onOpenBook: (Book) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            SearchControls(
                state = state,
                onQueryChanged = onQueryChanged,
                onTabSelected = onTabSelected,
                onSelectLibrary = onSelectLibrary,
            )
        }
        SearchResults(
            state = state,
            series = series,
            books = books,
            imageLoaderFor = imageLoaderFor,
            onOpenSeries = onOpenSeries,
            onOpenBook = onOpenBook,
        )
    }
}

@Composable
private fun SearchControls(
    state: SearchUiState,
    onQueryChanged: (String) -> Unit,
    onTabSelected: (SearchTab) -> Unit,
    onSelectLibrary: (String?) -> Unit,
) {
    OutlinedTextField(
        value = state.query,
        onValueChange = onQueryChanged,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.search_query_placeholder), style = KomrdTheme.typography.body2) },
        singleLine = true,
    )
    if (state.libraries.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        LibraryFilterDropdown(
            libraries = state.libraries,
            selectedLibraryId = state.selectedLibraryId,
            onSelect = onSelectLibrary,
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TabButton(
            label = stringResource(R.string.search_tab_series),
            selected = state.selectedTab == SearchTab.SERIES,
        ) { onTabSelected(SearchTab.SERIES) }
        TabButton(
            label = stringResource(R.string.search_tab_books),
            selected = state.selectedTab == SearchTab.BOOKS,
        ) { onTabSelected(SearchTab.BOOKS) }
    }
}

@Suppress("LongParameterList")
@Composable
private fun SearchResults(
    state: SearchUiState,
    series: LazyPagingItems<Series>,
    books: LazyPagingItems<Book>,
    imageLoaderFor: (Server) -> ImageLoader,
    onOpenSeries: (Series) -> Unit,
    onOpenBook: (Book) -> Unit,
) {
    if (state.query.isBlank()) {
        StatusMessage(stringResource(R.string.search_empty_prompt))
        return
    }
    val activeServer = state.activeServer ?: return
    val imageLoader = imageLoaderFor(activeServer)
    when (state.selectedTab) {
        SearchTab.SERIES ->
            SeriesGrid(
                series = series,
                imageLoader = imageLoader,
                onSeriesClick = onOpenSeries,
                emptyMessage = stringResource(R.string.search_empty_series),
            )
        SearchTab.BOOKS ->
            BookGrid(
                books = books,
                imageLoader = imageLoader,
                onBookClick = onOpenBook,
                emptyMessage = stringResource(R.string.search_empty_books),
            )
    }
}

@Composable
private fun TabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val variant = if (selected) ButtonVariant.Primary else ButtonVariant.Ghost
    Button(text = label, variant = variant, onClick = onClick)
}

@Composable
private fun DropdownField(
    label: String,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(
        onClick = onExpand,
        modifier = modifier.fillMaxWidth(),
        content = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(label, style = KomrdTheme.typography.body1)
                Icon(KomrdIcons.Expand, contentDescription = null)
            }
        },
    )
}

@Composable
private fun LibraryFilterDropdown(
    libraries: List<Library>,
    selectedLibraryId: String?,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel =
        libraries.find { it.id == selectedLibraryId }?.name
            ?: stringResource(R.string.search_filter_all_libraries)
    DropdownField(label = selectedLabel, onExpand = { expanded = true })
    val options = listOf<Library?>(null) + libraries
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        options.forEach { library ->
            SelectableDropdownMenuItem(
                text = library?.name ?: stringResource(R.string.search_filter_all_libraries),
                selected = library?.id == selectedLibraryId,
                onClick = {
                    expanded = false
                    onSelect(library?.id)
                },
            )
        }
    }
}

@Composable
private fun ServerSelector(
    activeServer: Server?,
    servers: List<Server>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Button(
            text = activeServer?.name ?: stringResource(R.string.search_select_server),
            variant = ButtonVariant.PrimaryOutlined,
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            servers.forEach { server ->
                SelectableDropdownMenuItem(
                    text = server.name,
                    selected = server.id == activeServer?.id,
                    onClick = {
                        expanded = false
                        onSelect(server.id)
                    },
                )
            }
        }
    }
}
