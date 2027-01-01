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

@Composable
fun SeriesDetailRoute(
    serverId: String,
    seriesId: String,
    seriesName: String,
    onBack: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SeriesDetailViewModel = hiltViewModel(),
) {
    LaunchedEffect(serverId, seriesId) { viewModel.bind(serverId, seriesId) }
    val server by viewModel.server.collectAsStateWithLifecycle()
    val books = viewModel.booksPaging.collectAsLazyPagingItems()

    Scaffold(
        modifier = modifier,
        topBar = {
            ScreenTopBar(
                title = seriesName.ifBlank { stringResource(R.string.series_detail_fallback_title) },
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
                onBookClick = { book -> onOpenBook(book.serverId, book.id) },
                emptyMessage = stringResource(R.string.series_detail_empty_message),
                modifier = contentModifier,
            )
        }
    }
}
