package dev.komrd.core.prefetch

import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import kotlinx.coroutines.flow.StateFlow

interface PrefetchController {
    val state: StateFlow<PrefetchState>

    /** [start]した本が、[server]の今の利用者が読む[bookId]か。違うサーバや利用者に同じIDの本があり得る。 */
    fun isBoundTo(
        server: Server,
        bookId: String,
    ): Boolean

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
        server: Server,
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
