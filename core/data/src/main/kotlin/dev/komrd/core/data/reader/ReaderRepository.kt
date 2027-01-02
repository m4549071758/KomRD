package dev.komrd.core.data.reader

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.offline.BookRecordLoader
import dev.komrd.core.data.offline.OfflineBookStore
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

interface ReaderRepository {
    /** 取得できた情報は端末に残し、サーバにつながらないときはそれを返す。 */
    suspend fun loadBook(
        server: Server,
        bookId: String,
    ): KomgaResult<BookDetail>

    /**
     * 寸法の無いページを、[fromIndex]に近い先の方から調べ、進むたびに全ページを流す。
     * 画像の取得を伴うため、本を開いた後に裏で使う。欠落が無ければ何も流さない。
     * [cachedOnly]なら保存済みの画像だけを調べ、通信しない。
     */
    fun resolveDimensions(
        server: Server,
        book: BookDetail,
        fromIndex: Int,
        cachedOnly: Boolean,
    ): Flow<List<BookPage>>
}

class ReaderRepositoryImpl(
    private val clientFactory: KomgaClientFactory,
    trustStore: ServerTrustStore,
    private val dimensionResolver: PageDimensionResolver = NoOpPageDimensionResolver,
    offlineBooks: OfflineBookStore? = null,
) : ReaderRepository {
    private val records = BookRecordLoader(clientFactory, trustStore, offlineBooks)

    override suspend fun loadBook(
        server: Server,
        bookId: String,
    ): KomgaResult<BookDetail> =
        when (val result = records.load(server, bookId)) {
            is KomgaResult.Failure -> result
            is KomgaResult.Success -> KomgaResult.Success(result.value.toBookDetail(server))
        }

    override fun resolveDimensions(
        server: Server,
        book: BookDetail,
        fromIndex: Int,
        cachedOnly: Boolean,
    ): Flow<List<BookPage>> =
        flow {
            val client = clientFactory.clientFor(server)
            val pages = book.pages.toMutableList()
            val missing =
                (pages.indices.drop(fromIndex) + pages.indices.take(fromIndex).reversed())
                    .filterNot { pages[it].hasDimensions }
            var failuresInRow = 0
            for (indices in missing.chunked(DIMENSION_PARALLELISM)) {
                val results =
                    coroutineScope {
                        indices
                            .map { async { dimensionResolver.resolve(client, book, pages[it], cachedOnly) } }
                            .awaitAll()
                    }
                val found = results.filterIsInstance<PageDimensionResult.Found>()
                failuresInRow = if (found.isEmpty()) failuresInRow + results.size else 0
                val isBlocked = results.all { it == PageDimensionResult.Blocked }
                // サーバの不調でどのページも失敗するときに、全ページ分の要求を送り続けない。
                if (isBlocked || (!cachedOnly && failuresInRow >= MAX_FAILURES_IN_ROW)) return@flow
                if (found.isEmpty()) continue
                indices.zip(results).forEach { (index, result) ->
                    if (result is PageDimensionResult.Found) pages[index] = result.page
                }
                emit(pages.toList())
            }
        }

    private companion object {
        const val DIMENSION_PARALLELISM = 2
        const val MAX_FAILURES_IN_ROW = 20
    }
}
