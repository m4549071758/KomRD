package dev.komrd.core.data.reader

import android.graphics.BitmapFactory
import dev.komrd.core.cache.DisplayCacheTrimmer
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.ResourceCache
import dev.komrd.core.cache.ResourceKey
import dev.komrd.core.cache.pageVariantFor
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookMediaProfile
import dev.komrd.core.model.BookPage
import dev.komrd.core.network.KomgaClient

interface PageDimensionResolver {
    /** [page]の寸法を調べて返す。調べられなければそのまま返す。 */
    suspend fun resolve(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
    ): BookPage
}

/**
 * 何もしない既定実装(ページをそのまま返す)。寸法が既に揃っている、または
 * フォールバック不要な場面(主にテスト)で使う。
 */
object NoOpPageDimensionResolver : PageDimensionResolver {
    override suspend fun resolve(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
    ): BookPage = page
}

/**
 * ページ画像のヘッダのみデコード([BitmapFactory.Options.inJustDecodeBounds])し実寸を読み取る。
 * 画像は表示・先読みと同じキャッシュを通すため、二重にダウンロードしない。
 */
class BitmapFactoryPageDimensionResolver(
    private val cache: ResourceCache,
    private val trimmer: DisplayCacheTrimmer,
) : PageDimensionResolver {
    override suspend fun resolve(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
    ): BookPage {
        val key =
            ResourceKey(
                serverId = book.serverId,
                bookId = book.id,
                resourcePath = page.number.toString(),
                resourceKind = PrefetchStore.RESOURCE_KIND_PAGE,
                variant = pageVariantFor(book.mediaProfile),
            )
        val convert = if (book.mediaProfile == BookMediaProfile.PDF) "jpeg" else null
        val image =
            cache.getOrFetch(key) {
                when (val body = client.getBookPage(book.id, page.number, convert)) {
                    is KomgaResult.Failure -> body
                    is KomgaResult.Success -> KomgaResult.Success(body.value.source())
                }
            }
        if (image !is KomgaResult.Success) return page
        if (!image.value.fromCache) trimmer.onDisplayed(book.serverId, book.id, page.number)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.value.file.path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) {
            page.copy(width = options.outWidth, height = options.outHeight)
        } else {
            page
        }
    }
}
