@file:Suppress("TooManyFunctions")

package dev.komrd.feature.reader

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.ButtonVariant
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.progressindicators.CircularProgressIndicator
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookMediaProfile
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.BookPageImage
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.Server
import dev.komrd.core.model.Spread
import dev.komrd.core.model.SpreadMode
import dev.komrd.core.model.planSpreads
import dev.komrd.core.prefetch.PrefetchState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable

@Suppress("LongParameterList") // Compose画面のstate+コールバック集約。既存パターンに倣う。
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    spreadMode: SpreadMode,
    server: Server?,
    imageLoader: ImageLoader?,
    bookmarkedPages: Set<Int>,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onVisiblePagesChanged: (firstIndex: Int, lastIndex: Int) -> Unit,
    onPageMeasured: PageMeasuredHandler,
    onSetSpreadMode: (SpreadMode) -> Unit,
    onSetReadingDirection: (ReadingDirection) -> Unit,
    onToggleBookmark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuVisible by remember { mutableStateOf(false) }
    val ready = state as? ReaderUiState.Ready
    // 位置の正は常にページャ側。スライダー等からは移動要求だけを送る。
    // state.currentPageへページャを追従させると、スワイプ中に遅れて届いた古い値で引き戻される。
    val jumpRequests =
        remember { MutableSharedFlow<Int>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    Box(modifier = modifier.fillMaxSize()) {
        when (state) {
            ReaderUiState.Loading ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

            is ReaderUiState.Error ->
                ErrorPane(error = state.error, onRetry = onRetry)

            is ReaderUiState.Ready -> {
                val serverNonNull = server
                val loaderNonNull = imageLoader
                if (serverNonNull != null && loaderNonNull != null) {
                    ReaderPager(
                        book = state.book,
                        readingDirection = state.readingDirection,
                        spreadMode = spreadMode,
                        currentPage = state.currentPage,
                        imageLoader = loaderNonNull,
                        menuVisible = menuVisible,
                        jumpRequests = jumpRequests,
                        onVisiblePagesChanged = onVisiblePagesChanged,
                        onPageMeasured = onPageMeasured,
                        onMenuToggle = { menuVisible = !menuVisible },
                    )
                }
            }
        }
        if (ready != null) {
            // メニューの表示中は、同じ内容をメニューの中に出す。
            if (!menuVisible) {
                PrefetchIndicator(
                    state = ready.prefetchState,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                )
            }
            ReaderOverlayBars(
                visible = menuVisible,
                book = ready.book,
                currentPage = ready.currentPage,
                readingDirection = ready.readingDirection,
                spreadMode = spreadMode,
                prefetchState = ready.prefetchState,
                imageLoader = imageLoader,
                bookmarkedPages = bookmarkedPages,
                onBack = onBack,
                onCurrentPageChanged = { jumpRequests.tryEmit(it) },
                onSetSpreadMode = onSetSpreadMode,
                onSetReadingDirection = onSetReadingDirection,
                onToggleBookmark = onToggleBookmark,
            )
        }
    }
}

@Suppress("LongParameterList") // ページャ種別の分岐でstate+コールバックが集約。既存パターンに倣う。
@Composable
private fun ReaderPager(
    book: BookDetail,
    readingDirection: ReadingDirection,
    spreadMode: SpreadMode,
    currentPage: Int,
    imageLoader: ImageLoader,
    menuVisible: Boolean,
    jumpRequests: Flow<Int>,
    onVisiblePagesChanged: (firstIndex: Int, lastIndex: Int) -> Unit,
    onPageMeasured: PageMeasuredHandler,
    onMenuToggle: () -> Unit,
) {
    when (readingDirection) {
        ReadingDirection.LEFT_TO_RIGHT, ReadingDirection.RIGHT_TO_LEFT ->
            HorizontalSpreadPager(
                book = book,
                readingDirection = readingDirection,
                spreadMode = spreadMode,
                currentPage = currentPage,
                imageLoader = imageLoader,
                menuVisible = menuVisible,
                jumpRequests = jumpRequests,
                onVisiblePagesChanged = onVisiblePagesChanged,
                onPageMeasured = onPageMeasured,
                onMenuToggle = onMenuToggle,
            )

        ReadingDirection.VERTICAL ->
            VerticalReaderPager(
                book = book,
                currentPage = currentPage,
                imageLoader = imageLoader,
                jumpRequests = jumpRequests,
                onVisiblePagesChanged = onVisiblePagesChanged,
                onMenuToggle = onMenuToggle,
            )

        ReadingDirection.WEBTOON ->
            WebtoonReaderPager(
                book = book,
                currentPage = currentPage,
                imageLoader = imageLoader,
                jumpRequests = jumpRequests,
                onVisiblePagesChanged = onVisiblePagesChanged,
                onPageMeasured = onPageMeasured,
                onMenuToggle = onMenuToggle,
            )
    }
}

@Suppress("LongParameterList") // ページャのstate+コールバック集約。既存パターンに倣う。
@Composable
private fun HorizontalSpreadPager(
    book: BookDetail,
    readingDirection: ReadingDirection,
    spreadMode: SpreadMode,
    currentPage: Int,
    imageLoader: ImageLoader,
    menuVisible: Boolean,
    jumpRequests: Flow<Int>,
    onVisiblePagesChanged: (firstIndex: Int, lastIndex: Int) -> Unit,
    onPageMeasured: PageMeasuredHandler,
    onMenuToggle: () -> Unit,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val spreadActive =
        spreadMode == SpreadMode.ALWAYS ||
            (spreadMode == SpreadMode.LANDSCAPE_ONLY && isLandscape)
    val spreads =
        remember(book.pages, readingDirection, spreadActive) {
            planSpreads(book.pages, readingDirection, spreadActive)
        }
    val spreadIndexOf = { page: Int -> spreads.indexOfFirst { page in it.pageIndices }.coerceAtLeast(0) }
    // 回転や見開き切替で分割が変わると同じindexが別ページを指すため、現在ページから作り直す。
    val pagerState = remember(spreads) { PagerState(currentPage = spreadIndexOf(currentPage)) { spreads.size } }
    val scope = rememberCoroutineScope()
    ReportVisiblePages(pagerState, onVisiblePagesChanged) {
        val visible = spreads[pagerState.currentPage.coerceIn(spreads.indices)].pageIndices
        visible.first() to visible.last()
    }
    LaunchedEffect(pagerState) {
        jumpRequests.collect { pagerState.scrollToPage(spreadIndexOf(it)) }
    }
    ReaderTapArea(
        onMenuToggle = onMenuToggle,
        // メニュー表示中は左右タップでページ移動しない(中央で閉じる)。
        onMove =
            if (menuVisible) {
                null
            } else {
                { delta ->
                    val target = (pagerState.currentPage + delta).coerceIn(spreads.indices)
                    scope.launch { pagerState.scrollToPage(target) }
                }
            },
        isRtl = readingDirection.isRtl,
    ) { onPageTap ->
        HorizontalPager(
            state = pagerState,
            reverseLayout = readingDirection.isRtl,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { spreadIndex ->
            SpreadView(
                spread = spreads[spreadIndex],
                pages = book.pages,
                readingDirection = readingDirection,
                serverId = book.serverId,
                bookId = book.id,
                mediaProfile = book.mediaProfile,
                imageLoader = imageLoader,
                onPageTap = onPageTap,
                onPageMeasured = onPageMeasured,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** ページャの表示範囲を通知する。初期位置は呼出側が渡した値なので通知しない。 */
@Composable
private fun ReportVisiblePages(
    scrollState: Any,
    onVisiblePagesChanged: (firstIndex: Int, lastIndex: Int) -> Unit,
    visiblePages: () -> Pair<Int, Int>,
) {
    val currentOnChanged by rememberUpdatedState(onVisiblePagesChanged)
    LaunchedEffect(scrollState) {
        snapshotFlow(visiblePages).drop(1).collect { (first, last) -> currentOnChanged(first, last) }
    }
}

/**
 * 1スプレッドの描画。単独は1枚、2ページは`Row`で並べる。ペア内順序は[Spread.pageIndices](読書順)のまま
 * 並べ、読書方向で`LayoutDirection`を切替(LTR=先頭が左 / RTL=先頭が右)。
 */
@Suppress("LongParameterList") // Composeのstate+画像取得引数集約。既存パターンに倣う。
@Composable
private fun SpreadView(
    spread: Spread,
    pages: List<BookPage>,
    readingDirection: ReadingDirection,
    serverId: String,
    bookId: String,
    mediaProfile: BookMediaProfile,
    imageLoader: ImageLoader,
    onPageTap: PageTapHandler,
    onPageMeasured: PageMeasuredHandler,
    modifier: Modifier = Modifier,
) {
    if (spread.isSingle) {
        val page = pages[spread.firstIndex]
        ReaderPage(
            image =
                BookPageImage(
                    serverId = serverId,
                    bookId = bookId,
                    pageNumber = page.number,
                    url = pageImageUrl(page, mediaProfile),
                    variant = pageImageVariant(mediaProfile),
                ),
            imageLoader = imageLoader,
            onTap = onPageTap,
            onMeasured = onPageMeasured,
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    val layoutDirection = if (readingDirection.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        Row(modifier = modifier.fillMaxSize()) {
            spread.pageIndices.forEach { pageIndex ->
                val page = pages[pageIndex]
                ReaderPage(
                    image =
                        BookPageImage(
                            serverId = serverId,
                            bookId = bookId,
                            pageNumber = page.number,
                            url = pageImageUrl(page, mediaProfile),
                            variant = pageImageVariant(mediaProfile),
                        ),
                    imageLoader = imageLoader,
                    onTap = onPageTap,
                    onMeasured = onPageMeasured,
                    modifier = Modifier.weight(1f).fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun VerticalReaderPager(
    book: BookDetail,
    currentPage: Int,
    imageLoader: ImageLoader,
    jumpRequests: Flow<Int>,
    onVisiblePagesChanged: (firstIndex: Int, lastIndex: Int) -> Unit,
    onMenuToggle: () -> Unit,
) {
    val pagerState =
        remember(book.serverId, book.id) { PagerState(currentPage = currentPage) { book.pagesCount } }
    ReportVisiblePages(pagerState, onVisiblePagesChanged) { pagerState.currentPage to pagerState.currentPage }
    LaunchedEffect(pagerState) {
        jumpRequests.collect { pagerState.scrollToPage(it) }
    }
    ReaderTapArea(onMenuToggle = onMenuToggle, onMove = null, isRtl = false) { onPageTap ->
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            val page = book.pages[pageIndex]
            ReaderPage(
                image =
                    BookPageImage(
                        serverId = book.serverId,
                        bookId = book.id,
                        pageNumber = page.number,
                        url = pageImageUrl(page, book.mediaProfile),
                        variant = pageImageVariant(book.mediaProfile),
                    ),
                imageLoader = imageLoader,
                onTap = onPageTap,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun WebtoonReaderPager(
    book: BookDetail,
    currentPage: Int,
    imageLoader: ImageLoader,
    jumpRequests: Flow<Int>,
    onVisiblePagesChanged: (firstIndex: Int, lastIndex: Int) -> Unit,
    onPageMeasured: PageMeasuredHandler,
    onMenuToggle: () -> Unit,
) {
    // 寸法が後から分かるとbookは変わる。読んでいる位置は本が変わるまで保つ。
    val listState = remember(book.serverId, book.id) { LazyListState(firstVisibleItemIndex = currentPage) }
    ReportVisiblePages(listState, onVisiblePagesChanged) {
        val first = listState.firstVisibleItemIndex
        // 最終ページが画面より短いと先頭には来ないため、下端まで見えたら最終ページ到達とみなす。
        first to if (listState.isLastItemFullyVisible()) book.pages.lastIndex else first
    }
    LaunchedEffect(listState) {
        jumpRequests.collect { listState.scrollToItem(it) }
    }
    ReaderTapArea(onMenuToggle = onMenuToggle, onMove = null, isRtl = false) { onPageTap ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            items(book.pagesCount, key = { index -> book.pages[index].number }) { index ->
                val page = book.pages[index]
                ReaderPage(
                    image =
                        BookPageImage(
                            serverId = book.serverId,
                            bookId = book.id,
                            pageNumber = page.number,
                            url = pageImageUrl(page, book.mediaProfile),
                            variant = pageImageVariant(book.mediaProfile),
                        ),
                    imageLoader = imageLoader,
                    onTap = onPageTap,
                    onMeasured = onPageMeasured,
                    // 読込前に高さが0だと全ページが画面内と判定され、一括で読み込まれる。
                    modifier = Modifier.fillMaxWidth().aspectRatio(page.aspectRatio),
                )
            }
        }
    }
}

private fun LazyListState.isLastItemFullyVisible(): Boolean {
    val last = layoutInfo.visibleItemsInfo.lastOrNull() ?: return false
    return last.index == layoutInfo.totalItemsCount - 1 &&
        last.offset + last.size <= layoutInfo.viewportEndOffset
}

private val BookPage.aspectRatio: Float
    get() {
        val w = width ?: 0
        val h = height ?: 0
        return if (w > 0 && h > 0) w.toFloat() / h else DEFAULT_PAGE_ASPECT
    }

private const val DEFAULT_PAGE_ASPECT = 0.7f

private fun pageImageUrl(
    page: BookPage,
    mediaProfile: BookMediaProfile,
): String = if (mediaProfile == BookMediaProfile.PDF) "${page.url}?convert=jpeg" else page.url

private fun pageImageVariant(mediaProfile: BookMediaProfile): String =
    when (mediaProfile) {
        BookMediaProfile.PDF -> "jpeg"
        else -> "full"
    }

/** 表示できた画像の大きさ。縮小して読み込まれるため、縦横比だけが正しい。 */
internal typealias PageMeasuredHandler = (pageNumber: Int, width: Int, height: Int) -> Unit

/** ページ内のタップ位置。見開きではページごとに座標系が異なるため、レイアウト座標を添えて渡す。 */
private typealias PageTapHandler = (page: LayoutCoordinates, offset: Offset) -> Unit

/**
 * 画面を横3分割したタップ操作。左右でページ移動、中央でメニュー。
 * 検出は各[ReaderPage]が行う。全面に透明レイヤーを重ねると下のスワイプとズームが効かなくなる。
 */
@Composable
private fun ReaderTapArea(
    onMenuToggle: () -> Unit,
    onMove: ((Int) -> Unit)?,
    isRtl: Boolean,
    content: @Composable (onPageTap: PageTapHandler) -> Unit,
) {
    var area by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(modifier = Modifier.fillMaxSize().onPlaced { area = it }) {
        content { page, offset ->
            area?.let { container ->
                val x = container.localPositionOf(page, offset).x
                val third = container.size.width / 3f
                when {
                    x < third -> onMove?.invoke(if (isRtl) 1 else -1)
                    x > 2 * third -> onMove?.invoke(if (isRtl) -1 else 1)
                    else -> onMenuToggle()
                }
            }
        }
    }
}

@Composable
private fun ReaderPage(
    image: BookPageImage,
    imageLoader: ImageLoader,
    onTap: PageTapHandler,
    modifier: Modifier = Modifier,
    onMeasured: PageMeasuredHandler? = null,
) {
    // zoomableは初回のonClickを保持し続けるため、最新のハンドラはStateから読む。
    val currentOnTap by rememberUpdatedState(onTap)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var retryKey by remember { mutableIntStateOf(0) }
    var painterState by remember {
        mutableStateOf<coil3.compose.AsyncImagePainter.State>(coil3.compose.AsyncImagePainter.State.Empty)
    }
    val zoomableState = rememberZoomableState()
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        key(retryKey) {
            coil3.compose.AsyncImage(
                model = image,
                contentDescription = null,
                imageLoader = imageLoader,
                onState = { state ->
                    painterState = state
                    if (state is coil3.compose.AsyncImagePainter.State.Success) {
                        onMeasured?.invoke(image.pageNumber, state.result.image.width, state.result.image.height)
                    }
                },
                contentScale = ContentScale.Fit,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .onPlaced { coordinates = it }
                        .zoomable(
                            state = zoomableState,
                            onClick = { offset -> coordinates?.let { currentOnTap(it, offset) } },
                            // ダブルタップを受けると、判定待ちの分だけページ送りのタップが遅れる。
                            onDoubleClick = null,
                        ),
            )
        }
        when (painterState) {
            is coil3.compose.AsyncImagePainter.State.Loading ->
                CircularProgressIndicator()

            is coil3.compose.AsyncImagePainter.State.Error ->
                Button(
                    text = stringResource(R.string.reader_page_retry_button),
                    variant = ButtonVariant.Ghost,
                    onClick = { retryKey++ },
                )

            else -> Unit
        }
    }
}

@Composable
private fun ErrorPane(
    error: dev.komrd.core.common.error.KomgaError,
    onRetry: () -> Unit,
) {
    val message =
        when (error) {
            is dev.komrd.core.common.error.KomgaError.Unauthorized ->
                stringResource(R.string.reader_error_unauthorized)

            is dev.komrd.core.common.error.KomgaError.UntrustedCertificate ->
                stringResource(R.string.reader_error_untrusted_certificate)

            is dev.komrd.core.common.error.KomgaError.Network ->
                stringResource(R.string.reader_error_network)

            else -> stringResource(R.string.reader_error_generic)
        }
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(message, style = KomrdTheme.typography.body2)
        Button(
            text = stringResource(R.string.reader_error_retry_button),
            variant = ButtonVariant.Ghost,
            onClick = onRetry,
            modifier = Modifier.padding(top = 48.dp),
        )
    }
}

@Composable
private fun PrefetchIndicator(
    state: PrefetchState,
    modifier: Modifier = Modifier,
) {
    if (state is PrefetchState.Running) {
        Box(
            modifier =
                modifier
                    .background(
                        color = KomrdTheme.colors.surface.copy(alpha = 0.8f),
                        shape = RoundedCornerShape(8.dp),
                    ).padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text =
                    stringResource(
                        R.string.reader_prefetch_progress,
                        state.total - state.remaining,
                        state.total,
                    ),
                style = KomrdTheme.typography.label3,
                color = KomrdTheme.colors.textSecondary,
            )
        }
    }
}
