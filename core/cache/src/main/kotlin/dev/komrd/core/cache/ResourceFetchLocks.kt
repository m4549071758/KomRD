package dev.komrd.core.cache

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 同一リソースの取得〜保存を直列化する。
 * 表示側([PrefetchFetcher])と先読み側が同じページを同時に要求しても、ダウンロードは1回で済む。
 */
@Singleton
class ResourceFetchLocks
    @Inject
    constructor() {
        private class Entry(
            val mutex: Mutex = Mutex(),
            var users: Int = 0,
        )

        private val entries = ConcurrentHashMap<List<String>, Entry>()

        suspend fun <T> withLock(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
            block: suspend () -> T,
        ): T {
            val key = listOf(serverId, bookId, resourcePath, variant)
            // usersの増減はcompute内でのみ行い、待機者が残るMutexを破棄しない。
            val entry = entries.compute(key) { _, current -> (current ?: Entry()).also { it.users++ } }!!
            try {
                return entry.mutex.withLock { block() }
            } finally {
                entries.computeIfPresent(key) { _, current -> if (--current.users == 0) null else current }
            }
        }
    }
