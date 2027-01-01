package dev.komrd.core.prefetch

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore
import okio.Source
import javax.inject.Inject

interface ResourceFetcher {
    /** EPUB内リソースの本文を開く。閉じるのは呼出側の責任。 */
    suspend fun fetch(
        server: Server,
        bookId: String,
        resourcePath: String,
    ): KomgaResult<Source>
}

class KomgaResourceFetcher
    @Inject
    constructor(
        private val clientFactory: KomgaClientFactory,
        private val trustStore: ServerTrustStore,
    ) : ResourceFetcher {
        override suspend fun fetch(
            server: Server,
            bookId: String,
            resourcePath: String,
        ): KomgaResult<Source> {
            trustStore.load(server.id)
            return when (
                val result = clientFactory.clientFor(server).getBookEpubResource(bookId, resourcePath)
            ) {
                is KomgaResult.Success -> KomgaResult.Success(result.value.source())
                is KomgaResult.Failure -> result
            }
        }
    }
