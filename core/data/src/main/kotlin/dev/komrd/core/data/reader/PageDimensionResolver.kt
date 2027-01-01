package dev.komrd.core.data.reader

import android.database.SQLException
import android.graphics.BitmapFactory
import android.util.Log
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

interface PageDimensionResolver {
    /** [page]の寸法を調べて返す。調べられなければそのまま返す。[cachedOnly]なら通信しない。 */
    suspend fun resolve(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
        cachedOnly: Boolean,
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
        cachedOnly: Boolean,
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
        cachedOnly: Boolean,
    ): BookPage =
        withContext(Dispatchers.IO) {
            try {
                val image = imageOf(client, book, page, cachedOnly)
                if (image != null) measure(image, page) else page
            } catch (e: IOException) {
                page.also { Log.w(TAG, "Failed to measure page ${page.number} of ${book.id}", e) }
            } catch (e: SQLException) {
                page.also { Log.w(TAG, "Failed to measure page ${page.number} of ${book.id}", e) }
            }
        }

    @Suppress("ReturnCount") // 保存済みのみ・取得失敗の早期returnが明示的なため許容
    private suspend fun imageOf(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
        cachedOnly: Boolean,
    ): File? {
        val key =
            ResourceKey(
                serverId = book.serverId,
                bookId = book.id,
                resourcePath = page.number.toString(),
                variant = pageVariantFor(book.mediaProfile),
            )
        if (cachedOnly) return cache.find(key)
        val convert = if (book.mediaProfile == BookMediaProfile.PDF) "jpeg" else null
        val image =
            cache.getOrFetch(key, PrefetchStore.RESOURCE_KIND_PAGE) {
                when (val body = client.getBookPage(book.id, page.number, convert)) {
                    is KomgaResult.Failure -> body
                    is KomgaResult.Success -> KomgaResult.Success(body.value.source())
                }
            }
        if (image !is KomgaResult.Success) return null
        if (!image.value.fromCache) trimmer.onDisplayed(book.serverId, book.id, page.number)
        return image.value.file
    }

    private fun measure(
        image: File,
        page: BookPage,
    ): BookPage {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) {
            page.copy(width = options.outWidth, height = options.outHeight)
        } else {
            page
        }
    }

    private companion object {
        const val TAG = "PageDimensionResolver"
    }
}
