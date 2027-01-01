package dev.komrd.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.paging.compose.LazyPagingItems
import coil3.ImageLoader
import dev.komrd.core.model.Series

/** シリーズの[ThumbnailGrid]。未読数を表紙に重ねる。 */
@Composable
fun SeriesGrid(
    series: LazyPagingItems<Series>,
    imageLoader: ImageLoader,
    onSeriesClick: (Series) -> Unit,
    modifier: Modifier = Modifier,
    showTitles: Boolean = true,
    emptyMessage: String = stringResource(R.string.series_grid_empty_message),
) {
    ThumbnailGrid(
        items = series,
        imageLoader = imageLoader,
        keyOf = { it.id },
        thumbnailUrlOf = { it.thumbnailUrl },
        labelOf = { it.name },
        onClick = onSeriesClick,
        modifier = modifier,
        emptyMessage = emptyMessage,
        showTitles = showTitles,
        badgeOf = { item -> item.unreadCount.takeIf { it > 0 }?.toString() },
    )
}
