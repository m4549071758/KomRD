package dev.komrd.feature.library

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar

/**
 * Read List詳細（Book一覧）画面（M5-07）。Bookタップでリーダーを開く（Reading Context=Read List）。
 * [onOpenBook]にはreadListIdを含めて呼び出し、ReaderViewModelで次冊解決をRead List順にする。
 */
@Composable
fun ReadListDetailRoute(
    serverId: String,
    readListId: String,
    readListName: String,
    onBack: () -> Unit,
    onOpenBook: (serverId: String, bookId: String, readListId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReadListDetailViewModel = hiltViewModel(),
) {
    LaunchedEffect(serverId, readListId) { viewModel.bind(serverId, readListId) }
    val server by viewModel.server.collectAsStateWithLifecycle()
    val books = viewModel.booksPaging.collectAsLazyPagingItems()

    Scaffold(
        modifier = modifier,
        topBar = {
            ScreenTopBar(
                title = readListName.ifBlank { stringResource(R.string.readlist_default_title) },
                onBack = onBack,
            )
        },
    ) { padding ->
        val resolvedServer = server
        val contentModifier = Modifier.fillMaxSize().padding(padding)
        if (resolvedServer == null) {
            LoadingIndicator(contentModifier)
        } else {
            BookGrid(
                books = books,
                imageLoader = viewModel.imageLoaderFor(resolvedServer),
                onBookClick = { book -> onOpenBook(book.serverId, book.id, readListId) },
                emptyMessage = stringResource(R.string.readlist_empty_message),
                modifier = contentModifier,
            )
        }
    }
}
