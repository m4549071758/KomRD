package dev.komrd.core.prefetch

import android.database.SQLException
import android.util.Log
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.ResourceFetchLocks
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.epub.EpubRepository
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookMediaProfile
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import dev.komrd.core.model.isEpub
import dev.komrd.core.prefetch.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlin.math.pow

@Suppress("TooManyFunctions", "LongParameterList") // ワーカー制御+EPUB分岐の責務集約。分割は可読性を搕くため見送り。
class PrefetchControllerImpl(
    @ApplicationScope private val scope: CoroutineScope,
    private val pageFetcher: PageFetcher,
    private val store: PrefetchStore,
    private val networkPolicy: NetworkPolicy = NoOpNetworkPolicy,
    private val evictor: PrefetchEvictor = NoOpPrefetchEvictor,
    private val evictionConfigFlow: Flow<PrefetchEvictionConfig> =
        kotlinx.coroutines.flow.flowOf(PrefetchEvictionConfig()),
    private val parallelismFlow: Flow<Int> = kotlinx.coroutines.flow.flowOf(PrefetchController.DEFAULT_PARALLELISM),
    private val backoff: BackoffConfig = BackoffConfig(),
    @ApplicationScope private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val epubRepository: EpubRepository? = null,
    private val resourceFetcher: ResourceFetcher? = null,
    private val fetchLocks: ResourceFetchLocks = ResourceFetchLocks(),
) : PrefetchController {
    /** 1冊分の先読み。旧Bookのワーカーが新Bookの状態に触れないよう、可変状態をここへ閉じる。 */
    private class Session(
        val server: Server,
        val book: BookDetail,
        val nextBooks: List<NextBook>,
        @Volatile var pageNumber: Int,
    ) {
        // 次冊(NextBook)の媒体プロファイルは未携帯のため現Book基準の近似とする(クロス媒体Seriesは稀)。
        val mediaProfile: BookMediaProfile get() = book.mediaProfile
        val prefetchChannel = Channel<PrefetchTarget>(Channel.UNLIMITED)
        val demandChannel = Channel<PrefetchTarget>(Channel.UNLIMITED)
        val jobs = mutableListOf<Job>()
        var enqueueJob: Job? = null

        // 画像系はnull。manifest取得失敗時もnullでEPUB prefetchをスキップ(表示は継続)。
        @Volatile var epubManifest: EpubManifest? = null

        /** 現Windowの未完了target。取得中のものも含む。 */
        val pending = mutableSetOf<PrefetchTarget>()
        val inFlight = mutableSetOf<PrefetchTarget>()
        var total = 0
    }

    /** [session]の差し替えと、Session内のpending/inFlight/total/Channel投入を保護する。 */
    private val lock = Any()

    @Volatile private var session: Session? = null
    private val _state = MutableStateFlow<PrefetchState>(PrefetchState.Idle)
    override val state: StateFlow<PrefetchState> = _state.asStateFlow()

    override val boundServerId: String? get() = session?.server?.id
    override val boundBookId: String? get() = session?.book?.id

    private val pausedState = MutableStateFlow(false)

    @Volatile private var evictionConfig: PrefetchEvictionConfig = PrefetchEvictionConfig()

    override suspend fun start(
        server: Server,
        currentBook: BookDetail,
        currentPageNumber: Int,
        nextBooks: List<NextBook>,
    ) {
        // 並列数・破棄予算を設定Flowから最新取得（M4: Singleton化してもセッション開始時に設定変更を反映）。
        val parallelism = parallelismFlow.first().coerceAtLeast(1)
        evictionConfig = evictionConfigFlow.first()
        val started = Session(server, currentBook, nextBooks, currentPageNumber)
        synchronized(lock) {
            stop()
            session = started
            repeat(parallelism) { started.jobs += scope.launch { workerLoop(started) } }
            started.jobs +=
                scope.launch {
                    networkPolicy.decisions.collect { decision ->
                        when (decision) {
                            NetworkDecision.Run -> resume()
                            is NetworkDecision.Pause -> pause()
                        }
                    }
                }
            started.jobs += scope.launch { withContext(dispatcher) { evictor.evict(windowOf(started)) } }
        }
        // EPUB媒体はmanifest取得が必要(追加ネットワーク)。失敗時は非致命(prefetch無しで表示続行)。
        if (started.mediaProfile.isEpub && epubRepository != null) {
            val manifest = withContext(dispatcher) { epubRepository.loadManifest(server, currentBook.id) }
            if (manifest is KomgaResult.Success) started.epubManifest = manifest.value
        }
        enqueueWindow(started)
    }

    override fun onPageChanged(currentPageNumber: Int) {
        synchronized(lock) {
            val current = session ?: return
            current.pageNumber = currentPageNumber
            drainChannel(current)
            current.enqueueJob?.cancel()
            current.enqueueJob = scope.launch { enqueueWindow(current) }
        }
    }

    override fun demand(
        bookId: String,
        pageNumber: Int,
    ) {
        synchronized(lock) {
            val current = session ?: return
            val target = demandTarget(current, bookId, pageNumber) ?: return
            current.demandChannel.trySend(target).getOrThrow()
        }
    }

    /** 画像系はpageNumber→PAGE target。EPUBは章インデックス→HTML target(manifest要)。 */
    private fun demandTarget(
        session: Session,
        bookId: String,
        pageNumber: Int,
    ): PrefetchTarget? =
        if (session.mediaProfile.isEpub) {
            val manifest = session.epubManifest ?: return null
            val chapter = manifest.readingOrder.getOrNull(pageNumber) ?: return null
            PrefetchTarget(bookId, chapter.href, PrefetchStore.RESOURCE_KIND_HTML, PrefetchStore.VARIANT_FULL)
        } else {
            PrefetchTarget(
                bookId,
                pageNumber.toString(),
                PrefetchStore.RESOURCE_KIND_PAGE,
                variantFor(session.mediaProfile),
                pageNumber,
            )
        }

    override fun pause() {
        pausedState.value = true
    }

    override fun resume() {
        pausedState.value = false
    }

    override fun stop() {
        synchronized(lock) {
            session?.let { stopped ->
                stopped.jobs.forEach { it.cancel() }
                stopped.enqueueJob?.cancel()
                stopped.prefetchChannel.close()
                stopped.demandChannel.close()
            }
            session = null
            _state.value = PrefetchState.Idle
        }
    }

    private fun windowOf(session: Session): ProtectedWindow {
        val page = session.pageNumber
        val chapterHref =
            session.epubManifest
                ?.readingOrder
                ?.getOrNull(page)
                ?.href
        val nextBookIds = session.nextBooks.mapTo(mutableSetOf()) { it.bookId }
        return ProtectedWindow(session.server.id, session.book.id, page, nextBookIds, page, chapterHref)
    }

    /** 未着手targetをChannelから取り出す。[lock]保持中に呼ぶ。 */
    private fun drainChannel(session: Session): List<PrefetchTarget> =
        generateSequence { session.prefetchChannel.tryReceive().getOrNull() }.toList()

    /** 予算超過時に残りの先読みを打ち切る。 */
    private fun abandonRemaining(session: Session) {
        synchronized(lock) {
            session.pending -= drainChannel(session).toSet()
            publishState(session)
        }
    }

    /** Windowを計算し、キャッシュ済み・取得中を除外してprefetchChannelへenqueue。 */
    private suspend fun enqueueWindow(session: Session) {
        val page = session.pageNumber
        val targets = planWindow(session, page) ?: return
        val uncached =
            withContext(dispatcher) {
                val cached =
                    targets
                        .map { it.bookId }
                        .distinct()
                        .flatMap { store.listByBook(session.server.id, it) }
                        .mapTo(mutableSetOf()) { Triple(it.bookId, it.resourcePath, it.variant) }
                targets.filterNot { Triple(it.bookId, it.resourcePath, it.variant) in cached }
            }
        synchronized(lock) {
            // 計算中にBookやページが変わっていれば、後発のenqueueWindowに任せる。
            if (this.session !== session || session.pageNumber != page) return
            drainChannel(session)
            session.pending.clear()
            session.pending += uncached
            session.total = uncached.size
            for (target in uncached) {
                if (target !in session.inFlight) session.prefetchChannel.trySend(target).getOrThrow()
            }
            publishState(session)
        }
    }

    private fun planWindow(
        session: Session,
        page: Int,
    ): List<PrefetchTarget>? =
        if (session.mediaProfile.isEpub) {
            session.epubManifest?.let { manifest ->
                PrefetchPlanner.planEpub(session.book.id, manifest, page, nextBookManifests = null)
            }
        } else {
            PrefetchPlanner.plan(session.book, page, session.nextBooks)
        }

    /** [lock]保持中に呼ぶ。停止・差し替え済みSessionの状態は公開しない。 */
    private fun publishState(session: Session) {
        if (this.session !== session) return
        val remaining = session.pending.size
        _state.value =
            if (remaining == 0) PrefetchState.Idle else PrefetchState.Running(remaining, session.total)
    }

    private suspend fun workerLoop(session: Session) {
        try {
            while (coroutineContext.isActive) {
                fetchTarget(session, nextTarget(session))
            }
        } catch (_: CancellationException) {
            // stop()/start()でcancelされた
        } catch (_: ClosedReceiveChannelException) {
            // Channelクローズで終了
        }
    }

    private suspend fun nextTarget(session: Session): PrefetchTarget {
        awaitNotPaused()
        return session.demandChannel.tryReceive().getOrNull()
            ?: session.prefetchChannel.tryReceive().getOrNull()
            ?: select {
                session.demandChannel.onReceive { it }
                session.prefetchChannel.onReceive { it }
            }
    }

    private suspend fun awaitNotPaused() {
        if (pausedState.value) pausedState.first { !it }
    }

    private suspend fun fetchTarget(
        session: Session,
        target: PrefetchTarget,
    ) {
        // 別ワーカーが取得中なら、完了処理もそちらに任せる。
        if (!synchronized(lock) { session.inFlight.add(target) }) return
        try {
            val result = fetchWithBackoff(session, target)
            if (result is KomgaResult.Success) {
                val overBudget =
                    withContext(dispatcher) {
                        evictor.evict(windowOf(session))
                        store.sumBytes() > evictionConfig.maxBytes
                    }
                // 打ち切り: evict後も予算超 = Window自体が予算超。残りprefetchを破棄(demandは維持)。
                if (overBudget) abandonRemaining(session)
            }
        } catch (e: IOException) {
            // 容量不足など。先読みは補助機能のため、このtargetだけ諦めて続ける。
            Log.w(TAG, "Failed to store ${target.bookId}/${target.resourcePath}", e)
        } catch (e: SQLException) {
            // 先読み中にサーバが削除された場合の外部キー制約違反など。
            Log.w(TAG, "Failed to index ${target.bookId}/${target.resourcePath}", e)
        } finally {
            synchronized(lock) {
                session.inFlight -= target
                session.pending -= target
                publishState(session)
            }
        }
    }

    private suspend fun fetchWithBackoff(
        session: Session,
        target: PrefetchTarget,
    ): KomgaResult<Unit> {
        var attempt = 0
        while (true) {
            val result = fetchAndStore(session, target)
            val error = (result as? KomgaResult.Failure)?.error ?: return result
            if (!isRetryable(error) || attempt >= backoff.maxAttempts) return result
            delay(backoff.delayFor(attempt))
            // 圏外のまま試行回数を使い切ると、復帰後もこのtargetが欠けたままになる。
            awaitNotPaused()
            attempt++
        }
    }

    /** ロックは1試行ごとに解放し、バックオフ中に表示側の取得を待たせない。 */
    private suspend fun fetchAndStore(
        session: Session,
        target: PrefetchTarget,
    ): KomgaResult<Unit> {
        val serverId = session.server.id
        return fetchLocks.withLock(serverId, target.bookId, target.resourcePath, target.variant) {
            // ファイルI/Oを伴うStore操作は[dispatcher](prod=IO)へ切替。テストではtest dispatcherで仮想時間整合。
            val cached =
                withContext(dispatcher) {
                    store.get(serverId, target.bookId, target.resourcePath, target.variant)
                }
            if (cached != null) return@withLock KomgaResult.Success(Unit)
            when (val result = download(session, target)) {
                is KomgaResult.Failure -> result
                is KomgaResult.Success -> {
                    withContext(dispatcher) {
                        store.put(
                            serverId = serverId,
                            bookId = target.bookId,
                            resourcePath = target.resourcePath,
                            resourceKind = target.resourceKind,
                            variant = target.variant,
                            bytes = result.value,
                            etag = null,
                        )
                    }
                    KomgaResult.Success(Unit)
                }
            }
        }
    }

    private suspend fun download(
        session: Session,
        target: PrefetchTarget,
    ): KomgaResult<ByteArray> =
        when (target.resourceKind) {
            PrefetchStore.RESOURCE_KIND_PAGE ->
                pageFetcher.fetch(session.server, target.bookId, target.pageNumber ?: 1, session.mediaProfile)
            else ->
                resourceFetcher?.fetch(session.server, target.bookId, target.resourcePath)
                    ?: KomgaResult.Failure(KomgaError.Unknown("ResourceFetcher unavailable"))
        }

    private fun isRetryable(error: KomgaError): Boolean =
        when (error) {
            is KomgaError.Network -> true
            is KomgaError.Http -> error.statusCode in 500..599
            is KomgaError.Unauthorized,
            is KomgaError.UntrustedCertificate,
            is KomgaError.Serialization,
            is KomgaError.Unknown,
            -> false
        }

    private companion object {
        const val TAG = "PrefetchController"
    }
}

/**
 * 指数バックオフ設定。delayFor(attempt) = min(base * factor^attempt, max)。
 * テストで小さいbaseを渡し[runTest]仮想時間で間隔を検証。
 */
data class BackoffConfig(
    val baseMillis: Long = 500L,
    val factor: Double = 2.0,
    val maxDelayMillis: Long = 30_000L,
    val maxAttempts: Int = 5,
) {
    fun delayFor(attempt: Int): Long = (baseMillis * factor.pow(attempt)).toLong().coerceAtMost(maxDelayMillis)
}
