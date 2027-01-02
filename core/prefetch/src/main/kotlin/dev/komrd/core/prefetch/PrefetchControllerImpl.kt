package dev.komrd.core.prefetch

import android.database.SQLException
import android.util.Log
import dev.komrd.core.cache.CachedResource
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.ResourceCache
import dev.komrd.core.cache.ResourceKey
import dev.komrd.core.cache.ServerPrefetchStopper
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.epub.EpubRepository
import dev.komrd.core.data.offline.OfflineBookSaver
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import dev.komrd.core.model.isEpub
import dev.komrd.core.prefetch.di.ApplicationScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Source
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

@Suppress("TooManyFunctions", "LongParameterList") // ワーカー制御+EPUB分岐の責務集約。分割は可読性を搕くため見送り。
class PrefetchControllerImpl(
    @ApplicationScope private val scope: CoroutineScope,
    private val pageFetcher: PageFetcher,
    private val store: PrefetchStore,
    private val networkPolicy: NetworkPolicy = NoOpNetworkPolicy,
    private val evictor: PrefetchEvictor = NoOpPrefetchEvictor,
    private val enabledFlow: Flow<Boolean> = flowOf(true),
    private val parallelismFlow: Flow<Int> = flowOf(PrefetchController.DEFAULT_PARALLELISM),
    private val nextBooksLimitFlow: Flow<Int> = flowOf(Int.MAX_VALUE),
    private val backoff: BackoffConfig = BackoffConfig(),
    @ApplicationScope private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val epubRepository: EpubRepository? = null,
    private val resourceFetcher: ResourceFetcher? = null,
    private val cache: ResourceCache = ResourceCache(store, dispatcher),
    private val offlineBookSaver: OfflineBookSaver? = null,
) : PrefetchController,
    ServerPrefetchStopper {
    /** 1冊分の先読み。旧Bookのワーカーが新Bookの状態に触れないよう、可変状態をここへ閉じる。 */
    private class Session(
        val server: Server,
        val book: BookDetail,
        @Volatile var resolvedNextBooks: List<NextBook>,
        @Volatile var nextBooksLimit: Int,
        @Volatile var pageNumber: Int,
        // 画像系はnull。manifest取得失敗時もnullでEPUB prefetchをスキップ(表示は継続)。
        @Volatile var epubManifest: EpubManifest?,
    ) {
        val isEpub: Boolean get() = book.mediaProfile.isEpub
        val nextBooks: List<NextBook> get() = resolvedNextBooks.take(nextBooksLimit)

        fun isFor(
            server: Server,
            bookId: String,
        ): Boolean {
            val sameAccount = this.server.id == server.id && this.server.accountKey == server.accountKey
            return sameAccount && book.id == bookId
        }

        val jobs = mutableListOf<Job>()
        var replanJob: Job? = null

        /** 回線の判定が出るまでは取得を始めない。 */
        val networkAllowed = MutableStateFlow(false)

        /** 続きの巻のうちEPUBのもの。取得できた巻から対象に加わる。 */
        val nextManifests = ConcurrentHashMap<String, EpubManifest>()

        /** 圏外で開くための情報を保存した本。画像の本は、読書画面を開いたときに保存済み。 */
        val savedBookIds: MutableSet<String> =
            ConcurrentHashMap.newKeySet<String>().apply { if (!isEpub) add(book.id) }

        /** 計画し直すたびに進む。後から始まった計算を、古い計算の結果で上書きしない。 */
        var planVersion = 0

        /** nullなら、次の位置変更で計画し直す。 */
        var queue: PrefetchQueue? = null
        val demands = ArrayDeque<PrefetchTarget>()
        val inFlight = mutableSetOf<PrefetchTarget>()
        var total = 0

        /** 対象が増えるたびに進む。手の空いたワーカーの待ち合わせに使う。 */
        val workAdded = MutableStateFlow(0)

        fun remaining(): Int = queue?.remaining(inFlight) ?: 0
    }

    /** [session]の差し替えと、Session内のqueue/demands/inFlight/totalを保護する。 */
    private val lock = Any()

    @Volatile private var session: Session? = null
    private val _state = MutableStateFlow<PrefetchState>(PrefetchState.Idle)
    override val state: StateFlow<PrefetchState> = _state.asStateFlow()

    override fun isBoundTo(
        server: Server,
        bookId: String,
    ): Boolean = session?.isFor(server, bookId) == true

    override val protectedWindow: ProtectedWindow? get() = session?.let(::windowOf)

    private val paused = MutableStateFlow(false)

    override suspend fun start(
        server: Server,
        currentBook: BookDetail,
        currentPageNumber: Int,
        nextBooks: List<NextBook>,
        epubManifest: EpubManifest?,
    ) {
        if (!enabledFlow.first()) {
            stop()
            return
        }
        // 並列数は設定Flowから最新を取得し、セッション開始時に設定変更を反映する。
        val parallelism = parallelismFlow.first().coerceAtLeast(1)
        val nextBooksLimit = nextBooksLimitFlow.first()
        val started = Session(server, currentBook, nextBooks, nextBooksLimit, currentPageNumber, epubManifest)
        val preparing =
            synchronized(lock) {
                stop()
                session = started
                started.jobs += scope.launch { followNetwork(started) }
                started.jobs += scope.launch { stopWhenDisabled(started) }
                started.jobs += scope.launch { followNextBooksLimit(started) }
                repeat(parallelism) { started.jobs += scope.launch { workerLoop(started) } }
                started.jobs += scope.launch { prepareNextBooks(started) }
                // 呼出元の画面が先に閉じても、準備は最後まで進める。
                scope.launch { prepare(started) }.also { started.jobs += it }
            }
        preparing.join()
    }

    private suspend fun prepare(session: Session) {
        // 失敗しても表示には影響しない。先読みだけを諦める。
        if (session.isEpub && session.epubManifest == null) {
            session.epubManifest = loadManifest(session, session.book.id)
        }
        // 期限切れを消し終えてから計画しないと、消えたページが取得対象から漏れる。
        withContext(dispatcher) {
            logStorageFailure("evict expired pages") { evictor.evict(windowOf(session), expireOld = true) }
        }
        replan(session)
    }

    /** 裏での通信が許される回線になってから取得する。 */
    private suspend fun loadManifest(
        session: Session,
        bookId: String,
    ): EpubManifest? {
        if (epubRepository == null) return null
        session.networkAllowed.first { it }
        val result = withContext(dispatcher) { epubRepository.loadManifest(session.server, bookId) }
        return (result as? KomgaResult.Success)?.value
    }

    private suspend fun prepareNextBooks(session: Session) {
        loadNextManifests(session)
        saveBooksForOffline(session)
    }

    /** ページだけでは圏外で本を開けない。 */
    private suspend fun saveBooksForOffline(session: Session) {
        if (offlineBookSaver == null) return
        val bookIds = listOf(session.book.id) + session.nextBooks.map { it.bookId }
        for (bookId in bookIds.filterNot { it in session.savedBookIds }) {
            val result =
                withBackoff(session) {
                    withContext(dispatcher) { offlineBookSaver.save(session.server, bookId) }
                }
            if (result is KomgaResult.Success) session.savedBookIds += bookId
        }
    }

    private suspend fun loadNextManifests(session: Session) {
        val missing =
            session.nextBooks.filter { it.mediaProfile.isEpub && !session.nextManifests.containsKey(it.bookId) }
        for (next in missing) {
            loadManifest(session, next.bookId)?.let { manifest ->
                session.nextManifests[next.bookId] = manifest
                replan(session)
            }
        }
    }

    override fun setNextBooks(
        server: Server,
        bookId: String,
        nextBooks: List<NextBook>,
    ) {
        synchronized(lock) {
            val current = session?.takeIf { it.isFor(server, bookId) }
            if (current == null || current.resolvedNextBooks == nextBooks) return
            current.resolvedNextBooks = nextBooks
            replanNextBooks(current)
        }
    }

    /** [lock]保持中に呼ぶ。 */
    private fun replanNextBooks(session: Session) {
        session.jobs +=
            scope.launch {
                replan(session)
                prepareNextBooks(session)
            }
    }

    /** 読書画面を閉じた後に冊数を減らされても、余った巻を取得し続けない。 */
    private suspend fun followNextBooksLimit(session: Session) {
        nextBooksLimitFlow.collect { limit ->
            synchronized(lock) {
                if (this.session === session && session.nextBooksLimit != limit) {
                    session.nextBooksLimit = limit
                    replanNextBooks(session)
                }
            }
        }
    }

    private suspend fun followNetwork(session: Session) {
        networkPolicy.decisions.collect { decision ->
            session.networkAllowed.value = decision == NetworkDecision.Run
        }
    }

    private suspend fun stopWhenDisabled(session: Session) {
        enabledFlow.filterNot { it }.take(1).collect {
            synchronized(lock) { if (this.session === session) stop() }
        }
    }

    override fun onPageChanged(currentPageNumber: Int) {
        synchronized(lock) {
            val current = session ?: return
            current.pageNumber = currentPageNumber
            val target = targetAt(current, currentPageNumber)
            if (target != null && current.queue?.advanceTo(target) == true) {
                current.total = current.remaining()
                publishState(current)
            } else {
                current.replanJob?.cancel()
                current.replanJob = scope.launch { replan(current) }
            }
        }
    }

    override fun demand(
        bookId: String,
        pageNumber: Int,
    ) {
        synchronized(lock) {
            val current = session ?: return
            val target = targetAt(current, pageNumber, bookId) ?: return
            current.demands.addLast(target)
            current.workAdded.update { it + 1 }
        }
    }

    /** 画像系はページ番号、EPUBは章インデックス(manifest要)に対応するtarget。 */
    private fun targetAt(
        session: Session,
        pageNumber: Int,
        bookId: String = session.book.id,
    ): PrefetchTarget? =
        if (session.isEpub) {
            session.epubManifest
                ?.readingOrder
                ?.getOrNull(pageNumber)
                ?.let { PrefetchTarget.epubResource(bookId, it.href, PrefetchStore.RESOURCE_KIND_HTML) }
        } else {
            PrefetchTarget.page(bookId, pageNumber, session.book.mediaProfile)
        }

    override fun pause() {
        paused.value = true
    }

    override fun resume() {
        paused.value = false
    }

    override fun stop() {
        synchronized(lock) {
            session?.let { stopped ->
                stopped.jobs.forEach { it.cancel() }
                stopped.replanJob?.cancel()
            }
            session = null
            _state.value = PrefetchState.Idle
        }
    }

    override suspend fun stopFor(serverId: String) {
        val stopped =
            synchronized(lock) {
                session?.takeIf { it.server.id == serverId }?.also { stop() }
            } ?: return
        (stopped.jobs + listOfNotNull(stopped.replanJob)).joinAll()
    }

    private fun windowOf(session: Session): ProtectedWindow {
        val page = session.pageNumber
        val unreadChapters =
            session.epubManifest
                ?.readingOrder
                ?.drop(page)
                .orEmpty()
        return ProtectedWindow(
            serverId = session.server.id,
            currentBookId = session.book.id,
            currentPageNumber = page,
            nextBookIds = session.nextBooks.mapTo(mutableSetOf()) { it.bookId },
            unreadResources = unreadChapters.mapTo(mutableSetOf()) { it.href },
        )
    }

    /** 現在位置から先の対象を計画し直す。保存済みと取得中のものは取得しない。 */
    private suspend fun replan(session: Session) {
        val version = synchronized(lock) { ++session.planVersion }
        do {
            val page = session.pageNumber
            val queue = withContext(dispatcher) { planQueue(session, page) } ?: return
            // 計算中にページが進んでいれば、進んだ位置から計算し直す。
        } while (!applyPlan(session, version, page, queue))
    }

    private suspend fun planQueue(
        session: Session,
        page: Int,
    ): PrefetchQueue? {
        val targets = planWindow(session, page) ?: return null
        val cached =
            targets
                .mapTo(mutableSetOf()) { it.bookId }
                .flatMap { store.listByBook(session.server.id, it) }
                .mapTo(HashSet()) { Triple(it.bookId, it.resourcePath, it.variant) }
        return PrefetchQueue(targets) { target ->
            Triple(target.bookId, target.resourcePath, target.variant) in cached
        }
    }

    /** [page]が古くて使えないときだけfalse。Bookが変わった、または後発の計算があるなら何もしない。 */
    private fun applyPlan(
        session: Session,
        version: Int,
        page: Int,
        queue: PrefetchQueue,
    ): Boolean =
        synchronized(lock) {
            val superseded = this.session !== session || session.planVersion != version
            if (!superseded && session.pageNumber != page) return false
            if (!superseded) {
                session.queue = queue
                session.total = session.remaining()
                session.workAdded.update { it + 1 }
                publishState(session)
            }
            true
        }

    private fun planWindow(
        session: Session,
        page: Int,
    ): List<PrefetchTarget>? =
        if (session.isEpub) {
            session.epubManifest?.let {
                PrefetchPlanner.planEpub(session.book.id, it, page, session.nextBooks, session.nextManifests)
            }
        } else {
            PrefetchPlanner.plan(session.book, page, session.nextBooks, session.nextManifests)
        }

    /** [lock]保持中に呼ぶ。停止・差し替え済みSessionの状態は公開しない。 */
    private fun publishState(session: Session) {
        if (this.session !== session) return
        val remaining = session.remaining()
        _state.value =
            if (remaining == 0) PrefetchState.Idle else PrefetchState.Running(remaining, session.total)
    }

    private suspend fun workerLoop(session: Session) {
        while (true) {
            fetchTarget(session, nextTarget(session))
        }
    }

    private suspend fun nextTarget(session: Session): PrefetchTarget {
        while (true) {
            awaitRunnable(session)
            val seen = session.workAdded.value
            takeNext(session)?.let { return it }
            session.workAdded.first { it != seen }
        }
    }

    /** 着手する対象を選び、取得中として登録する。別ワーカーが取得中のものは選ばない。 */
    private fun takeNext(session: Session): PrefetchTarget? =
        synchronized(lock) {
            generateSequence { session.demands.removeFirstOrNull() ?: session.queue?.poll() }
                .firstOrNull { session.inFlight.add(it) }
        }

    private suspend fun awaitRunnable(session: Session) {
        combine(paused, session.networkAllowed) { paused, allowed -> !paused && allowed }.first { it }
    }

    private suspend fun fetchTarget(
        session: Session,
        target: PrefetchTarget,
    ) {
        try {
            logStorageFailure("store ${target.bookId}/${target.resourcePath}") {
                val result = withBackoff(session) { fetch(session, target) }
                val downloaded = result is KomgaResult.Success && !result.value.fromCache
                // 打ち切り: Windowだけで予算を超えている。残りの先読みを破棄(demandは維持)。
                if (downloaded && withContext(dispatcher) { evictor.evict(windowOf(session)) }) {
                    synchronized(lock) { session.queue = null }
                }
            }
        } finally {
            synchronized(lock) {
                session.inFlight -= target
                publishState(session)
            }
        }
    }

    /** 容量不足や、先読み中のサーバ削除による制約違反など。補助機能のため、その対象だけ諦めて続ける。 */
    private suspend fun logStorageFailure(
        action: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: IOException) {
            Log.w(TAG, "Failed to $action", e)
        } catch (e: SQLException) {
            Log.w(TAG, "Failed to $action", e)
        }
    }

    private suspend fun <T> withBackoff(
        session: Session,
        fetch: suspend () -> KomgaResult<T>,
    ): KomgaResult<T> {
        var attempt = 0
        while (true) {
            // 圏外のまま試行回数を使い切ると、復帰後も欠けたままになる。
            awaitRunnable(session)
            val result = fetch()
            val error = (result as? KomgaResult.Failure)?.error ?: return result
            if (!isRetryable(error) || attempt >= backoff.maxAttempts) return result
            delay(backoff.delayFor(attempt))
            attempt++
        }
    }

    private suspend fun fetch(
        session: Session,
        target: PrefetchTarget,
    ): KomgaResult<CachedResource> {
        val key =
            ResourceKey(
                serverId = session.server.id,
                bookId = target.bookId,
                resourcePath = target.resourcePath,
                variant = target.variant,
            )
        return cache.getOrFetch(key, target.resourceKind) { download(session.server, target) }
    }

    private suspend fun download(
        server: Server,
        target: PrefetchTarget,
    ): KomgaResult<Source> =
        when (target.resourceKind) {
            PrefetchStore.RESOURCE_KIND_PAGE ->
                pageFetcher.fetch(server, target.bookId, target.pageNumber ?: 1, target.mediaProfile)
            else ->
                resourceFetcher?.fetch(server, target.bookId, target.resourcePath)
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
