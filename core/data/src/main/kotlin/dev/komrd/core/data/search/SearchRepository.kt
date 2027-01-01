package dev.komrd.core.data.search

import androidx.paging.Pager
import androidx.paging.PagingData
import dev.komrd.core.data.library.komgaPagingConfig
import dev.komrd.core.model.Book
import dev.komrd.core.model.Series
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore
import kotlinx.coroutines.flow.Flow

open class SearchRepository(
    private val clientFactory: KomgaClientFactory,
    private val trustStore: ServerTrustStore,
) {
    open fun searchSeriesPager(
        server: Server,
        query: String,
        libraryId: String? = null,
    ): Flow<PagingData<Series>> =
        Pager(config = komgaPagingConfig()) {
            SearchSeriesPagingSource(
                client = clientFactory.clientFor(server),
                server = server,
                query = query,
                libraryId = libraryId,
                trustStore = trustStore,
            )
        }.flow

    open fun searchBooksPager(
        server: Server,
        query: String,
        libraryId: String? = null,
    ): Flow<PagingData<Book>> =
        Pager(config = komgaPagingConfig()) {
            SearchBookPagingSource(
                client = clientFactory.clientFor(server),
                server = server,
                query = query,
                libraryId = libraryId,
                trustStore = trustStore,
            )
        }.flow
}
