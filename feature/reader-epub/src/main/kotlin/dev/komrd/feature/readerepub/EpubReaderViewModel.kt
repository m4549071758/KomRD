package dev.komrd.feature.readerepub

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.epub.EpubRepository
import dev.komrd.core.data.epub.EpubResourceLoader
import dev.komrd.core.data.offline.OfflineLibrary
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.Server
import dev.komrd.core.prefetch.PrefetchState
import dev.komrd.core.prefetch.ReadingPrefetcher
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
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

sealed interface EpubReaderUiState {
    data object Loading : EpubReaderUiState

    data class Error(
        @StringRes val message: Int,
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
        private val readingPrefetcher: ReadingPrefetcher,
        private val resourceLoader: EpubResourceLoader,
        private val offlineLibrary: OfflineLibrary,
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
        private var loadJob: Job? = null
        private var prefetchStateJob: Job? = null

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
                    .collect { chapterIndex -> readingPrefetcher.savePosition(chapterIndex) }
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
            loadedServer?.let { readingPrefetcher.onPageChanged(it, current.book.id, clamped) }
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
            val mediaType =
                if (isChapter) {
                    CHAPTER_MEDIA_TYPE
                } else {
                    ready.manifest.resources
                        .firstOrNull { it.href == href }
                        ?.type
                }
            val result = resourceLoader.load(server, ready.book.id, href, mediaType)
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
            loadJob?.cancel()
            uiStateFlow.value = EpubReaderUiState.Loading
            loadJob =
                viewModelScope.launch {
                    val server = serverRepository.byId(serverId)
                    if (server == null) {
                        uiStateFlow.value = EpubReaderUiState.Error(R.string.reader_epub_error_generic)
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
                            startPrefetch(server, book, manifest, readListId)
                        }
                    }
                }
        }

        /** サーバから取得できなければ、この端末で最後に読んだ位置。 */
        private suspend fun loadProgression(
            server: Server,
            bookId: String,
        ): EpubLocator? {
            val result = epubRepository.loadProgression(server, bookId)
            serverPositionUnknown = result is KomgaResult.Failure
            return when (result) {
                is KomgaResult.Success -> result.value.also { offlineLibrary.saveLocator(server, bookId, it) }
                is KomgaResult.Failure -> offlineLibrary.findLocator(server, bookId)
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
            // 送れなくても位置は端末に残る。画面を閉じるときにもう一度送る。
            val result = epubProgressSyncEngine.sync(server, book.id, locator, serverPositionUnknown)
            if (result !is KomgaResult.Success) return
            if (result.value) serverPositionUnknown = false
            if (unsyncedLocator == locator) unsyncedLocator = null
        }

        private suspend fun startPrefetch(
            server: Server,
            book: BookDetail,
            manifest: EpubManifest,
            readListId: String?,
        ) {
            prefetchStateJob?.cancel()
            prefetchStateJob =
                viewModelScope.launch {
                    readingPrefetcher.state.collect { state ->
                        val current = uiStateFlow.value as? EpubReaderUiState.Ready
                        if (current != null) uiStateFlow.value = current.copy(prefetchState = state)
                    }
                }
            readingPrefetcher.follow(server, book, readListId, manifest) { currentChapterIndex() }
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

        @StringRes
        private fun messageFor(error: KomgaError): Int =
            when (error) {
                is KomgaError.Unauthorized -> R.string.reader_epub_error_unauthorized
                is KomgaError.UntrustedCertificate -> R.string.reader_epub_error_untrusted_certificate
                is KomgaError.Network -> R.string.reader_epub_error_network
                else -> R.string.reader_epub_error_generic
            }

        override fun onCleared() {
            super.onCleared()
            // M4継続方針: PrefetchControllerはApplication SingletonでVMライフサイクルを超えて常駐。
            // stop()は呼ばない(リーダー画面離脱後もバックグラウンドで完了まで継続)。
            prefetchStateJob?.cancel()
            unsyncedLocator?.let { locator -> applicationScope.launch { syncCurrent(locator) } }
        }
    }

private const val CHAPTER_MEDIA_TYPE = "application/xhtml+xml"

private const val SETTLE_DEBOUNCE_MS = 500L

/** M4: 実行文脈保存のdebounce時間。章切替連打の書き込み過多を防ぐ。 */
private const val CONTEXT_SAVE_DEBOUNCE_MS = 500L
