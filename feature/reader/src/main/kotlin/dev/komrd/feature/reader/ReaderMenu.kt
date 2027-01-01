@file:Suppress("TooManyFunctions")

package dev.komrd.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.AlertDialog
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.ButtonVariant
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.SelectionDialog
import dev.komrd.core.designsystem.components.Slider
import dev.komrd.core.designsystem.components.Surface
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPageThumbnail
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.SpreadMode
import dev.komrd.core.prefetch.PrefetchState

private val PanelMaxWidth = 560.dp
private val ThumbnailShape = RoundedCornerShape(6.dp)
private const val THUMBNAIL_ASPECT = 0.7f

/** しおりの位置。スライダーの無彩色と見分けられる色にする。 */
private val BookmarkMarkColor = Color(0xFFE08A2B)

@Suppress("LongParameterList") // Compose画面のstate+コールバック集約。既存パターンに倣う。
@Composable
fun BoxScope.ReaderOverlayBars(
    visible: Boolean,
    book: BookDetail,
    currentPage: Int,
    readingDirection: ReadingDirection,
    spreadMode: SpreadMode,
    prefetchState: dev.komrd.core.prefetch.PrefetchState,
    imageLoader: ImageLoader?,
    bookmarkedPages: Set<Int>,
    onBack: () -> Unit,
    onCurrentPageChanged: (Int) -> Unit,
    onSetSpreadMode: (SpreadMode) -> Unit,
    onSetReadingDirection: (ReadingDirection) -> Unit,
    onToggleBookmark: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
    ) {
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = KomrdTheme.colors.background,
            shadowElevation = 6.dp,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    KomrdIcons.Back,
                    contentDescription = stringResource(R.string.reader_navigate_back_content_description),
                )
            }
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 4 },
        exit = fadeOut() + slideOutVertically { it / 4 },
        modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = PanelMaxWidth).padding(12.dp),
    ) {
        ReaderPanel(
            book = book,
            currentPage = currentPage,
            readingDirection = readingDirection,
            spreadMode = spreadMode,
            prefetchState = prefetchState,
            imageLoader = imageLoader,
            bookmarkedPages = bookmarkedPages,
            onCurrentPageChanged = onCurrentPageChanged,
            onSetSpreadMode = onSetSpreadMode,
            onSetReadingDirection = onSetReadingDirection,
            onToggleBookmark = onToggleBookmark,
        )
    }
}

@Suppress("LongParameterList") // Compose画面のstate+コールバック集約。既存パターンに倣う。
@Composable
private fun ReaderPanel(
    book: BookDetail,
    currentPage: Int,
    readingDirection: ReadingDirection,
    spreadMode: SpreadMode,
    prefetchState: PrefetchState,
    imageLoader: ImageLoader?,
    bookmarkedPages: Set<Int>,
    onCurrentPageChanged: (Int) -> Unit,
    onSetSpreadMode: (SpreadMode) -> Unit,
    onSetReadingDirection: (ReadingDirection) -> Unit,
    onToggleBookmark: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = KomrdTheme.colors.background,
        shadowElevation = 12.dp,
    ) {
        Column(
            // パネルの余白を押しても、下のページ送りが働かないようにする。
            modifier =
                Modifier
                    .pointerInput(Unit) { detectTapGestures {} }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            PanelHeader(book, currentPage, prefetchState)
            ReaderSlider(
                book = book,
                currentPage = currentPage,
                imageLoader = imageLoader,
                bookmarkedPages = bookmarkedPages,
                onPageChanged = onCurrentPageChanged,
            )
            PanelActions(
                book = book,
                currentPage = currentPage,
                readingDirection = readingDirection,
                spreadMode = spreadMode,
                bookmarkedPages = bookmarkedPages,
                onCurrentPageChanged = onCurrentPageChanged,
                onSetSpreadMode = onSetSpreadMode,
                onSetReadingDirection = onSetReadingDirection,
                onToggleBookmark = onToggleBookmark,
            )
        }
    }
}

@Composable
private fun PanelHeader(
    book: BookDetail,
    currentPage: Int,
    prefetchState: PrefetchState,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = book.name,
            style = KomrdTheme.typography.h3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text("${currentPage + 1} / ${book.pagesCount}", style = KomrdTheme.typography.label1)
    }
    if (prefetchState is PrefetchState.Running) {
        Text(
            text =
                stringResource(
                    R.string.reader_prefetch_progress,
                    prefetchState.total - prefetchState.remaining,
                    prefetchState.total,
                ),
            style = KomrdTheme.typography.body3,
            color = KomrdTheme.colors.textSecondary,
        )
    }
}

private enum class PanelDialog { DIRECTION, SPREAD, BOOKMARKS }

@Suppress("LongParameterList", "LongMethod") // 操作4つと、それぞれのダイアログの集約。
@Composable
private fun PanelActions(
    book: BookDetail,
    currentPage: Int,
    readingDirection: ReadingDirection,
    spreadMode: SpreadMode,
    bookmarkedPages: Set<Int>,
    onCurrentPageChanged: (Int) -> Unit,
    onSetSpreadMode: (SpreadMode) -> Unit,
    onSetReadingDirection: (ReadingDirection) -> Unit,
    onToggleBookmark: () -> Unit,
) {
    var dialog by remember { mutableStateOf<PanelDialog?>(null) }
    val isBookmarked = (book.pages.getOrNull(currentPage)?.number ?: (currentPage + 1)) in bookmarkedPages
    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        PanelAction(
            icon = KomrdIcons.Direction,
            label = readingDirectionShortLabel(readingDirection),
            onClick = { dialog = PanelDialog.DIRECTION },
            description = stringResource(R.string.reader_reading_direction_dialog_title),
        )
        PanelAction(
            icon = KomrdIcons.Spread,
            label = stringResource(R.string.reader_spread_mode_dialog_title),
            onClick = { dialog = PanelDialog.SPREAD },
            description = spreadModeLabel(spreadMode),
        )
        PanelAction(
            icon = if (isBookmarked) KomrdIcons.BookmarkFilled else KomrdIcons.Bookmark,
            label = stringResource(R.string.reader_bookmark_button),
            onClick = onToggleBookmark,
            description =
                stringResource(
                    if (isBookmarked) R.string.reader_bookmark_remove_button else R.string.reader_bookmark_add_button,
                ),
        )
        PanelAction(
            icon = KomrdIcons.BookmarkList,
            label = stringResource(R.string.reader_bookmark_list_button),
            onClick = { dialog = PanelDialog.BOOKMARKS },
        )
    }
    val close = { dialog = null }
    when (dialog) {
        PanelDialog.DIRECTION ->
            SelectionDialog(
                title = stringResource(R.string.reader_reading_direction_dialog_title),
                options = ReadingDirection.entries,
                current = readingDirection,
                labelOf = { readingDirectionLabel(it) },
                onDismiss = close,
                onSelect = onSetReadingDirection,
            )
        PanelDialog.SPREAD ->
            SelectionDialog(
                title = stringResource(R.string.reader_spread_mode_dialog_title),
                options = SpreadMode.entries,
                current = spreadMode,
                labelOf = { spreadModeLabel(it) },
                onDismiss = close,
                onSelect = onSetSpreadMode,
            )
        PanelDialog.BOOKMARKS ->
            BookmarkListDialog(
                book = book,
                bookmarkedPages = bookmarkedPages,
                onDismiss = close,
                onJumpToPage = { index ->
                    onCurrentPageChanged(index)
                    close()
                },
            )
        null -> Unit
    }
}

/** [description]は、見た目の[label]だけでは分からない状態や効果の読み上げ。 */
@Composable
private fun RowScope.PanelAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    description: String? = null,
) {
    Column(
        modifier =
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { if (description != null) stateDescription = description }
                .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null)
        Text(label, style = KomrdTheme.typography.body3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReaderSlider(
    book: BookDetail,
    currentPage: Int,
    imageLoader: ImageLoader?,
    bookmarkedPages: Set<Int>,
    onPageChanged: (Int) -> Unit,
) {
    val pageCount = book.pagesCount
    val last = (pageCount - 1).coerceAtLeast(0)
    var scrubbing by remember { mutableStateOf(false) }
    var scrubValue by remember { mutableIntStateOf(currentPage) }
    LaunchedEffect(currentPage) { if (!scrubbing) scrubValue = currentPage }
    val effective = (if (scrubbing) scrubValue else currentPage).coerceIn(0, last)
    // pageNumber(1-based) → 0-based index へ変換(存在しないページはスキップ)
    val bookmarkIndices =
        remember(book.pages, bookmarkedPages) {
            bookmarkedPages
                .mapNotNull { pageNumber ->
                    val idx = book.pages.indexOfFirst { it.number == pageNumber }
                    if (idx >= 0) idx else null
                }.toSet()
        }
    Column(Modifier.fillMaxWidth()) {
        if (last > 0) {
            BookmarkMarkedSlider(
                value = effective.toFloat(),
                onValueChange = { value ->
                    scrubbing = true
                    scrubValue = value.toInt()
                },
                onValueChangeFinished = {
                    onPageChanged(scrubValue.coerceIn(0, last))
                    scrubbing = false
                },
                valueRange = 0f..last.toFloat(),
                bookmarkIndices = bookmarkIndices,
            )
        }
        ThumbnailRow(
            book = book,
            currentPage = currentPage,
            scrubbing = scrubbing,
            imageLoader = imageLoader,
            onPageChanged = onPageChanged,
        )
    }
}

@Composable
private fun BookmarkMarkedSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    bookmarkIndices: Set<Int>,
    modifier: Modifier = Modifier,
) {
    val last = valueRange.endInclusive.toInt()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            modifier = Modifier.fillMaxWidth(),
        )
        // Track領域に重ねてマーカーを配置(スライダー中央縦位置に目印)。
        // thumbの遊び代は無視し、ratio * maxWidthで近似(視覚的な目安)。
        val widthPx = constraints.maxWidth.toFloat()
        bookmarkIndices.forEach { index ->
            if (last <= 0) return@forEach
            val ratio = index.toFloat() / last.toFloat()
            val xPx = ratio * widthPx
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = with(density) { xPx.toDp() })
                        .size(width = 4.dp, height = 16.dp)
                        .background(BookmarkMarkColor, RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
private fun ThumbnailRow(
    book: BookDetail,
    currentPage: Int,
    scrubbing: Boolean,
    imageLoader: ImageLoader?,
    onPageChanged: (Int) -> Unit,
) {
    val pageCount = book.pagesCount
    val window = 7
    val half = window / 2
    val start = (currentPage - half).coerceAtLeast(0)
    val end = minOf(start + window, pageCount)
    val adjustedStart = (end - window).coerceAtLeast(0)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (index in adjustedStart until end) {
            val isCurrent = index == currentPage
            val page = book.pages.getOrNull(index)
            val pageNumber = page?.number ?: (index + 1)
            // page.url=`.../pages/{n}` なので `/thumbnail` 接尾で同エンドポイントURLを導出(認証/TLSはCoil側)。
            val thumbUrl = page?.url?.let { "$it/thumbnail" }
            val model =
                if (scrubbing) {
                    null
                } else {
                    BookPageThumbnail(book.serverId, book.id, pageNumber, thumbUrl, book.mediaProfile)
                }
            ThumbnailCell(
                model = model,
                pageNumber = pageNumber,
                isCurrent = isCurrent,
                imageLoader = imageLoader,
                onClick = { onPageChanged(index) },
            )
        }
    }
}

/**
 * サムネ1セル。命中(成功)時は縮小画像、それ以外(未取得/スクラブ中)はページ番号を表示。
 * [model]切替で[remember]し直し再取得(スクラブ解除/窓移動で再評価)。
 */
@Composable
private fun RowScope.ThumbnailCell(
    model: BookPageThumbnail?,
    pageNumber: Int,
    isCurrent: Boolean,
    imageLoader: ImageLoader?,
    onClick: () -> Unit,
) {
    var state by remember(model) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val colors = KomrdTheme.colors
    val outline = if (isCurrent) colors.primary else colors.outline
    Box(
        modifier =
            Modifier
                .weight(1f)
                .aspectRatio(THUMBNAIL_ASPECT)
                .clip(ThumbnailShape)
                .background(colors.surface)
                .border(if (isCurrent) 2.dp else 1.dp, outline, ThumbnailShape)
                .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null && imageLoader != null) {
            AsyncImage(
                model = model,
                contentDescription = stringResource(R.string.reader_bookmark_jump_to_page_button_format, pageNumber),
                imageLoader = imageLoader,
                contentScale = ContentScale.Crop,
                onState = { state = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (state !is AsyncImagePainter.State.Success) {
            Text("$pageNumber", color = colors.textSecondary, style = KomrdTheme.typography.body3)
        }
    }
}

@Composable
private fun readingDirectionLabel(direction: ReadingDirection): String =
    when (direction) {
        ReadingDirection.LEFT_TO_RIGHT -> stringResource(R.string.reader_reading_direction_ltr)
        ReadingDirection.RIGHT_TO_LEFT -> stringResource(R.string.reader_reading_direction_rtl)
        ReadingDirection.VERTICAL -> stringResource(R.string.reader_reading_direction_vertical)
        ReadingDirection.WEBTOON -> stringResource(R.string.reader_reading_direction_webtoon)
    }

@Composable
private fun readingDirectionShortLabel(direction: ReadingDirection): String =
    stringResource(
        when (direction) {
            ReadingDirection.LEFT_TO_RIGHT -> R.string.reader_direction_short_ltr
            ReadingDirection.RIGHT_TO_LEFT -> R.string.reader_direction_short_rtl
            ReadingDirection.VERTICAL -> R.string.reader_direction_short_vertical
            ReadingDirection.WEBTOON -> R.string.reader_direction_short_webtoon
        },
    )

@Composable
private fun spreadModeLabel(mode: SpreadMode): String =
    when (mode) {
        SpreadMode.ALWAYS -> stringResource(R.string.reader_spread_mode_always)
        SpreadMode.LANDSCAPE_ONLY -> stringResource(R.string.reader_spread_mode_landscape_only)
        SpreadMode.OFF -> stringResource(R.string.reader_spread_mode_off)
    }

@Composable
private fun BookmarkListDialog(
    book: BookDetail,
    bookmarkedPages: Set<Int>,
    onDismiss: () -> Unit,
    onJumpToPage: (Int) -> Unit,
) {
    val entries =
        remember(book.pages, bookmarkedPages) {
            bookmarkedPages
                .mapNotNull { pageNumber ->
                    val index = book.pages.indexOfFirst { it.number == pageNumber }
                    if (index >= 0) index to pageNumber else null
                }.sortedBy { it.second }
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reader_bookmark_list_dialog_title)) },
        text = {
            if (entries.isEmpty()) {
                Text(
                    stringResource(R.string.reader_bookmark_list_empty),
                    style = KomrdTheme.typography.body2,
                )
            } else {
                LazyColumn {
                    items(entries, key = { it.second }) { (index, pageNumber) ->
                        Button(
                            text =
                                stringResource(
                                    R.string.reader_bookmark_jump_to_page_button_format,
                                    pageNumber,
                                ),
                            variant = ButtonVariant.PrimaryOutlined,
                            onClick = { onJumpToPage(index) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                text = stringResource(R.string.reader_dialog_close_button),
                variant = ButtonVariant.Ghost,
                onClick = onDismiss,
            )
        },
    )
}
