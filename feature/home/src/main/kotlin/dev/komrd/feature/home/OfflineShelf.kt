package dev.komrd.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.ButtonVariant
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.cover.Cover
import dev.komrd.core.designsystem.components.cover.CoverShape
import dev.komrd.core.model.Book
import dev.komrd.core.model.OfflineBook

/** サーバにつながらない間のホーム。端末に残っている本だけを並べる。 */
@Composable
internal fun OfflineShelf(
    books: List<OfflineBook>,
    imageLoader: ImageLoader,
    onOpenBook: (Book) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) { OfflineHeader(onRetry) }
        items(books, key = { it.book.id }) { offline ->
            Column(modifier = Modifier.clip(CoverShape).clickable { onOpenBook(offline.book) }) {
                Cover(
                    model = offline.book.thumbnailUrl,
                    title = offline.book.name,
                    imageLoader = imageLoader,
                    onClick = null,
                    progress = offline.book.progress,
                )
                Text(
                    text = offline.book.name,
                    style = KomrdTheme.typography.body3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    text = savedLabel(offline),
                    style = KomrdTheme.typography.label2,
                    color = KomrdTheme.colors.textSecondary,
                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun OfflineHeader(onRetry: () -> Unit) {
    Column {
        Text(
            text = stringResource(R.string.home_offline_message),
            style = KomrdTheme.typography.body2,
            color = KomrdTheme.colors.textSecondary,
        )
        Button(
            text = stringResource(R.string.home_retry_button),
            variant = ButtonVariant.PrimaryOutlined,
            onClick = onRetry,
            modifier = Modifier.padding(top = 12.dp, bottom = 20.dp),
        )
        Text(
            text = stringResource(R.string.home_offline_header),
            style = KomrdTheme.typography.h3,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** EPUBの保存数はファイル数のため、数は見せない。 */
@Composable
private fun savedLabel(offline: OfflineBook): String =
    when {
        offline.isComplete -> stringResource(R.string.home_offline_complete)
        offline.book.isEpub -> stringResource(R.string.home_offline_partial)
        else -> stringResource(R.string.home_offline_partial_pages, offline.savedCount, offline.totalCount)
    }
