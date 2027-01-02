package dev.komrd.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.ButtonVariant
import dev.komrd.core.designsystem.components.HorizontalDivider
import dev.komrd.core.designsystem.components.LoadErrorMessage
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.cover.Cover
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.BookOverview
import dev.komrd.core.model.ReadStatus
import dev.komrd.core.model.isEpub

@Composable
fun BookDetailRoute(
    serverId: String,
    bookId: String,
    onBack: () -> Unit,
    onRead: (serverId: String, bookId: String, isEpub: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BookDetailViewModel = hiltViewModel(),
) {
    LaunchedEffect(serverId, bookId) { viewModel.bind(serverId, bookId) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = { ScreenTopBar(title = "", onBack = onBack) },
    ) { padding ->
        val contentModifier = Modifier.fillMaxSize().padding(padding)
        when (val s = state) {
            is BookDetailUiState.Loading -> LoadingIndicator(contentModifier)
            is BookDetailUiState.Error -> LoadErrorMessage(stringResource(s.message), viewModel::retry, contentModifier)
            is BookDetailUiState.Success ->
                BookDetailContent(
                    state = s,
                    imageLoader = viewModel.imageLoaderFor(s.server),
                    onRead = { onRead(serverId, bookId, s.overview.mediaProfile.isEpub) },
                    onSetRead = viewModel::setRead,
                    modifier = contentModifier,
                )
        }
    }
}

private val ThumbnailWidth = 140.dp

@Composable
internal fun BookDetailContent(
    state: BookDetailUiState.Success,
    imageLoader: coil3.ImageLoader,
    onRead: () -> Unit,
    onSetRead: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val overview = state.overview
    Column(
        modifier =
            modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        BookDetailHeader(overview = overview, imageLoader = imageLoader)

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            text = stringResource(R.string.book_detail_read_button),
            variant = ButtonVariant.Primary,
            onClick = onRead,
            modifier = Modifier.fillMaxWidth(),
        )
        ReadStatusButtons(state, onSetRead)

        val mediaType = overview.mediaType
        if (mediaType != null) {
            Spacer(modifier = Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(16.dp))
            MetadataRow(label = stringResource(R.string.book_detail_format_label), value = formatMediaType(mediaType))
        }
    }
}

@Composable
private fun ReadStatusButtons(
    state: BookDetailUiState.Success,
    onSetRead: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.overview.readStatus != ReadStatus.READ) {
            ReadStatusButton(R.string.read_status_mark_read, !state.updating) { onSetRead(true) }
        }
        if (state.overview.readStatus != ReadStatus.UNREAD) {
            ReadStatusButton(R.string.read_status_mark_unread, !state.updating) { onSetRead(false) }
        }
    }
    if (state.updateFailed) {
        Text(
            text = stringResource(R.string.read_status_update_failed),
            style = KomrdTheme.typography.body3,
            color = KomrdTheme.colors.error,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun RowScope.ReadStatusButton(
    @StringRes text: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        text = stringResource(text),
        variant = ButtonVariant.PrimaryOutlined,
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.weight(1f),
    )
}

@Composable
private fun BookDetailHeader(
    overview: BookOverview,
    imageLoader: coil3.ImageLoader,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Cover(
            model = overview.thumbnailUrl,
            title = overview.name,
            imageLoader = imageLoader,
            onClick = null,
            modifier = Modifier.width(ThumbnailWidth),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val seriesName = overview.seriesName
            if (seriesName != null) {
                Text(
                    text = seriesName,
                    style = KomrdTheme.typography.body3,
                    color = KomrdTheme.colors.textSecondary,
                )
            }
            Text(
                text = overview.name,
                style = KomrdTheme.typography.h2,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = pluralStringResource(R.plurals.book_detail_pages, overview.pagesCount, overview.pagesCount),
                style = KomrdTheme.typography.body2,
                color = KomrdTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun MetadataRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = KomrdTheme.typography.body2, color = KomrdTheme.colors.textSecondary)
        Text(text = value, style = KomrdTheme.typography.body2)
    }
}

private fun formatMediaType(mediaType: String): String =
    when {
        mediaType.contains("zip", ignoreCase = true) -> "CBZ"
        mediaType.contains("rar", ignoreCase = true) -> "CBR"
        mediaType.contains("pdf", ignoreCase = true) -> "PDF"
        mediaType.contains("epub", ignoreCase = true) -> "EPUB"
        else -> mediaType
    }
