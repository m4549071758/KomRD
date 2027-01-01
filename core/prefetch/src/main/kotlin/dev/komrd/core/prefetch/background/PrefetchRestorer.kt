package dev.komrd.core.prefetch.background

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.reader.ReaderRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.datastore.PrefetchSettingsStore
import dev.komrd.core.prefetch.BackgroundFetchPolicy
import dev.komrd.core.prefetch.PrefetchContextStore
import dev.komrd.core.prefetch.PrefetchController
import kotlinx.coroutines.flow.combine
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
        private val backgroundFetchPolicy: BackgroundFetchPolicy,
    ) {
        /**
         * [PrefetchContextStore]から文脈を復元し [PrefetchController.start] する。
         * 先読みが許されない回線の間は、通信せずに待つ。
         * @return 復元してstartした場合 true。先読みOFF/文脈なし/利用者の変更/サーバ・Book解決失敗なら false。
         */
        suspend fun restore(): Boolean {
            if (!settingsStore.enabled.first()) return false
            val ctx = contextStore.prefetchContext.first() ?: return false
            val server = serverRepository.byId(ctx.serverId)
            if (server == null || server.accountKey != ctx.accountKey) return false
            if (!awaitFetchAllowed()) return false
            val bookResult = readerRepository.loadBook(server, ctx.bookId)
            if (bookResult !is KomgaResult.Success) return false
            controller.start(server, bookResult.value, ctx.currentPage, ctx.nextBooks)
            return true
        }

        /** 先読みがOFFになったらfalse。 */
        private suspend fun awaitFetchAllowed(): Boolean =
            combine(settingsStore.enabled, backgroundFetchPolicy.allowed) { enabled, allowed -> enabled to allowed }
                .first { (enabled, allowed) -> !enabled || allowed }
                .first
    }
