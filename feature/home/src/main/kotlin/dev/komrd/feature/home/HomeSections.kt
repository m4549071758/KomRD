package dev.komrd.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.cover.Cover
import dev.komrd.core.designsystem.components.cover.CoverShape
import dev.komrd.core.designsystem.components.cover.ProgressBar
import dev.komrd.core.designsystem.components.cover.accentColorOf
import dev.komrd.core.model.Book
import kotlin.math.roundToInt

private val ScreenPadding = 16.dp
private val HeroCoverWidth = 156.dp
private val RowCoverWidth = 104.dp

/** 表紙を1としたときの、題名とボタンの幅。 */
private const val HERO_TEXT_WEIGHT = 1.2f

/** 先頭の読みかけを大きく見せ、残りの読みかけ、次に読む巻、最近読んだ本を横に並べる。 */
@Suppress("LongParameterList") // 一覧と操作のコールバック集約。
@Composable
internal fun HomeSections(
    inProgress: LazyPagingItems<Book>,
    nextUp: LazyPagingItems<Book>,
    read: LazyPagingItems<Book>,
    imageLoader: ImageLoader,
    onOpenBook: (Book) -> Unit,
    onContinueReading: (Book) -> Unit,
    onAccentChanged: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        if (inProgress.itemCount > 0) {
            item(key = "hero") {
                inProgress[0]?.let { book ->
                    ContinueReading(book, imageLoader, onOpenBook, onContinueReading, onAccentChanged)
                }
            }
        }
        if (inProgress.itemCount > 1) {
            item(key = "in-progress") {
                BookRow(stringResource(R.string.home_in_progress_header), inProgress, 1, imageLoader, onOpenBook)
            }
        }
        if (nextUp.itemCount > 0) {
            item(key = "next-up") {
                BookRow(stringResource(R.string.home_next_up_header), nextUp, 0, imageLoader, onOpenBook)
            }
        }
        if (read.itemCount > 0) {
            item(key = "read") {
                BookRow(stringResource(R.string.home_recently_read_header), read, 0, imageLoader, onOpenBook)
            }
        }
    }
}

@Composable
private fun ContinueReading(
    book: Book,
    imageLoader: ImageLoader,
    onOpenBook: (Book) -> Unit,
    onContinueReading: (Book) -> Unit,
    onAccentChanged: (Color) -> Unit,
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Cover(
            model =
                remember(book.thumbnailUrl) {
                    // 代表色を読み取るため、画素を読めるBitmapで受け取る。
                    ImageRequest
                        .Builder(context)
                        .data(book.thumbnailUrl)
                        .allowHardware(false)
                        .build()
                },
            title = book.name,
            imageLoader = imageLoader,
            onClick = { onOpenBook(book) },
            onImageLoaded = { onAccentChanged(accentColorOf(it)) },
            // 狭い画面では、右の題名とボタンの幅を優先して縮む。
            modifier =
                Modifier
                    .weight(1f, fill = false)
                    .widthIn(max = HeroCoverWidth)
                    .shadow(16.dp, CoverShape),
        )
        Column(modifier = Modifier.weight(HERO_TEXT_WEIGHT).fillMaxHeight()) {
            Text(
                text = stringResource(R.string.home_continue_reading_header),
                style = KomrdTheme.typography.body3,
                color = KomrdTheme.colors.textSecondary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = book.name,
                style = KomrdTheme.typography.h2,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            book.progress?.let { progress ->
                ProgressBar(progress = progress, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                Text(
                    text = progressLabel(book, progress),
                    style = KomrdTheme.typography.body3,
                    color = KomrdTheme.colors.textSecondary,
                )
            }
            Spacer(Modifier.weight(1f).padding(top = 12.dp))
            Button(text = stringResource(R.string.home_resume_button), onClick = { onContinueReading(book) })
        }
    }
}

/** EPUBのページ数は画面のページと一致しないため、割合で示す。 */
@Composable
private fun progressLabel(
    book: Book,
    progress: Float,
): String {
    val page = book.lastReadPage
    val count = book.pagesCount
    return if (book.isEpub || page == null || count == null) {
        stringResource(R.string.home_percent_progress, (progress * 100).roundToInt())
    } else {
        stringResource(R.string.home_page_progress, page, count)
    }
}

/** [from]番目からの本を横に並べる。 */
@Composable
private fun BookRow(
    title: String,
    books: LazyPagingItems<Book>,
    from: Int,
    imageLoader: ImageLoader,
    onOpenBook: (Book) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = title,
            style = KomrdTheme.typography.h3,
            modifier = Modifier.padding(horizontal = ScreenPadding).semantics { heading() },
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = ScreenPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(books.itemCount - from, key = { index -> books.peek(index + from)?.id ?: index }) { index ->
                books[index + from]?.let { book ->
                    Cover(
                        model = book.thumbnailUrl,
                        title = book.name,
                        imageLoader = imageLoader,
                        onClick = { onOpenBook(book) },
                        progress = book.progress,
                        modifier = Modifier.width(RowCoverWidth),
                    )
                }
            }
        }
    }
}
