package dev.komrd.core.data.reader

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookMediaProfile
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.Server
import dev.komrd.core.model.toBookMediaProfile
import dev.komrd.core.network.KomgaClient
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.dto.BookDto
import dev.komrd.core.network.tls.ServerTrustStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

interface ReaderRepository {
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
    private val trustStore: ServerTrustStore,
    private val dimensionResolver: PageDimensionResolver = NoOpPageDimensionResolver,
) : ReaderRepository {
    override suspend fun loadBook(
        server: Server,
        bookId: String,
    ): KomgaResult<BookDetail> {
        trustStore.load(server.id)
        val client = clientFactory.clientFor(server)
        return when (val bookResult = client.getBook(bookId)) {
            is KomgaResult.Failure -> bookResult
            is KomgaResult.Success -> loadPagesOrEmpty(server, client, bookId, bookResult.value)
        }
    }

    /**
     * EPUBなら`getBookPages`を呼ばず空ページで[BookDetail]構築(本文はEpubRepository経由)。
     * 画像系(PDF/DIVINA/IMAGE)は`getBookPages`。欠けた寸法は[resolveDimensions]で後から補う。
     */
    private suspend fun loadPagesOrEmpty(
        server: Server,
        client: KomgaClient,
        bookId: String,
        book: BookDto,
    ): KomgaResult<BookDetail> {
        if (book.media.mediaProfile.toBookMediaProfile() == BookMediaProfile.EPUB) {
            val detail =
                book.toBookDetail(
                    server = server,
                    pages = emptyList(),
                    seriesReadingDirection = book.resolveSeriesDirection(client),
                )
            return KomgaResult.Success(detail)
        }
        return when (val pagesResult = client.getBookPages(bookId)) {
            is KomgaResult.Failure -> pagesResult
            is KomgaResult.Success -> {
                val detail =
                    book.toBookDetail(
                        server = server,
                        pages = pagesResult.value,
                        seriesReadingDirection = book.resolveSeriesDirection(client),
                    )
                KomgaResult.Success(detail)
            }
        }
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

/** SeriesのreadingDirection(決定階層 ②)をbest-effortで取得。失敗時はnull。 */
private suspend fun BookDto.resolveSeriesDirection(client: KomgaClient): ReadingDirection? {
    val seriesId = seriesId ?: return null
    return when (val seriesResult = client.getSeries(seriesId)) {
        is KomgaResult.Success -> {
            val direction = seriesResult.value.metadata.readingDirection
            direction.toReadingDirection()
        }
        is KomgaResult.Failure -> null
    }
}
