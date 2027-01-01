package dev.komrd.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import dev.komrd.core.model.Book
import dev.komrd.core.model.Collection
import dev.komrd.core.model.ReadListSummary

@Suppress("LongParameterList") // 画面遷移のコールバック集約。
@Composable
fun HomeRoute(
    onAddServer: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onContinueReading: (Book) -> Unit,
    onBrowseLibrary: () -> Unit,
    onOpenLibrary: (serverId: String, libraryId: String) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenReadList: (ReadListSummary) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val inProgress = viewModel.inProgressPaging.collectAsLazyPagingItems()
    val read = viewModel.readPaging.collectAsLazyPagingItems()
    // 読書から戻ったときに「続きを読む」へ反映する。初回は読込中なので二重取得にならない。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResume()
        listOf(inProgress, read)
            .filter { it.loadState.refresh !is LoadState.Loading }
            .forEach { it.refresh() }
    }
    HomeScreen(
        state = state,
        inProgress = inProgress,
        read = read,
        imageLoaderFor = viewModel::imageLoaderFor,
        onSelectServer = viewModel::onSelectServer,
        onAddServer = onAddServer,
        onOpenBook = onOpenBook,
        onContinueReading = onContinueReading,
        onBrowseLibrary = onBrowseLibrary,
        onOpenLibrary = onOpenLibrary,
        onOpenCollection = onOpenCollection,
        onOpenReadList = onOpenReadList,
    )
}
