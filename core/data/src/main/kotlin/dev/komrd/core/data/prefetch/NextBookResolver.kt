package dev.komrd.core.data.prefetch

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.ReadingContext
import dev.komrd.core.model.Server
import dev.komrd.core.model.toBookMediaProfile
import dev.komrd.core.network.KomgaClient
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.dto.BookDto
import dev.komrd.core.network.tls.ServerTrustStore

interface NextBookResolver {
    /** 現在のBookに続く最大[count]冊を読む順に返す。続きが無ければ空。 */
    suspend fun resolve(
        server: Server,
        currentBookId: String,
        context: ReadingContext,
        count: Int,
    ): KomgaResult<List<NextBook>>
}

@Suppress("ReturnCount") // 取得失敗・末尾到達の早期returnが明示的なため許容
class NextBookResolverImpl(
    private val clientFactory: KomgaClientFactory,
    private val trustStore: ServerTrustStore,
) : NextBookResolver {
    override suspend fun resolve(
        server: Server,
        currentBookId: String,
        context: ReadingContext,
        count: Int,
    ): KomgaResult<List<NextBook>> {
        trustStore.load(server.id)
        val client = clientFactory.clientFor(server)
        val readListId = (context as? ReadingContext.ReadList)?.id
        val nextBooks = mutableListOf<NextBook>()
        var bookId = currentBookId
        repeat(count) {
            val next =
                when (val result = client.getNextBook(bookId, readListId)) {
                    is KomgaResult.Failure -> return result
                    is KomgaResult.Success -> result.value ?: return KomgaResult.Success(nextBooks)
                }
            toNextBook(client, next)?.let { nextBooks += it }
            bookId = next.id
        }
        return KomgaResult.Success(nextBooks)
    }

    /** dto.media.pagesCount優先、欠落時はgetBookでフォールバック。いずれも不明ならnull(次冊なし扱い)。 */
    private suspend fun toNextBook(
        client: KomgaClient,
        dto: BookDto,
    ): NextBook? {
        dto.toNextBook()?.let { return it }
        return when (val bookResult = client.getBook(dto.id)) {
            is KomgaResult.Success -> bookResult.value.toNextBook()
            is KomgaResult.Failure -> null
        }
    }

    private fun BookDto.toNextBook(): NextBook? {
        val pagesCount = media.pagesCount?.takeIf { it > 0 } ?: return null
        return NextBook(id, pagesCount, media.mediaProfile.toBookMediaProfile())
    }
}
