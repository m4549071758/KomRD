package dev.komrd.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.bookmark.BookmarkRepository
import dev.komrd.core.data.library.KomgaImageLoaders
import dev.komrd.core.data.prefetch.NextBookResolver
import dev.komrd.core.data.reader.ReaderRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.datastore.PrefetchSettingsStore
import dev.komrd.core.datastore.ReadingDirectionStore
import dev.komrd.core.datastore.SpreadModeStore
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.Server
import dev.komrd.core.model.SpreadMode
import dev.komrd.core.prefetch.BackgroundFetchPolicy
import dev.komrd.core.prefetch.PrefetchContext
import dev.komrd.core.prefetch.PrefetchContextStore
import dev.komrd.core.prefetch.PrefetchController
import dev.komrd.core.prefetch.PrefetchState
import dev.komrd.core.prefetch.di.ApplicationScope
import dev.komrd.core.sync.PendingPage
import dev.komrd.core.sync.ReadProgressSyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ReaderUiState {
    data object Loading : ReaderUiState

    data class Error(
        val error: KomgaError,
    ) : ReaderUiState

    data class Ready(
        val book: BookDetail,
        val readingDirection: ReadingDirection,
        val currentPage: Int,
        val server: Server,
        val prefetchState: PrefetchState = PrefetchState.Idle,
    ) : ReaderUiState
}

@OptIn(kotlinx.coroutines.FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
@Suppress("TooManyFunctions")
class ReaderViewModel
    @Inject
    @Suppress("LongParameterList")
    constructor(
        private val serverRepository: ServerRepository,
        private val readerRepository: ReaderRepository,
        private val readingDirectionStore: ReadingDirectionStore,
        private val spreadModeStore: SpreadModeStore,
        private val imageLoaders: KomgaImageLoaders,
        private val readProgressSyncEngine: ReadProgressSyncEngine,
        private val prefetchController: PrefetchController,
        private val prefetchSettingsStore: PrefetchSettingsStore,
        private val prefetchContextStore: PrefetchContextStore,
        private val nextBookResolver: NextBookResolver,
        private val backgroundFetchPolicy: BackgroundFetchPolicy,
        private val bookmarkRepository: BookmarkRepository,
        @ApplicationScope private val applicationScope: CoroutineScope,
    ) : ViewModel() {
        /** 表示中の範囲。見開きでは2ページにまたがる。 */
        private data class VisiblePages(
            val first: Int,
            val last: Int,
        )

        private val uiStateFlow = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
        val uiState: StateFlow<ReaderUiState> = uiStateFlow.asStateFlow()

        /**
         * 現在のServer+Bookのペア([boundServerId]/[boundBookId]確定時に設定)。
         * [bookmarkedPages]の購読起点。null = 未bindで空集合。
         */
        private val boundPairFlow = MutableStateFlow<Pair<String, String>?>(null)
        val spreadMode: StateFlow<SpreadMode> =
            spreadModeStore.spreadMode
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.Eagerly,
                    initialValue = SpreadMode.LANDSCAPE_ONLY,
                )
        val bookmarkedPages: StateFlow<Set<Int>> =
            boundPairFlow
                .filterNotNull()
                .flatMapLatest { (serverId, bookId) ->
                    bookmarkRepository
                        .observe(serverId, bookId)
                        .map { bookmarks -> bookmarks.map { it.pageNumber }.toSet() }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.Eagerly,
                    initialValue = emptySet(),
                )

        private var boundServerId: String? = null
        private var boundBookId: String? = null
        private var boundReadListId: String? = null

        // 読書方向のlive再解決用に直近に読み込んだBookを保持(②Series値の有無判定)。
        private var loadedBook: BookDetail? = null

        private var loadJob: Job? = null
        private var prefetchStateJob: Job? = null
        private var dimensionsJob: Job? = null

        // 進捗同期のsettleキュー。ユーザ操作でsetCurrentPageされた位置のみ入り、debounce後に同期。
        private val settleFlow = MutableStateFlow<VisiblePages?>(null)

        private var visiblePages = VisiblePages(0, 0)

        // 送信が済んでいない位置。送信前に画面を閉じた場合はonClearedで送る。
        private var unsyncedPages: VisiblePages? = null

        // M4: 実行文脈保存キュー。ページ番号(BookPage.number)をdebounceしてPrefetchContextStoreへ保存。
        private val contextSaveFlow = MutableStateFlow<Int?>(null)
        private var savedContext: PrefetchContext? = null

        init {
            // グローバル既定(③)変更を監視。現Bookが②Series値を持たない場合のみReady.readingDirectionをlive更新
            // (②がある場合はそちらが優先されるので変更不要)。pager種別が切り替わるがcurrentPageは保持で再seek。
            viewModelScope.launch {
                readingDirectionStore.readingDirection.collect { global ->
                    val current = uiStateFlow.value as? ReaderUiState.Ready
                    val book = loadedBook
                    if (current != null && book?.readingDirection == null) {
                        uiStateFlow.value = current.copy(readingDirection = global)
                    }
                }
            }
            // スクロール/スクラブ中の中間ページはdebounceで吸収し、着地ページのみ送る。
            // ロード時の初期ページはsettleFlowへ入れない(サーバ保存進捗を上書きしない)。
            viewModelScope.launch {
                settleFlow
                    .filterNotNull()
                    .debounce(SETTLE_DEBOUNCE_MS)
                    .distinctUntilChanged()
                    .collect { pages -> syncCurrent(pages) }
            }
            // M4: 実行文脈保存。currentPageをdebounceしてContextStoreへ反映（プロセスkill後のresume用）。
            viewModelScope.launch {
                contextSaveFlow
                    .filterNotNull()
                    .debounce(CONTEXT_SAVE_DEBOUNCE_MS)
                    .distinctUntilChanged()
                    .collect { page ->
                        val ctx = savedContext?.copy(currentPage = page) ?: return@collect
                        savedContext = ctx
                        prefetchContextStore.save(ctx)
                    }
            }
        }

        fun bind(
            serverId: String,
            bookId: String,
            readListId: String? = null,
        ) {
            if (boundServerId == serverId && boundBookId == bookId && boundReadListId == readListId) return
            boundServerId = serverId
            boundBookId = bookId
            boundReadListId = readListId
            boundPairFlow.value = serverId to bookId
            load(serverId, bookId, readListId)
        }

        /** [Error]時の再取得。 */
        fun retry() {
            val serverId = boundServerId ?: return
            val bookId = boundBookId ?: return
            load(serverId, bookId, boundReadListId)
        }

        /** [lastVisibleIndex]は同時に見えている末尾ページ。見開きや縦読みで最終ページに達したかの判定に使う。 */
        fun setCurrentPage(
            index: Int,
            lastVisibleIndex: Int = index,
        ) {
            val current = uiStateFlow.value as? ReaderUiState.Ready ?: return
            val lastPage =
                current.book.pages.lastIndex
                    .coerceAtLeast(0)
            val first = index.coerceIn(0, lastPage)
            val pages = VisiblePages(first, lastVisibleIndex.coerceIn(first, lastPage))
            if (pages == visiblePages) return
            visiblePages = pages
            unsyncedPages = pages
            settleFlow.value = pages
            if (first != current.currentPage) moveTo(current, first)
        }

        private fun moveTo(
            current: ReaderUiState.Ready,
            first: Int,
        ) {
            uiStateFlow.value = current.copy(currentPage = first)
            val pageNumber = current.book.pageNumberAt(first)
            contextSaveFlow.value = pageNumber
            // startが済むまでは前に読んでいたBookに束縛されている。現在位置はstart時に渡す。
            if (prefetchController.isBoundTo(current.book)) prefetchController.onPageChanged(pageNumber)
        }

        fun setSpreadMode(mode: SpreadMode) {
            viewModelScope.launch { spreadModeStore.set(mode) }
        }

        /**
         * 読書方向のグローバル既定(③)を更新（読書中メニューの読書設定）。
         * 現Bookが②Series値を持たない場合は本VMのinit collectorがReady.readingDirectionをlive更新する。
         * ②があるBookでは本設定は現Bookに影響しない(グローバル既定のみ変わる)。
         */
        fun setReadingDirection(direction: ReadingDirection) {
            viewModelScope.launch { readingDirectionStore.set(direction) }
        }

        fun imageLoaderFor(server: Server): ImageLoader = imageLoaders.forServer(server)

        fun toggleBookmark() {
            val current = uiStateFlow.value as? ReaderUiState.Ready ?: return
            val pageNumber = current.book.pageNumberAt(current.currentPage)
            viewModelScope.launch {
                bookmarkRepository.toggle(current.server.id, current.book.id, pageNumber)
            }
        }

        private suspend fun syncCurrent(pages: VisiblePages) {
            val current = uiStateFlow.value as? ReaderUiState.Ready ?: return
            val book = current.book
            readProgressSyncEngine.sync(
                server = current.server,
                bookId = book.id,
                page = book.pageNumberAt(pages.last),
                completed = pages.last >= book.pagesCount - 1,
            )
            if (unsyncedPages == pages) unsyncedPages = null
        }

        private fun BookDetail.pageNumberAt(index: Int): Int = pages.getOrNull(index)?.number ?: (index + 1)

        private fun PrefetchController.isBoundTo(book: BookDetail): Boolean {
            val sameServer = boundServerId == book.serverId
            return sameServer && boundBookId == book.id
        }

        private fun load(
            serverId: String,
            bookId: String,
            readListId: String? = null,
        ) {
            loadJob?.cancel()
            dimensionsJob?.cancel()
            uiStateFlow.value = ReaderUiState.Loading
            loadJob =
                viewModelScope.launch {
                    val server = serverRepository.byId(serverId)
                    if (server == null) {
                        uiStateFlow.value = ReaderUiState.Error(KomgaError.Unknown("Server $serverId not found"))
                        return@launch
                    }
                    // この本の未送信の進捗を先に送り、サーバから読み取る再開位置を最新にする。
                    val unsent = readProgressSyncEngine.flushBook(server, bookId)
                    // 他の本の分は読書の開始を待たせない。
                    applicationScope.launch { readProgressSyncEngine.flushPending(server) }
                    when (val result = readerRepository.loadBook(server, bookId)) {
                        is KomgaResult.Success -> {
                            if (result.value.pages.isEmpty()) {
                                val error = KomgaError.Unknown("Book $bookId has no readable pages")
                                uiStateFlow.value = ReaderUiState.Error(error)
                                return@launch
                            }
                            loadedBook = result.value
                            val globalDefault = readingDirectionStore.readingDirection.first()
                            val direction = result.value.readingDirection ?: globalDefault
                            val initialPage =
                                result.value.pages
                                    .indexOfFirst { it.number == resumePage(result.value, unsent) }
                                    .coerceAtLeast(0)
                            visiblePages = VisiblePages(initialPage, initialPage)
                            uiStateFlow.value =
                                ReaderUiState.Ready(
                                    book = result.value,
                                    readingDirection = direction,
                                    currentPage = initialPage,
                                    server = server,
                                )
                            fillDimensions(server, result.value)
                            startPrefetch(server, result.value, readListId)
                        }
                        is KomgaResult.Failure ->
                            uiStateFlow.value = ReaderUiState.Error(result.error)
                    }
                }
        }

        /** 送れずに残った進捗は、サーバの記録より後に読んだ位置なので優先する。 */
        private fun resumePage(
            book: BookDetail,
            unsent: PendingPage?,
        ): Int? = if (unsent != null) unsent.page.takeUnless { unsent.completed } else book.lastReadPage

        /**
         * 見開きの判定やWebtoonの高さに使う寸法を、表示を始めてから補う。使わない表示方法の間は調べない。
         * 未表示のページの取得を伴うため、先読みが許されない間は保存済みの画像だけを調べる。
         */
        private fun fillDimensions(
            server: Server,
            book: BookDetail,
        ) {
            dimensionsJob?.cancel()
            if (book.pages.all { it.hasDimensions }) return
            val direction = uiStateFlow.filterIsInstance<ReaderUiState.Ready>().map { it.readingDirection }
            val needed = combine(direction, spreadModeStore.spreadMode, ::needsDimensions)
            dimensionsJob =
                viewModelScope.launch {
                    combine(needed, backgroundFetchPolicy.allowed) { isNeeded, allowed -> allowed.takeIf { isNeeded } }
                        .distinctUntilChanged()
                        .collectLatest { allowed -> if (allowed != null) resolveDimensions(server, !allowed) }
                }
        }

        private suspend fun resolveDimensions(
            server: Server,
            cachedOnly: Boolean,
        ) {
            // 前回の途中まで分かった寸法を引き継ぐ。
            val book = (uiStateFlow.value as? ReaderUiState.Ready)?.book ?: return
            readerRepository
                .resolveDimensions(server, book, visiblePages.first, cachedOnly)
                .conflate()
                .collect { resolved ->
                    updatePages { index, page -> if (page.hasDimensions) page else resolved[index] }
                    // 1組ごとに画面を組み直さないよう、まとめて反映する。
                    delay(DIMENSION_UPDATE_INTERVAL_MS)
                }
        }

        /** 表示できた画像の大きさ。寸法の無いページなら、通信せずに補える。 */
        fun onPageMeasured(
            pageNumber: Int,
            width: Int,
            height: Int,
        ) {
            val pages = (uiStateFlow.value as? ReaderUiState.Ready)?.book?.pages.orEmpty()
            val isMissing = pages.any { it.number == pageNumber && !it.hasDimensions }
            if (!isMissing || width <= 0 || height <= 0) return
            updatePages { _, page ->
                if (page.number == pageNumber) page.copy(width = width, height = height) else page
            }
        }

        private fun updatePages(transform: (index: Int, page: BookPage) -> BookPage) {
            val current = uiStateFlow.value as? ReaderUiState.Ready ?: return
            uiStateFlow.value = current.copy(book = current.book.copy(pages = current.book.pages.mapIndexed(transform)))
        }

        private val BookPage.hasDimensions: Boolean get() = width != null && height != null

        private fun needsDimensions(
            direction: ReadingDirection,
            spreadMode: SpreadMode,
        ): Boolean =
            when (direction) {
                ReadingDirection.LEFT_TO_RIGHT, ReadingDirection.RIGHT_TO_LEFT -> spreadMode != SpreadMode.OFF
                ReadingDirection.VERTICAL -> false
                ReadingDirection.WEBTOON -> true
            }

        private suspend fun startPrefetch(
            server: Server,
            book: BookDetail,
            readListId: String?,
        ) {
            prefetchStateJob?.cancel()

            if (!prefetchSettingsStore.enabled.first()) {
                prefetchController.stop()
                prefetchContextStore.clear()
                savedContext = null
                return
            }

            // 続きの巻は分かり次第加える。
            val ctx =
                PrefetchContext(
                    serverId = server.id,
                    bookId = book.id,
                    currentPage = currentPageNumber(book),
                    nextBooks = emptyList(),
                    accountKey = server.accountKey,
                )
            savedContext = ctx
            prefetchContextStore.save(ctx)

            // 同一Bookで既に稼働中（バックグラウンド継続中の再bind等）ならstartを省略し、状態観測だけ再開。
            val alreadyRunningSameBook =
                prefetchController.isBoundTo(book) &&
                    prefetchController.state.value is PrefetchState.Running

            prefetchStateJob =
                viewModelScope.launch {
                    prefetchController.state.collect { state ->
                        val current = uiStateFlow.value as? ReaderUiState.Ready
                        if (current != null) {
                            uiStateFlow.value = current.copy(prefetchState = state)
                        }
                    }
                }

            if (alreadyRunningSameBook) {
                prefetchController.onPageChanged(currentPageNumber(book))
            } else {
                prefetchController.start(server, book, currentPageNumber(book), nextBooks = emptyList())
            }
            addNextBooks(server, book, readListId)
        }

        /** 続きの巻を調べて先読みに加える。復元時に調べ直さずに済むよう、実行文脈にも残す。 */
        private suspend fun addNextBooks(
            server: Server,
            book: BookDetail,
            readListId: String?,
        ) {
            val count = prefetchSettingsStore.nextBooks.first()
            if (count <= 0) return
            backgroundFetchPolicy.allowed.first { it }
            val resolved = nextBookResolver.resolve(server, book.id, readListId, count)
            val nextBooks = (resolved as? KomgaResult.Success)?.value.orEmpty()
            val context = savedContext?.copy(nextBooks = nextBooks)
            if (nextBooks.isEmpty() || context == null) return
            prefetchController.setNextBooks(server.id, book.id, nextBooks)
            savedContext = context
            prefetchContextStore.save(context)
        }

        private fun currentPageNumber(book: BookDetail): Int = book.pageNumberAt(visiblePages.first)

        override fun onCleared() {
            super.onCleared()
            // M4: PrefetchControllerはApplication SingletonでVMライフサイクルを超えて常駐。
            // VM側の状態観測だけ切り、Controllerの稼働は Coordinator/Worker が背面時に引き継ぐ。
            prefetchStateJob?.cancel()
            unsyncedPages?.let { pages -> applicationScope.launch { syncCurrent(pages) } }
        }
    }

private const val SETTLE_DEBOUNCE_MS = 500L

/** 後から分かった寸法を画面へ反映する間隔。 */
private const val DIMENSION_UPDATE_INTERVAL_MS = 500L

/** M4: 実行文脈保存のdebounce時間。ページ送り連打の書き込み過多を防ぐ。 */
private const val CONTEXT_SAVE_DEBOUNCE_MS = 500L
