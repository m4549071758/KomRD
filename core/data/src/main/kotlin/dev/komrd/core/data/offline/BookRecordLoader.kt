package dev.komrd.core.data.offline

import dev.komrd.core.common.error.isUnreachable
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.BookMediaProfile
import dev.komrd.core.model.Server
import dev.komrd.core.model.toBookMediaProfile
import dev.komrd.core.network.KomgaClient
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore

/** まだ開いていない本を、圏外でも開けるようにする。 */
fun interface OfflineBookSaver {
    suspend fun save(
        server: Server,
        bookId: String,
    ): KomgaResult<Unit>
}

/** 本を開くための情報を取得して端末に残す。サーバにつながらないときは、残した情報を返す。 */
@Suppress("ReturnCount") // 取得失敗の早期returnが明示的なため許容
class BookRecordLoader(
    private val clientFactory: KomgaClientFactory,
    private val trustStore: ServerTrustStore,
    private val offlineBooks: OfflineBookStore?,
) : OfflineBookSaver {
    override suspend fun save(
        server: Server,
        bookId: String,
    ): KomgaResult<Unit> =
        when (val result = load(server, bookId)) {
            is KomgaResult.Failure -> result
            is KomgaResult.Success -> KomgaResult.Success(Unit)
        }

    internal suspend fun load(
        server: Server,
        bookId: String,
    ): KomgaResult<OfflineBookRecord> {
        trustStore.load(server.id)
        val result = fetch(clientFactory.clientFor(server), bookId)
        return when (result) {
            is KomgaResult.Success -> result.also { offlineBooks?.saveBook(server, it.value) }
            is KomgaResult.Failure -> {
                val saved = if (result.error.isUnreachable) offlineBooks?.findBook(server, bookId) else null
                if (saved == null) result else KomgaResult.Success(saved)
            }
        }
    }

    /**
     * EPUBなら`getBookPages`を呼ばず、ページは空にする(本文はEpubRepository経由)。
     * 画像系(PDF/DIVINA/IMAGE)は`getBookPages`。欠けた寸法は`ReaderRepository.resolveDimensions`で後から補う。
     */
    private suspend fun fetch(
        client: KomgaClient,
        bookId: String,
    ): KomgaResult<OfflineBookRecord> {
        val book =
            when (val result = client.getBook(bookId)) {
                is KomgaResult.Failure -> return result
                is KomgaResult.Success -> result.value
            }
        val isEpub = book.media.mediaProfile.toBookMediaProfile() == BookMediaProfile.EPUB
        val pages =
            when (val result = if (isEpub) KomgaResult.Success(emptyList()) else client.getBookPages(bookId)) {
                is KomgaResult.Failure -> return result
                is KomgaResult.Success -> result.value
            }
        // 読書方向(決定階層 ②)とシリーズ名はbest-effort。取得できなくても本は開ける。
        val series = book.seriesId?.let { (client.getSeries(it) as? KomgaResult.Success)?.value }
        return KomgaResult.Success(OfflineBookRecord(book, pages, series?.name, series?.metadata?.readingDirection))
    }
}
