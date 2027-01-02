package dev.komrd.feature.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import coil3.ImageLoader
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.DrawerValue
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.IconButton
import dev.komrd.core.designsystem.components.IconButtonVariant
import dev.komrd.core.designsystem.components.LoadErrorMessage
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.ModalDrawerSheet
import dev.komrd.core.designsystem.components.ModalNavigationDrawer
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.StatusMessage
import dev.komrd.core.designsystem.components.cover.coverGlow
import dev.komrd.core.designsystem.components.rememberDrawerState
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.Book
import dev.komrd.core.model.Collection
import dev.komrd.core.model.ReadListSummary
import dev.komrd.core.model.Server
import dev.komrd.feature.library.LibraryBrowserDrawer
import dev.komrd.feature.library.LibraryUiState
import kotlinx.coroutines.launch

@Composable
@Suppress("LongParameterList")
fun HomeScreen(
    state: HomeUiState,
    inProgress: LazyPagingItems<Book>,
    nextUp: LazyPagingItems<Book>,
    read: LazyPagingItems<Book>,
    imageLoaderFor: (Server) -> ImageLoader,
    onSelectServer: (String) -> Unit,
    onAddServer: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onContinueReading: (Book) -> Unit,
    onBrowseLibrary: () -> Unit,
    onOpenLibrary: (serverId: String, libraryId: String) -> Unit,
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
                    state = state.toLibraryDrawerState(),
                    onSelectLibrary = { serverId, libraryId ->
                        closeDrawer()
                        onOpenLibrary(serverId, libraryId)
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
                    onSelectServer = { serverId ->
                        closeDrawer()
                        onSelectServer(serverId)
                    },
                )
            }
        },
    ) {
        HomeContent(
            state = state,
            inProgress = inProgress,
            nextUp = nextUp,
            read = read,
            imageLoaderFor = imageLoaderFor,
            onAddServer = onAddServer,
            onOpenBook = onOpenBook,
            onContinueReading = onContinueReading,
            onBrowseLibrary = onBrowseLibrary,
            onMenuClick = { scope.launch { drawerState.open() } },
        )
    }
}

/** ホームではライブラリの選択状態を持たない。 */
private fun HomeUiState.toLibraryDrawerState(): LibraryUiState =
    LibraryUiState(
        loading = loading,
        noServer = noServer,
        serverGroups = serverGroups,
        selectedServer = selectedServer,
    )

@Composable
@Suppress("LongParameterList")
private fun HomeContent(
    state: HomeUiState,
    inProgress: LazyPagingItems<Book>,
    nextUp: LazyPagingItems<Book>,
    read: LazyPagingItems<Book>,
    imageLoaderFor: (Server) -> ImageLoader,
    onAddServer: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onContinueReading: (Book) -> Unit,
    onBrowseLibrary: () -> Unit,
    onMenuClick: () -> Unit,
) {
    val lists = listOf(inProgress, nextUp, read)
    val isOffline = state.offlineBooks.isNotEmpty()
    val heroUrl = if (!isOffline && inProgress.itemCount > 0) inProgress.peek(0)?.thumbnailUrl else null
    var accent by remember(heroUrl) { mutableStateOf<Color?>(null) }
    Scaffold(
        modifier = Modifier.coverGlow(accent),
        containerColor = Color.Transparent,
        contentColor = KomrdTheme.colors.onBackground,
        topBar = {
            ScreenTopBar(title = stringResource(R.string.home_title), containerColor = Color.Transparent) {
                IconButton(onClick = onMenuClick, variant = IconButtonVariant.Ghost) {
                    Icon(KomrdIcons.Menu, contentDescription = stringResource(R.string.home_menu_content_description))
                }
            }
        },
    ) { padding ->
        val server = state.selectedServer
        val contentModifier = Modifier.fillMaxSize().padding(padding)
        when {
            state.noServer ->
                StatusMessage(
                    message = stringResource(R.string.home_no_server_message),
                    actionLabel = stringResource(R.string.home_add_server_button),
                    onAction = onAddServer,
                    modifier = contentModifier,
                )

            server != null && isOffline ->
                OfflineShelf(
                    books = state.offlineBooks,
                    imageLoader = imageLoaderFor(server),
                    onOpenBook = { onOpenBook(it.serverId, it.id) },
                    onRetry = { lists.forEach { it.refresh() } },
                    modifier = contentModifier,
                )

            lists.all { it.itemCount == 0 } -> HomePlaceholder(lists, onBrowseLibrary, contentModifier)

            server != null ->
                HomeSections(
                    inProgress = inProgress,
                    nextUp = nextUp,
                    read = read,
                    imageLoader = imageLoaderFor(server),
                    onOpenBook = { onOpenBook(it.serverId, it.id) },
                    onContinueReading = onContinueReading,
                    onAccentChanged = { accent = it },
                    modifier = contentModifier,
                )
        }
    }
}

/** 表示できる本が1冊も無いとき。 */
@Composable
private fun HomePlaceholder(
    sections: List<LazyPagingItems<Book>>,
    onBrowseLibrary: () -> Unit,
    modifier: Modifier,
) {
    val states = sections.map { it.loadState.refresh }
    when {
        states.any { it is LoadState.Loading } -> LoadingIndicator(modifier)
        states.any { it is LoadState.Error } ->
            LoadErrorMessage(
                message = stringResource(R.string.home_load_error),
                onRetry = { sections.forEach { it.retry() } },
                modifier = modifier,
            )
        else ->
            StatusMessage(
                message = stringResource(R.string.home_empty_message),
                actionLabel = stringResource(R.string.home_browse_library_button),
                onAction = onBrowseLibrary,
                modifier = modifier,
            )
    }
}
