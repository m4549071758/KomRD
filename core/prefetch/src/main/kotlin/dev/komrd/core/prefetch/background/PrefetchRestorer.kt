package dev.komrd.core.prefetch.background

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.reader.ReaderRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.datastore.PrefetchSettingsStore
import dev.komrd.core.prefetch.PrefetchContextStore
import dev.komrd.core.prefetch.PrefetchController
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@Suppress("ReturnCount") // 復元ステップの早期returnが明示的になるため閾値超は許容
class PrefetchRestorer
    @Inject
    constructor(
        private val contextStore: PrefetchContextStore,
        private val serverRepository: ServerRepository,
        private val readerRepository: ReaderRepository,
        private val controller: PrefetchController,
        private val settingsStore: PrefetchSettingsStore,
    ) {
        /**
         * [PrefetchContextStore]から文脈を復元し [PrefetchController.start] する。
         * @return 復元してstartした場合 true。先読みOFF/文脈なし/サーバ・Book解決失敗で何もしない場合 false。
         */
        suspend fun restore(): Boolean {
            if (!settingsStore.enabled.first()) return false
            val ctx = contextStore.prefetchContext.first() ?: return false
            val server = serverRepository.byId(ctx.serverId) ?: return false
            val bookResult = readerRepository.loadBook(server, ctx.bookId)
            if (bookResult !is KomgaResult.Success) return false
            controller.start(server, bookResult.value, ctx.currentPage, ctx.nextBooks)
            return true
        }
    }
