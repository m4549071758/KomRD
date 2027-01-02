package dev.komrd.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.AlertDialog
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.ButtonVariant
import dev.komrd.core.designsystem.components.DropdownMenu
import dev.komrd.core.designsystem.components.DropdownMenuItem
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.IconButton
import dev.komrd.core.designsystem.components.IconButtonVariant
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.Text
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
    val readChange by viewModel.readChange.collectAsStateWithLifecycle()
    val books = viewModel.booksPaging.collectAsLazyPagingItems()
    LaunchedEffect(viewModel) { viewModel.readChanged.collect { books.refresh() } }
    // 読書や詳細から戻ったときに進捗を反映する。初回は読込中なので二重取得にならない。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (books.loadState.refresh !is LoadState.Loading) books.refresh()
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            ScreenTopBar(
                title = seriesName.ifBlank { stringResource(R.string.series_detail_fallback_title) },
                onBack = onBack,
            ) {
                if (server != null) SeriesMenu(onSetRead = viewModel::requestReadChange)
            }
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
    readChange?.let { change ->
        SeriesReadDialog(change, onConfirm = viewModel::confirmReadChange, onDismiss = viewModel::cancelReadChange)
    }
}

@Composable
private fun SeriesMenu(onSetRead: (Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, variant = IconButtonVariant.Ghost) {
            Icon(KomrdIcons.More, contentDescription = stringResource(R.string.series_detail_menu))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (read in listOf(true, false)) {
                val label = if (read) R.string.series_mark_read else R.string.series_mark_unread
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        expanded = false
                        onSetRead(read)
                    },
                )
            }
        }
    }
}

@Composable
internal fun SeriesReadDialog(
    change: SeriesReadChange,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = if (change.read) R.string.series_mark_read else R.string.series_mark_unread
    val message = if (change.read) R.string.series_mark_read_confirm else R.string.series_mark_unread_confirm
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(message))
                if (change.failed) {
                    Text(stringResource(R.string.read_status_update_failed), color = KomrdTheme.colors.error)
                }
            }
        },
        confirmButton = {
            Button(
                text = stringResource(R.string.series_mark_confirm_button),
                variant = ButtonVariant.PrimaryGhost,
                loading = change.updating,
                enabled = !change.updating,
                onClick = onConfirm,
            )
        },
        dismissButton = {
            Button(
                text = stringResource(R.string.series_mark_cancel_button),
                variant = ButtonVariant.Ghost,
                enabled = !change.updating,
                onClick = onDismiss,
            )
        },
    )
}
