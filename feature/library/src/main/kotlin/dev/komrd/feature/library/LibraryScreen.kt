package dev.komrd.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.paging.compose.LazyPagingItems
import coil3.ImageLoader
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.components.DrawerValue
import dev.komrd.core.designsystem.components.DropdownMenu
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.IconButton
import dev.komrd.core.designsystem.components.IconButtonVariant
import dev.komrd.core.designsystem.components.LoadErrorMessage
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.ModalDrawerSheet
import dev.komrd.core.designsystem.components.ModalNavigationDrawer
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.SelectableDropdownMenuItem
import dev.komrd.core.designsystem.components.StatusMessage
import dev.komrd.core.designsystem.components.rememberDrawerState
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.Collection
import dev.komrd.core.model.ReadListSummary
import dev.komrd.core.model.ReadStatusFilter
import dev.komrd.core.model.Series
import dev.komrd.core.model.SeriesSort
import dev.komrd.core.model.Server
import kotlinx.coroutines.launch

@Suppress("LongParameterList")
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    series: LazyPagingItems<Series>,
    imageLoaderFor: (Server) -> ImageLoader,
    onSelectLibrary: (serverId: String, libraryId: String) -> Unit,
    onSortChanged: (SeriesSort) -> Unit,
    onFilterChanged: (ReadStatusFilter) -> Unit,
    onRetry: () -> Unit,
    onAddServer: () -> Unit,
    onOpenSeries: (Series) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenReadList: (ReadListSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }
    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            ModalDrawerSheet {
                LibraryBrowserDrawer(
                    state = state,
                    onSelectLibrary = { serverId, libraryId ->
                        closeDrawer()
                        onSelectLibrary(serverId, libraryId)
                    },
                    onOpenCollection = { collection ->
                        closeDrawer()
                        onOpenCollection(collection)
                    },
                    onOpenReadList = { readList ->
                        closeDrawer()
                        onOpenReadList(readList)
                    },
                    onAddServer = {
                        closeDrawer()
                        onAddServer()
                    },
                )
            }
        },
    ) {
        Scaffold(
            topBar = {
                LibraryTopBar(
                    state = state,
                    onMenuClick = { scope.launch { drawerState.open() } },
                    onSortChanged = onSortChanged,
                    onFilterChanged = onFilterChanged,
                )
            },
        ) { padding ->
            LibraryBody(
                state = state,
                series = series,
                imageLoaderFor = imageLoaderFor,
                onRetry = onRetry,
                onAddServer = onAddServer,
                onOpenSeries = onOpenSeries,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
    }
}

@Composable
private fun LibraryTopBar(
    state: LibraryUiState,
    onMenuClick: () -> Unit,
    onSortChanged: (SeriesSort) -> Unit,
    onFilterChanged: (ReadStatusFilter) -> Unit,
) {
    ScreenTopBar(title = state.selectedLibrary?.name ?: stringResource(R.string.library_title)) {
        if (state.selectedLibrary != null) {
            OptionMenu(
                icon = KomrdIcons.Sort,
                description = stringResource(R.string.library_sort_button),
                options = SeriesSort.entries,
                current = state.currentSort,
                labelOf = { seriesSortLabel(it) },
                onSelect = onSortChanged,
            )
            OptionMenu(
                icon = KomrdIcons.Filter,
                description = stringResource(R.string.library_filter_button),
                options = ReadStatusFilter.entries,
                current = state.readStatusFilter,
                labelOf = { readStatusFilterLabel(it) },
                onSelect = onFilterChanged,
                // 一覧が減っている理由に気付けるようにする。
                highlighted = state.readStatusFilter != ReadStatusFilter.ALL,
            )
        }
        IconButton(onClick = onMenuClick, variant = IconButtonVariant.Ghost) {
            Icon(KomrdIcons.Menu, contentDescription = stringResource(R.string.library_menu_content_description))
        }
    }
}

@Suppress("LongParameterList") // 選択肢と表示の指定の集約。
@Composable
private fun <T> OptionMenu(
    icon: ImageVector,
    description: String,
    options: List<T>,
    current: T,
    labelOf: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    highlighted: Boolean = false,
) {
    Box {
        var expanded by remember { mutableStateOf(false) }
        IconButton(
            onClick = { expanded = true },
            variant = if (highlighted) IconButtonVariant.Primary else IconButtonVariant.Ghost,
        ) {
            Icon(icon, contentDescription = "$description: ${labelOf(current)}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                SelectableDropdownMenuItem(
                    text = labelOf(option),
                    selected = option == current,
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun LibraryBody(
    state: LibraryUiState,
    series: LazyPagingItems<Series>,
    imageLoaderFor: (Server) -> ImageLoader,
    onRetry: () -> Unit,
    onAddServer: () -> Unit,
    onOpenSeries: (Series) -> Unit,
    modifier: Modifier,
) {
    when {
        state.loading -> LoadingIndicator(modifier)
        state.noServer ->
            StatusMessage(
                message = stringResource(R.string.no_server_message),
                actionLabel = stringResource(R.string.add_server_button),
                onAction = onAddServer,
                modifier = modifier,
            )
        state.selectedServerError != null ->
            LoadErrorMessage(stringResource(R.string.library_load_error_message), onRetry, modifier)
        state.selectedLibrary == null -> StatusMessage(stringResource(R.string.library_empty_message), modifier)
        state.selectedServer != null ->
            SeriesGrid(
                series = series,
                imageLoader = imageLoaderFor(state.selectedServer),
                onSeriesClick = onOpenSeries,
                showTitles = false,
                modifier = modifier,
            )
    }
}

@Composable
internal fun seriesSortLabel(sort: SeriesSort): String =
    stringResource(
        when (sort) {
            SeriesSort.TITLE_ASC -> R.string.series_sort_title_asc
            SeriesSort.TITLE_DESC -> R.string.series_sort_title_desc
            SeriesSort.DATE_ADDED_ASC -> R.string.series_sort_date_added_asc
            SeriesSort.DATE_ADDED_DESC -> R.string.series_sort_date_added_desc
            SeriesSort.DATE_UPDATED_ASC -> R.string.series_sort_date_updated_asc
            SeriesSort.DATE_UPDATED_DESC -> R.string.series_sort_date_updated_desc
        },
    )

@Composable
internal fun readStatusFilterLabel(filter: ReadStatusFilter): String =
    stringResource(
        when (filter) {
            ReadStatusFilter.ALL -> R.string.read_status_all
            ReadStatusFilter.UNREAD -> R.string.read_status_unread
            ReadStatusFilter.IN_PROGRESS -> R.string.read_status_in_progress
            ReadStatusFilter.READ -> R.string.read_status_read
        },
    )
