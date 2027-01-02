package dev.komrd.core.sync

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.offline.NoOpOfflineLibrary
import dev.komrd.core.data.offline.OfflineLibrary
import dev.komrd.core.database.dao.ReadProgressQueueDao
import dev.komrd.core.database.entity.ReadProgressQueueEntity
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClient
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.dto.ReadProgressUpdateDto
import dev.komrd.core.network.tls.ServerTrustStore
import java.time.Instant
import java.time.format.DateTimeParseException
import javax.inject.Inject

interface ReadProgressSyncEngine {
    /** ページsettle時に最新ページ(1-based)とcompletedを送る。PATCH結果(送信可否)を返す。 */
    suspend fun sync(
        server: Server,
        bookId: String,
        page: Int,
        completed: Boolean,
    ): KomgaResult<Unit>

    /** [bookId]の未送信分だけを送る。送れずに残ったら、その進捗を返す。 */
    suspend fun flushBook(
        server: Server,
        bookId: String,
    ): PendingPage?

    /** Server単位で蓄積キューを各book最新1回ずつPATCH(失敗分は残留)。実行中なら何もしない。 */
    suspend fun flushPending(server: Server)
}

/** サーバへ未送信の読書位置。[page]は1始まり。 */
data class PendingPage(
    val page: Int,
    val completed: Boolean,
)

class ReadProgressSyncEngineImpl
    @Inject
    constructor(
        private val clientFactory: KomgaClientFactory,
        private val trustStore: ServerTrustStore,
        private val queueDao: ReadProgressQueueDao,
        private val offlineLibrary: OfflineLibrary = NoOpOfflineLibrary,
        private val clock: () -> Long = System::currentTimeMillis,
    ) : ReadProgressSyncEngine {
        private val guard = ProgressPushGuard()

        override suspend fun sync(
            server: Server,
            bookId: String,
            page: Int,
            completed: Boolean,
        ): KomgaResult<Unit> {
            // 送信待ちの間に終了しても失われないよう、先にキューへ書く。
            queueDao.upsert(
                ReadProgressQueueEntity(
                    serverId = server.id,
                    bookId = bookId,
                    page = page,
                    completed = completed,
                    updatedAt = clock(),
                    accountKey = server.accountKey,
                ),
            )
            // 送信が済むとキューから消えるため、圏外で再開する位置は別に残す。
            offlineLibrary.savePage(server, bookId, page, completed)
            return guard.withBook(server.id, bookId) { push(server, bookId, mayBeStale = false) }
        }

        override suspend fun flushBook(
            server: Server,
            bookId: String,
        ): PendingPage? {
            guard.withBook(server.id, bookId) { push(server, bookId, mayBeStale = true) }
            return queueDao.find(server.id, server.accountKey, bookId)?.let { PendingPage(it.page, it.completed) }
        }

        override suspend fun flushPending(server: Server) =
            guard.flushAll(
                serverId = server.id,
                bookIds = { queueDao.findByAccount(server.id, server.accountKey).map { it.bookId } },
                push = { bookId -> guard.withBook(server.id, bookId) { push(server, bookId, mayBeStale = true) } },
            )

        /**
         * キューの当該book最新を1回PATCHする。失敗時は残留して再送対象に残す。
         * [mayBeStale]なら、サーバに後から記録された進捗があるときは送らずに捨てる。PATCHには日時の検査が無い。
         */
        @Suppress("ReturnCount") // キュー空・確認失敗の早期returnが明示的なため許容
        private suspend fun push(
            server: Server,
            bookId: String,
            mayBeStale: Boolean,
        ): KomgaResult<Unit> {
            val entry = queueDao.find(server.id, server.accountKey, bookId) ?: return KomgaResult.Success(Unit)
            trustStore.load(server.id)
            val client = clientFactory.clientFor(server)
            val superseded =
                when (val result = if (mayBeStale) hasNewerProgress(client, entry) else KomgaResult.Success(false)) {
                    is KomgaResult.Failure -> return result
                    is KomgaResult.Success -> result.value
                }
            val result =
                if (superseded) {
                    KomgaResult.Success(Unit)
                } else {
                    client.updateReadProgress(
                        bookId,
                        ReadProgressUpdateDto(page = entry.page, completed = entry.completed),
                    )
                }
            if (result is KomgaResult.Success) queueDao.deleteSent(entry)
            return result
        }

        private suspend fun hasNewerProgress(
            client: KomgaClient,
            entry: ReadProgressQueueEntity,
        ): KomgaResult<Boolean> =
            when (val book = client.getBook(entry.bookId)) {
                is KomgaResult.Failure -> book
                is KomgaResult.Success -> {
                    val readAt =
                        book.value.readProgress
                            ?.readDate
                            ?.toEpochMillisOrNull()
                    KomgaResult.Success(readAt != null && readAt > entry.updatedAt)
                }
            }

        /** 送信中に上書きされた新しい進捗は残す。 */
        private suspend fun ReadProgressQueueDao.deleteSent(entry: ReadProgressQueueEntity) =
            with(entry) { delete(serverId, accountKey, bookId, page, completed, updatedAt) }

        private fun String.toEpochMillisOrNull(): Long? =
            try {
                Instant.parse(this).toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
    }
