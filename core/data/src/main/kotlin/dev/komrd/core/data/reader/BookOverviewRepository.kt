package dev.komrd.core.data.reader

import dev.komrd.core.common.error.isUnreachable
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.offline.OfflineBookStore
import dev.komrd.core.model.BookOverview
import dev.komrd.core.model.ReadStatus
import dev.komrd.core.model.Server
import dev.komrd.core.model.toBookMediaProfile
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.KomgaThumbnails
import dev.komrd.core.network.dto.BookDto
import dev.komrd.core.network.dto.BookReadProgressDto
import dev.komrd.core.network.tls.ServerTrustStore

interface BookOverviewRepository {
    suspend fun loadOverview(
        server: Server,
        bookId: String,
    ): KomgaResult<BookOverview>
}

class BookOverviewRepositoryImpl(
    private val clientFactory: KomgaClientFactory,
    private val trustStore: ServerTrustStore,
    private val offlineBooks: OfflineBookStore,
) : BookOverviewRepository {
    override suspend fun loadOverview(
        server: Server,
        bookId: String,
    ): KomgaResult<BookOverview> {
        trustStore.load(server.id)
        val client = clientFactory.clientFor(server)
        return when (val bookResult = client.getBook(bookId)) {
            is KomgaResult.Success -> {
                val book = bookResult.value
                val series = book.seriesId?.let { (client.getSeries(it) as? KomgaResult.Success)?.value }
                KomgaResult.Success(book.toOverview(server, series?.name))
            }
            is KomgaResult.Failure -> {
                val saved = if (bookResult.error.isUnreachable) offlineBooks.findBook(server, bookId) else null
                if (saved == null) bookResult else KomgaResult.Success(saved.book.toOverview(server, saved.seriesName))
            }
        }
    }

    private fun BookDto.toOverview(
        server: Server,
        seriesName: String?,
    ): BookOverview =
        BookOverview(
            id = id,
            serverId = server.id,
            name = metadata.title?.takeIf { it.isNotBlank() } ?: name,
            seriesName = seriesName,
            pagesCount = media.pagesCount ?: 0,
            mediaType = media.mediaType,
            thumbnailUrl = KomgaThumbnails.bookThumbnailUrl(server.baseUrl, id),
            mediaProfile = media.mediaProfile.toBookMediaProfile(),
            readStatus = readProgress.toReadStatus(),
        )

    private fun BookReadProgressDto?.toReadStatus(): ReadStatus =
        when {
            this == null -> ReadStatus.UNREAD
            completed -> ReadStatus.READ
            else -> ReadStatus.IN_PROGRESS
        }
}
