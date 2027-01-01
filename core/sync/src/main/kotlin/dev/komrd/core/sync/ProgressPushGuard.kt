package dev.komrd.core.sync

import dev.komrd.core.common.concurrent.KeyedMutex
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import java.util.concurrent.ConcurrentHashMap

/** 進捗の送信順を守る。同じBookの送信は直列、同じサーバの一括送信は同時に1つだけにする。 */
internal class ProgressPushGuard {
    private val books = KeyedMutex<Pair<String, String>>()
    private val flushingServers = ConcurrentHashMap.newKeySet<String>()

    suspend fun <T> withBook(
        serverId: String,
        bookId: String,
        push: suspend () -> T,
    ): T = books.withLock(serverId to bookId, push)

    /** [bookIds]を順に送る。サーバへ届かない状態で残り全件のタイムアウトを待たない。 */
    suspend fun flushAll(
        serverId: String,
        bookIds: suspend () -> List<String>,
        push: suspend (bookId: String) -> KomgaResult<Unit>,
    ) {
        if (!flushingServers.add(serverId)) return
        try {
            for (bookId in bookIds()) {
                val result = push(bookId)
                if (result is KomgaResult.Failure && result.error is KomgaError.Network) return
            }
        } finally {
            flushingServers.remove(serverId)
        }
    }
}
