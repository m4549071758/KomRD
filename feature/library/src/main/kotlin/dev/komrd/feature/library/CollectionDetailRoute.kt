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
import dev.komrd.core.model.Series

@Composable
fun CollectionDetailRoute(
    serverId: String,
    collectionId: String,
    collectionName: String,
    onBack: () -> Unit,
    onOpenSeries: (Series) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CollectionDetailViewModel = hiltViewModel(),
) {
    LaunchedEffect(serverId, collectionId) { viewModel.bind(serverId, collectionId) }
    val server by viewModel.server.collectAsStateWithLifecycle()
    val series = viewModel.seriesPaging.collectAsLazyPagingItems()

    Scaffold(
        modifier = modifier,
        topBar = {
            ScreenTopBar(
                title = collectionName.ifBlank { stringResource(R.string.collection_detail_default_title) },
                onBack = onBack,
            )
        },
    ) { padding ->
        val resolvedServer = server
        val contentModifier = Modifier.fillMaxSize().padding(padding)
        if (resolvedServer == null) {
            LoadingIndicator(contentModifier)
        } else {
            SeriesGrid(
                series = series,
                imageLoader = viewModel.imageLoaderFor(resolvedServer),
                onSeriesClick = onOpenSeries,
                modifier = contentModifier,
            )
        }
    }
}
