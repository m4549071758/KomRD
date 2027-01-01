package dev.komrd.core.prefetch

import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import kotlinx.coroutines.flow.StateFlow

interface PrefetchController {
    val state: StateFlow<PrefetchState>

    /** 現在[start]で束縛中のserverId。未start時はnull。 */
    val boundServerId: String?

    /** 現在[start]で束縛中のbookId。未start時はnull。 */
    val boundBookId: String?

    /** 破棄してはいけない範囲。未start時はnull。 */
    val protectedWindow: ProtectedWindow? get() = null

    /**
     * [currentPageNumber]は画像系では[dev.komrd.core.model.BookPage.number](1始まり)、
     * EPUBでは章インデックス(0始まり)。[onPageChanged]も同じ。
     * [epubManifest]は取得済みなら渡す。無ければ、裏での通信が許されてから取得する。
     */
    suspend fun start(
        server: Server,
        currentBook: BookDetail,
        currentPageNumber: Int,
        nextBooks: List<NextBook>,
        epubManifest: EpubManifest? = null,
    )

    /** [bookId]を先読み中なら、その続きの巻を差し替える。 */
    fun setNextBooks(
        serverId: String,
        bookId: String,
        nextBooks: List<NextBook>,
    )

    fun onPageChanged(currentPageNumber: Int)

    fun demand(
        bookId: String,
        pageNumber: Int,
    )

    fun pause()

    fun resume()

    fun stop()

    companion object {
        const val DEFAULT_PARALLELISM: Int = 2
    }
}
