package dev.komrd.core.data.offline

import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.OfflineBook
import dev.komrd.core.model.Server

/** 先読みで端末に残した本の一覧と、その読書位置。 */
interface OfflineLibrary {
    /** ページが1つ以上残っている本。最近使ったシリーズから、シリーズ内は巻の順。 */
    suspend fun listBooks(server: Server): List<OfflineBook>

    /** [page]は1始まり。 */
    suspend fun savePage(
        server: Server,
        bookId: String,
        page: Int,
        completed: Boolean,
    )

    /** [locator]がnullなら未読として記録する。 */
    suspend fun saveLocator(
        server: Server,
        bookId: String,
        locator: EpubLocator?,
    )

    suspend fun findLocator(
        server: Server,
        bookId: String,
    ): EpubLocator?

    suspend fun setBookRead(
        server: Server,
        bookId: String,
        read: Boolean,
    )

    suspend fun setSeriesRead(
        server: Server,
        seriesId: String,
        read: Boolean,
    )
}

object NoOpOfflineLibrary : OfflineLibrary {
    override suspend fun listBooks(server: Server): List<OfflineBook> = emptyList()

    override suspend fun savePage(
        server: Server,
        bookId: String,
        page: Int,
        completed: Boolean,
    ) = Unit

    override suspend fun saveLocator(
        server: Server,
        bookId: String,
        locator: EpubLocator?,
    ) = Unit

    override suspend fun findLocator(
        server: Server,
        bookId: String,
    ): EpubLocator? = null

    override suspend fun setBookRead(
        server: Server,
        bookId: String,
        read: Boolean,
    ) = Unit

    override suspend fun setSeriesRead(
        server: Server,
        seriesId: String,
        read: Boolean,
    ) = Unit
}
