package dev.komrd.core.data.epub

import dev.komrd.core.cache.DisplayCacheTrimmer
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.ResourceCache
import dev.komrd.core.cache.ResourceKey
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore
import java.io.File
import javax.inject.Inject

/** 表示するEPUB内リソースを、先読み済みならキャッシュから、無ければサーバから取得する。 */
class EpubResourceLoader
    @Inject
    constructor(
        private val clientFactory: KomgaClientFactory,
        private val trustStore: ServerTrustStore,
        private val cache: ResourceCache,
        private val trimmer: DisplayCacheTrimmer,
    ) {
        /** [href]は[dev.komrd.core.model.EpubHref]で正規化済みのパス。 */
        suspend fun load(
            server: Server,
            bookId: String,
            href: String,
            isChapter: Boolean,
        ): KomgaResult<File> {
            val kind = if (isChapter) PrefetchStore.RESOURCE_KIND_HTML else PrefetchStore.RESOURCE_KIND_IMAGE
            val key = ResourceKey(server.id, bookId, href, kind, PrefetchStore.VARIANT_FULL)
            val result =
                cache.getOrFetch(key) {
                    trustStore.load(server.id)
                    when (val body = clientFactory.clientFor(server).getBookEpubResource(bookId, href)) {
                        is KomgaResult.Failure -> body
                        is KomgaResult.Success -> KomgaResult.Success(body.value.source())
                    }
                }
            return when (result) {
                is KomgaResult.Failure -> result
                is KomgaResult.Success -> {
                    if (!result.value.fromCache) trimmer.onDisplayed(server.id, bookId, pageNumber = null)
                    KomgaResult.Success(result.value.file)
                }
            }
        }
    }
