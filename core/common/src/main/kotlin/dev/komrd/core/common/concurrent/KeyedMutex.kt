package dev.komrd.core.common.concurrent

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** 同じキーの処理だけを直列化する。使い終わったキーは保持しない。 */
class KeyedMutex<K : Any> {
    private class Entry(
        val mutex: Mutex = Mutex(),
        var users: Int = 0,
    )

    private val entries = ConcurrentHashMap<K, Entry>()

    suspend fun <T> withLock(
        key: K,
        block: suspend () -> T,
    ): T {
        // usersの増減はcompute内でのみ行い、待機者が残るMutexを破棄しない。
        val entry = entries.compute(key) { _, current -> (current ?: Entry()).also { it.users++ } }!!
        try {
            return entry.mutex.withLock { block() }
        } finally {
            entries.computeIfPresent(key) { _, current -> if (--current.users == 0) null else current }
        }
    }
}
