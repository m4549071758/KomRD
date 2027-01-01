package dev.komrd.core.prefetch

import dev.komrd.core.cache.PrefetchEntry
import dev.komrd.core.cache.PrefetchStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/**
 * 表示中のBookと無関係なもの、表示中のBookの既読部分の順に、最後に使ったのが古いものから破棄する。
 * 上限内なら合計の確認だけで終わり、索引は走査しない。
 */
class PrefetchEvictorImpl
    @Inject
    constructor(
        private val store: PrefetchStore,
        private val configFlow: Flow<PrefetchEvictionConfig>,
        private val clock: () -> Long = System::currentTimeMillis,
    ) : PrefetchEvictor {
        private val mutex = Mutex()

        override suspend fun evict(
            window: ProtectedWindow,
            expireOld: Boolean,
        ): Boolean =
            mutex.withLock {
                val config = configFlow.first()
                if (expireOld) expire(clock() - config.retentionDays * PrefetchEvictionConfig.DAY_MS)
                trimTo(config.maxBytes, window)
            }

        private suspend fun expire(threshold: Long) {
            while (true) {
                val expired = store.listExpired(threshold, BATCH_SIZE)
                // 1件も消せないまま同じ候補を取り続けない。
                if (expired.count { delete(it) } == 0) return
            }
        }

        private suspend fun trimTo(
            maxBytes: Long,
            window: ProtectedWindow,
        ): Boolean {
            var excess = store.sumBytes() - maxBytes
            if (excess <= 0) return false
            val readingBooks = window.nextBookIds + window.currentBookId
            while (excess > 0) {
                val freed = free(store.listOutside(window.serverId, readingBooks, BATCH_SIZE), excess)
                if (freed == 0L) break
                excess -= freed
            }
            if (excess > 0) {
                val alreadyRead =
                    store.listByBook(window.serverId, window.currentBookId).filter { isAlreadyRead(it, window) }
                excess -= free(alreadyRead, excess)
            }
            return excess > 0
        }

        /** [entries]を先頭から、[bytes]以上空くまで破棄する。空けたバイト数を返す。 */
        private suspend fun free(
            entries: List<PrefetchEntry>,
            bytes: Long,
        ): Long {
            var freed = 0L
            for (entry in entries) {
                if (freed >= bytes) break
                if (delete(entry)) freed += entry.sizeBytes
            }
            return freed
        }

        private suspend fun delete(entry: PrefetchEntry): Boolean =
            store.delete(entry.serverId, entry.bookId, entry.resourcePath, entry.variant)

        /** CSS・画像・フォントは複数の章で使うため、読み終えたとはみなさない。 */
        private fun isAlreadyRead(
            entry: PrefetchEntry,
            window: ProtectedWindow,
        ): Boolean =
            when (entry.resourceKind) {
                PrefetchStore.RESOURCE_KIND_PAGE -> (entry.pageNumber ?: 0) < window.currentPageNumber
                PrefetchStore.RESOURCE_KIND_HTML -> entry.resourcePath !in window.unreadResources
                else -> false
            }

        private companion object {
            const val BATCH_SIZE = 100
        }
    }
