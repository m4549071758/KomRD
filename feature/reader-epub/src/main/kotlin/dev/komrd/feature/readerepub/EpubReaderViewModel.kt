package dev.komrd.feature.readerepub

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.epub.EpubRepository
import dev.komrd.core.data.epub.EpubResourceLoader
import dev.komrd.core.data.prefetch.NextBookResolver
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.datastore.PrefetchSettingsStore
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.ReadingContext
import dev.komrd.core.model.Server
import dev.komrd.core.prefetch.PrefetchContext
import dev.komrd.core.prefetch.PrefetchContextStore
import dev.komrd.core.prefetch.PrefetchController
import dev.komrd.core.prefetch.PrefetchState
import dev.komrd.core.prefetch.di.ApplicationScope
import dev.komrd.core.sync.EpubProgressSyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

sealed interface EpubReaderUiState {
    data object Loading : EpubReaderUiState

    data class Error(
        val message: String,
    ) : EpubReaderUiState

    data class Ready(
        val book: BookDetail,
        val manifest: EpubManifest,
        val currentChapterIndex: Int,
        val locator: EpubLocator?,
        val prefetchState: PrefetchState = PrefetchState.Idle,
    ) : EpubReaderUiState
}

@OptIn(kotlinx.coroutines.FlowPreview::class)
@HiltViewModel
@Suppress("LongParameterList", "TooManyFunctions") // UDF ViewModelの公開API+privateヘルパ集約。既存パターンに倣う。
class EpubReaderViewModel
    @Inject
    constructor(
        private val serverRepository: ServerRepository,
        private val epubRepository: EpubRepository,
        private val epubProgressSyncEngine: EpubProgressSyncEngine,
        private val prefetchController: PrefetchController,
        private val prefetchSettingsStore: PrefetchSettingsStore,
        private val prefetchContextStore: PrefetchContextStore,
        private val nextBookResolver: NextBookResolver,
        private val resourceLoader: EpubResourceLoader,
        @ApplicationScope private val applicationScope: CoroutineScope,
    ) : ViewModel(),
        EpubWebViewHost {
        private val uiStateFlow = MutableStateFlow<EpubReaderUiState>(EpubReaderUiState.Loading)
        val uiState: StateFlow<EpubReaderUiState> = uiStateFlow.asStateFlow()

        private var boundServerId: String? = null
        private var boundBookId: String? = null
        private var boundReadListId: String? = null
        private var loadedServer: Server? = null
        private var loadedBook: BookDetail? = null
        private var prefetchStateJob: Job? = null

        /** サーバが受け付ける読書位置。章のhrefごとに、章内の進捗の昇順。 */
        private var positions: Map<String, List<EpubLocator>> = emptyMap()

        /** サーバ上の読書位置を取得できていない。分からないまま送ると、進んだ位置を章頭で上書きしてしまう。 */
        private var serverPositionUnknown = false

        // 送信が済んでいない位置。送信前に画面を閉じた場合はonClearedで送る。
        private var unsyncedLocator: EpubLocator? = null

        // 進捗同期のsettleキュー。章切替/スクロールでlocatorを積み、debounce後にPUT /progression。
        // locatorはhref(章)+totalProgression(章インデックス+章内進捗)を含むためdistinctUntilChangedで
        // 章またぎのブレを回避できる。
        private val settleFlow = MutableStateFlow<EpubLocator?>(null)

        // M4: 実行文脈保存キュー。章インデックスをdebounceしてPrefetchContextStoreへ保存。
        private val contextSaveFlow = MutableStateFlow<Int?>(null)
        private var savedContext: PrefetchContext? = null

        init {
            // 進捗同期: settleFlowを章インデックス+totalProgressionでdistinctしてdebounce → PUT。
            // 章切替直後はprogression=0(章頭)を送り、スクロール着地でtotalProgressionを送る。
            viewModelScope.launch {
                settleFlow
                    .filterNotNull()
                    .debounce(SETTLE_DEBOUNCE_MS)
                    .distinctUntilChanged()
                    .collect { locator -> syncCurrent(locator) }
            }
            // M4: 実行文脈保存。章インデックスをdebounceしてContextStoreへ反映(プロセスkill後のresume用)。
            viewModelScope.launch {
                contextSaveFlow
                    .filterNotNull()
                    .debounce(CONTEXT_SAVE_DEBOUNCE_MS)
                    .distinctUntilChanged()
                    .collect { chapterIndex ->
                        val ctx = savedContext?.copy(currentPage = chapterIndex) ?: return@collect
                        savedContext = ctx
                        prefetchContextStore.save(ctx)
                    }
            }
        }

        /**
         * ナビ引数を一度だけ受け取り、manifest/progressionをロードする。
         * [readListId]が非nullのときReading Context=Read List(次册解決がRead List順)。
         */
        fun bind(
            serverId: String,
            bookId: String,
            readListId: String? = null,
        ) {
            if (boundServerId == serverId && boundBookId == bookId && boundReadListId == readListId) return
            boundServerId = serverId
            boundBookId = bookId
            boundReadListId = readListId
            load(serverId, bookId, readListId)
        }

        /** [Error]時の再取得。 */
        fun retry() {
            val serverId = boundServerId ?: return
            val bookId = boundBookId ?: return
            load(serverId, bookId, boundReadListId)
        }

        /** 章切替(0-based)。locatorを章頭(progression=0)へ更新しsettle/保存キューへ積む。 */
        fun setCurrentChapter(index: Int) {
            val current = uiStateFlow.value as? EpubReaderUiState.Ready
            if (current == null || index == current.currentChapterIndex) return
            val clamped = index.coerceIn(0, current.manifest.readingOrder.lastIndex)
            val chapter = current.manifest.readingOrder.getOrNull(clamped) ?: return
            val locator =
                EpubLocator(
                    href = chapter.href,
                    progression = 0f,
                    totalProgression = totalProgressionFor(clamped, current.manifest.readingOrder.size),
                    position = clamped,
                )
            uiStateFlow.value = current.copy(currentChapterIndex = clamped, locator = locator)
            enqueueSync(locator)
            contextSaveFlow.value = clamped
            // startが済むまでは前に読んでいたBookに束縛されている。現在位置はstart時に渡す。
            if (prefetchController.boundBookId == current.book.id) prefetchController.onPageChanged(clamped)
        }

        /** 次章へ。 */
        fun nextChapter() {
            val current = uiStateFlow.value as? EpubReaderUiState.Ready ?: return
            setCurrentChapter(current.currentChapterIndex + 1)
        }

        /** [EpubReaderScreen]がサーバ別OkHttp(認証/TLS)でリソース取得するためのServer。 */
        fun serverFor(): Server? = loadedServer

        override suspend fun loadResource(href: String): File? {
            val server = loadedServer
            val ready = uiStateFlow.value as? EpubReaderUiState.Ready
            if (server == null || ready == null) return null
            val isChapter = ready.manifest.readingOrder.any { it.href == href }
            val result = resourceLoader.load(server, ready.book.id, href, isChapter)
            return (result as? KomgaResult.Success)?.value
        }

        override fun onChapterLinkFollowed(chapterIndex: Int) = setCurrentChapter(chapterIndex)

        /** 前章へ。 */
        fun prevChapter() {
            val current = uiStateFlow.value as? EpubReaderUiState.Ready ?: return
            setCurrentChapter(current.currentChapterIndex - 1)
        }

        override fun onScrollProgression(progression: Float) {
            val current = uiStateFlow.value as? EpubReaderUiState.Ready ?: return
            val chapterIndex = current.currentChapterIndex
            val chapter = current.manifest.readingOrder.getOrNull(chapterIndex) ?: return
            val total = totalProgressionFor(chapterIndex, current.manifest.readingOrder.size, progression)
            val locator =
                EpubLocator(
                    href = chapter.href,
                    progression = progression,
                    totalProgression = total,
                    position = chapterIndex,
                )
            uiStateFlow.value = current.copy(locator = locator)
            enqueueSync(locator)
        }

        private fun enqueueSync(locator: EpubLocator) {
            unsyncedLocator = locator
            settleFlow.value = locator
        }

        private fun load(
            serverId: String,
            bookId: String,
            readListId: String?,
        ) {
            uiStateFlow.value = EpubReaderUiState.Loading
            viewModelScope.launch {
                val server = serverRepository.byId(serverId)
                if (server == null) {
                    uiStateFlow.value = EpubReaderUiState.Error("Server $serverId not found")
                    return@launch
                }
                loadedServer = server
                when (val manifestResult = epubRepository.loadManifest(server, bookId)) {
                    is KomgaResult.Failure -> {
                        uiStateFlow.value = EpubReaderUiState.Error(messageFor(manifestResult.error))
                        return@launch
                    }
                    is KomgaResult.Success -> {
                        val manifest = manifestResult.value
                        val book = bookDetailStub(server, bookId, manifest)
                        loadedBook = book
                        // この本の未送信の進捗を先に送り、サーバから読み取る再開位置を最新にする。
                        val unsent = epubProgressSyncEngine.flushBook(server, bookId)
                        // 他の本の分は読書の開始を待たせない。
                        applicationScope.launch { epubProgressSyncEngine.flushPending(server) }
                        val resumeLocator = unsent ?: loadProgression(server, bookId)
                        val initialChapter = resumeLocator?.let { chapterIndexFor(it, manifest) } ?: 0
                        val locator =
                            resumeLocator ?: locatorForChapter(initialChapter, manifest)
                        uiStateFlow.value =
                            EpubReaderUiState.Ready(
                                book = book,
                                manifest = manifest,
                                currentChapterIndex = initialChapter,
                                locator = locator,
                            )
                        viewModelScope.launch { loadPositions(server, bookId) }
                        startPrefetch(server, book, readListId)
                    }
                }
            }
        }

        private suspend fun loadProgression(
            server: Server,
            bookId: String,
        ): EpubLocator? {
            val result = epubRepository.loadProgression(server, bookId)
            serverPositionUnknown = result is KomgaResult.Failure
            return (result as? KomgaResult.Success)?.value
        }

        private suspend fun loadPositions(
            server: Server,
            bookId: String,
        ) {
            val result = epubRepository.loadPositions(server, bookId)
            if (result is KomgaResult.Success) {
                positions =
                    result.value
                        .groupBy { it.href }
                        .mapValues { (_, locators) -> locators.sortedBy { it.progression ?: 0f } }
            }
        }

        /** locator.hrefがmanifest.readingOrderにあればそのindex、無ければ0。 */
        private fun chapterIndexFor(
            locator: EpubLocator,
            manifest: EpubManifest,
        ): Int {
            val idx = manifest.readingOrder.indexOfFirst { it.href == locator.href }
            return if (idx >= 0) idx else 0
        }

        private fun locatorForChapter(
            chapterIndex: Int,
            manifest: EpubManifest,
        ): EpubLocator? =
            manifest.readingOrder.getOrNull(chapterIndex)?.let { chapter ->
                EpubLocator(
                    href = chapter.href,
                    progression = 0f,
                    totalProgression = totalProgressionFor(chapterIndex, manifest.readingOrder.size),
                    position = chapterIndex,
                )
            }

        /**
         * 章インデックスベースの出版物全体進捗(0..1)。`progression`未指定時は章頭(均等割り当て)。
         * 竉細なスクロール進捗は[EpubReaderScreen]から[onScrollProgression]経由で上書きされる。
         */
        private fun totalProgressionFor(
            chapterIndex: Int,
            chapterCount: Int,
            intraChapterProgression: Float = 0f,
        ): Float {
            val count = chapterCount.coerceAtLeast(1)
            val base = chapterIndex.toFloat() / count
            val per = 1f / count
            return (base + per * intraChapterProgression).coerceIn(0f, 1f)
        }

        private suspend fun syncCurrent(locator: EpubLocator) {
            val server = loadedServer
            val book = loadedBook
            if (server == null || book == null) return
            if (serverPositionUnknown && !isAheadOfServer(server, book.id, locator)) return
            epubProgressSyncEngine.sync(server, book.id, snapToPosition(locator))
            if (unsyncedLocator == locator) unsyncedLocator = null
        }

        /** サーバ上の位置を取り直し、[locator]で上書きしても戻らないと分かればtrue。 */
        private suspend fun isAheadOfServer(
            server: Server,
            bookId: String,
            locator: EpubLocator,
        ): Boolean {
            val saved = epubRepository.loadProgression(server, bookId)
            if (saved !is KomgaResult.Success) return false
            serverPositionUnknown = (saved.value?.totalProgression ?: 0f) > (locator.totalProgression ?: 0f)
            return !serverPositionUnknown
        }

        /**
         * Komgaはpositionsの最後を超える進捗を拒否するため、直前のpositionへ寄せる。
         * positionsを取得できていなければ、必ず受け付けられる章頭を送る。
         */
        private fun snapToPosition(locator: EpubLocator): EpubLocator {
            val reached =
                positions[locator.href]?.lastOrNull { (it.progression ?: 0f) <= (locator.progression ?: 0f) }
            return locator.copy(
                progression = reached?.progression ?: 0f,
                totalProgression = reached?.totalProgression ?: locator.totalProgression,
                position = reached?.position,
            )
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
            val nextBooksCount = prefetchSettingsStore.nextBooks.first()
            val seriesId = book.seriesId
            val context =
                when {
                    readListId != null -> ReadingContext.ReadList(readListId)
                    seriesId != null -> ReadingContext.Series(seriesId)
                    else -> null
                }
            val nextBooks =
                if (nextBooksCount > 0 && context != null) {
                    val resolved = nextBookResolver.resolve(server, book.id, context, nextBooksCount)
                    (resolved as? KomgaResult.Success)?.value.orEmpty()
                } else {
                    emptyList()
                }
            val ctx =
                PrefetchContext(
                    serverId = server.id,
                    bookId = book.id,
                    currentPage = currentChapterIndex(),
                    nextBooks = nextBooks,
                )
            savedContext = ctx
            prefetchContextStore.save(ctx)

            val alreadyRunningSameBook =
                prefetchController.boundBookId == book.id &&
                    prefetchController.state.value is PrefetchState.Running

            prefetchStateJob =
                viewModelScope.launch {
                    prefetchController.state.collect { state ->
                        val current = uiStateFlow.value as? EpubReaderUiState.Ready
                        if (current != null) {
                            uiStateFlow.value = current.copy(prefetchState = state)
                        }
                    }
                }

            if (alreadyRunningSameBook) {
                prefetchController.onPageChanged(currentChapterIndex())
            } else {
                prefetchController.start(server, book, currentChapterIndex(), nextBooks)
            }
        }

        private fun currentChapterIndex(): Int {
            val ready = uiStateFlow.value as? EpubReaderUiState.Ready
            return ready?.currentChapterIndex ?: 0
        }

        private fun bookDetailStub(
            server: Server,
            bookId: String,
            manifest: EpubManifest,
        ): BookDetail =
            BookDetail(
                id = bookId,
                serverId = server.id,
                name = manifest.title ?: bookId,
                pages = emptyList(),
                mediaProfile = dev.komrd.core.model.BookMediaProfile.EPUB,
            )

        private fun messageFor(error: KomgaError): String =
            when (error) {
                is KomgaError.Unauthorized -> "認証に失敗しました"
                is KomgaError.UntrustedCertificate -> "サーバ証明書が信頼できません"
                is KomgaError.Network -> "ネットワークに接続できません"
                else -> "読み込みに失敗しました"
            }

        override fun onCleared() {
            super.onCleared()
            // M4継続方針: PrefetchControllerはApplication SingletonでVMライフサイクルを超えて常駐。
            // stop()は呼ばない(リーダー画面離脱後もバックグラウンドで完了まで継続)。
            prefetchStateJob?.cancel()
            unsyncedLocator?.let { locator -> applicationScope.launch { syncCurrent(locator) } }
        }
    }

private const val SETTLE_DEBOUNCE_MS = 500L

/** M4: 実行文脈保存のdebounce時間。章切替連打の書き込み過多を防ぐ。 */
private const val CONTEXT_SAVE_DEBOUNCE_MS = 500L
