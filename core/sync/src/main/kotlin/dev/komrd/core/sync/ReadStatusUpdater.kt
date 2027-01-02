package dev.komrd.core.sync

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.offline.OfflineLibrary
import dev.komrd.core.database.dao.EpubProgressQueueDao
import dev.komrd.core.database.dao.ReadProgressQueueDao
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore

/** 本やシリーズの既読・未読を、ページを開かずに切り替える。 */
interface ReadStatusUpdater {
    suspend fun setBookRead(
        server: Server,
        bookId: String,
        read: Boolean,
    ): KomgaResult<Unit>

    suspend fun setSeriesRead(
        server: Server,
        seriesId: String,
        read: Boolean,
    ): KomgaResult<Unit>
}

@Suppress("LongParameterList") // 画像とEPUBで進捗の送信経路が分かれているため。
class ReadStatusUpdaterImpl(
    private val clientFactory: KomgaClientFactory,
    private val trustStore: ServerTrustStore,
    private val pageProgress: ReadProgressSyncEngine,
    private val epubProgress: EpubProgressSyncEngine,
    private val pageQueue: ReadProgressQueueDao,
    private val epubQueue: EpubProgressQueueDao,
    private val offlineLibrary: OfflineLibrary,
) : ReadStatusUpdater {
    override suspend fun setBookRead(
        server: Server,
        bookId: String,
        read: Boolean,
    ): KomgaResult<Unit> {
        // 送信待ちの進捗が後から届くと、切り替えた状態を上書きしてしまう。
        pageProgress.flushBook(server, bookId)
        epubProgress.flushBook(server, bookId)
        trustStore.load(server.id)
        val result = clientFactory.clientFor(server).setBookRead(bookId, read)
        if (result is KomgaResult.Success) {
            discardUnsent(server, bookId)
            offlineLibrary.setBookRead(server, bookId, read)
        }
        return result
    }

    override suspend fun setSeriesRead(
        server: Server,
        seriesId: String,
        read: Boolean,
    ): KomgaResult<Unit> {
        // 送信待ちの記録からはシリーズが分からないため、先に全て送る。
        pageProgress.flushPending(server)
        epubProgress.flushPending(server)
        trustStore.load(server.id)
        val result = clientFactory.clientFor(server).setSeriesRead(seriesId, read)
        if (result is KomgaResult.Success) offlineLibrary.setSeriesRead(server, seriesId, read)
        return result
    }

    /** 送れずに残った分。 */
    private suspend fun discardUnsent(
        server: Server,
        bookId: String,
    ) {
        pageQueue.find(server.id, server.accountKey, bookId)?.let {
            pageQueue.delete(it.serverId, it.accountKey, it.bookId, it.page, it.completed, it.updatedAt)
        }
        epubQueue.find(server.id, server.accountKey, bookId)?.let {
            epubQueue.delete(it.serverId, it.accountKey, it.bookId, it.locatorJson, it.updatedAt)
        }
    }
}
