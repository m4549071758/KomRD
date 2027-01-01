package dev.komrd.core.prefetch

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.prefetch.NextBookResolver
import dev.komrd.core.datastore.PrefetchSettingsStore
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * 読書画面と先読みの橋渡し。読んでいる本と続きの巻を[PrefetchController]へ伝え、
 * プロセス再起動後に続けられるよう[PrefetchContextStore]へも残す。画面ごとに1つ使う。
 */
class ReadingPrefetcher
    @Inject
    constructor(
        private val controller: PrefetchController,
        private val settingsStore: PrefetchSettingsStore,
        private val contextStore: PrefetchContextStore,
        private val nextBookResolver: NextBookResolver,
        private val backgroundFetchPolicy: BackgroundFetchPolicy,
    ) {
        val state: StateFlow<PrefetchState> get() = controller.state

        private var context: PrefetchContext? = null

        /**
         * [book]の先読みを始め、続きの巻の冊数の設定に追従し続ける。先読みがOFFなら止めて戻る。
         * [currentPage]の数え方は[PrefetchController.start]と同じ。
         */
        suspend fun follow(
            server: Server,
            book: BookDetail,
            readListId: String?,
            epubManifest: EpubManifest? = null,
            currentPage: () -> Int,
        ) {
            context = null
            if (!settingsStore.enabled.first()) {
                controller.stop()
                contextStore.clear()
                return
            }
            // 続きの巻を取得できるまでは、この本を前に読んだときの結果を使う。
            val known =
                contextStore.prefetchContext
                    .first()
                    ?.takeIf { it.serverId == server.id && it.accountKey == server.accountKey && it.bookId == book.id }
                    ?.nextBooks
                    .orEmpty()
            save(PrefetchContext(server.id, book.id, currentPage(), known, server.accountKey))
            if (controller.isBoundTo(server, book.id) && controller.state.value is PrefetchState.Running) {
                controller.onPageChanged(currentPage())
            } else {
                controller.start(server, book, currentPage(), known, epubManifest)
            }
            settingsStore.nextBooks.distinctUntilChanged().collectLatest { count ->
                nextBooksOf(server, book.id, readListId, count)?.let { applyNextBooks(server, book.id, it) }
            }
        }

        /** 続きが無ければ空、調べられなければnull。 */
        private suspend fun nextBooksOf(
            server: Server,
            bookId: String,
            readListId: String?,
            count: Int,
        ): List<NextBook>? {
            if (count <= 0) return emptyList()
            backgroundFetchPolicy.allowed.first { it }
            return (nextBookResolver.resolve(server, bookId, readListId, count) as? KomgaResult.Success)?.value
        }

        private suspend fun applyNextBooks(
            server: Server,
            bookId: String,
            nextBooks: List<NextBook>,
        ) {
            controller.setNextBooks(server, bookId, nextBooks)
            context?.let { save(it.copy(nextBooks = nextBooks)) }
        }

        fun onPageChanged(
            server: Server,
            bookId: String,
            page: Int,
        ) {
            // 始めるまでは前に読んでいた本の先読みが動いている。現在位置は始めるときに渡す。
            if (controller.isBoundTo(server, bookId)) controller.onPageChanged(page)
        }

        suspend fun savePosition(page: Int) {
            context?.let { save(it.copy(currentPage = page)) }
        }

        private suspend fun save(updated: PrefetchContext) {
            context = updated
            contextStore.save(updated)
        }
    }
