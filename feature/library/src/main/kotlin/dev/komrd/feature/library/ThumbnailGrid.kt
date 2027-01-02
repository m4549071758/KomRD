package dev.komrd.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import coil3.ImageLoader
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.LoadErrorMessage
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.StatusMessage
import dev.komrd.core.designsystem.components.Surface
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.cover.Cover
import dev.komrd.core.designsystem.components.cover.CoverShape
import dev.komrd.core.designsystem.components.progressindicators.LinearProgressIndicator
import dev.komrd.core.model.Book
import kotlinx.coroutines.delay

private const val APPEND_RETRY_DELAY_MS = 3_000L

/** 表紙のグリッド。[showTitles]がfalseなら、題名は表紙を読み込めないときだけ表示する。 */
@Suppress("LongParameterList")
@Composable
fun <T : Any> ThumbnailGrid(
    items: LazyPagingItems<T>,
    imageLoader: ImageLoader,
    keyOf: (T) -> Any,
    thumbnailUrlOf: (T) -> String,
    labelOf: (T) -> String,
    onClick: (T) -> Unit,
    modifier: Modifier = Modifier,
    emptyMessage: String = stringResource(R.string.thumbnail_grid_empty_message),
    showTitles: Boolean = true,
    badgeOf: (T) -> String? = { null },
    progressOf: (T) -> Float? = { null },
) {
    val refresh = items.loadState.refresh
    when {
        items.itemCount > 0 ->
            Box(modifier = modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (showTitles) 14.dp else 8.dp),
                ) {
                    items(count = items.itemCount, key = items.itemKey(keyOf)) { index ->
                        items[index]?.let { item ->
                            GridCover(
                                title = labelOf(item),
                                thumbnailUrl = thumbnailUrlOf(item),
                                imageLoader = imageLoader,
                                onClick = { onClick(item) },
                                showTitle = showTitles,
                                badge = badgeOf(item),
                                progress = progressOf(item),
                            )
                        }
                    }
                }
                AppendStatus(items, Modifier.align(Alignment.TopCenter))
            }
        refresh is LoadState.Loading -> LoadingIndicator(modifier)
        refresh is LoadState.Error ->
            LoadErrorMessage(stringResource(R.string.thumbnail_grid_load_error), items::retry, modifier)
        else -> StatusMessage(emptyMessage, modifier)
    }
}

/** ブックの[ThumbnailGrid]。読みかけの進捗と、読み終えた印を表紙に重ねる。 */
@Composable
fun BookGrid(
    books: LazyPagingItems<Book>,
    imageLoader: ImageLoader,
    onBookClick: (Book) -> Unit,
    emptyMessage: String,
    modifier: Modifier = Modifier,
) {
    val readBadge = stringResource(R.string.read_status_read)
    ThumbnailGrid(
        items = books,
        imageLoader = imageLoader,
        keyOf = { it.id },
        thumbnailUrlOf = { it.thumbnailUrl },
        labelOf = { it.name },
        onClick = onBookClick,
        modifier = modifier,
        emptyMessage = emptyMessage,
        badgeOf = { book -> readBadge.takeIf { book.isRead } },
        progressOf = { it.progress },
    )
}

@Suppress("LongParameterList") // 1枚分の表示内容の集約。
@Composable
private fun GridCover(
    title: String,
    thumbnailUrl: String,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    showTitle: Boolean,
    badge: String?,
    progress: Float?,
) {
    if (!showTitle) {
        Cover(thumbnailUrl, title, imageLoader, onClick, badge = badge, progress = progress)
        return
    }
    Column(modifier = Modifier.clip(CoverShape).clickable(onClick = onClick)) {
        Cover(thumbnailUrl, title, imageLoader, onClick = null, badge = badge, progress = progress)
        Text(
            text = title,
            style = KomrdTheme.typography.body3,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp),
        )
    }
}

/** 続きの取得に失敗したら、少し待って取り直す。取得中はその旨を表示する。 */
@Composable
private fun AppendStatus(
    items: LazyPagingItems<*>,
    modifier: Modifier,
) {
    val append = items.loadState.append
    LaunchedEffect(append) {
        if (append is LoadState.Error) {
            delay(APPEND_RETRY_DELAY_MS)
            items.retry()
        }
    }
    if (append is LoadState.Error) {
        Surface(modifier = modifier.fillMaxWidth(), color = KomrdTheme.colors.secondary) {
            Column {
                Text(
                    text = stringResource(R.string.thumbnail_grid_reconnecting),
                    style = KomrdTheme.typography.label2,
                    color = KomrdTheme.colors.onSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
