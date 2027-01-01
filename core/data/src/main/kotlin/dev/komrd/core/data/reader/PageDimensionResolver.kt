package dev.komrd.core.data.reader

import android.database.SQLException
import android.graphics.BitmapFactory
import android.util.Log
import dev.komrd.core.cache.DisplayCacheTrimmer
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.ResourceCache
import dev.komrd.core.cache.ResourceKey
import dev.komrd.core.cache.pageVariantFor
import dev.komrd.core.common.error.KomgaError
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
    /** [page]の寸法を調べる。[cachedOnly]なら通信しない。 */
    suspend fun resolve(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
        cachedOnly: Boolean,
    ): PageDimensionResult
}

sealed interface PageDimensionResult {
    data class Found(
        val page: BookPage,
    ) : PageDimensionResult

    /** このページだけの問題(未保存・404・壊れた画像など)。他のページは調べられる。 */
    data object Unavailable : PageDimensionResult

    /** 圏外・認証失敗・容量不足など、他のページでも同じ結果になる問題。 */
    data object Blocked : PageDimensionResult
}

/**
 * 何も調べない既定実装。寸法が既に揃っている、または
 * フォールバック不要な場面(主にテスト)で使う。
 */
object NoOpPageDimensionResolver : PageDimensionResolver {
    override suspend fun resolve(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
        cachedOnly: Boolean,
    ): PageDimensionResult = PageDimensionResult.Unavailable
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
    ): PageDimensionResult =
        withContext(Dispatchers.IO) {
            try {
                val key =
                    ResourceKey(
                        serverId = book.serverId,
                        bookId = book.id,
                        resourcePath = page.number.toString(),
                        variant = pageVariantFor(book.mediaProfile),
                    )
                if (cachedOnly) cache.find(key).measure(page) else fetch(client, book, page, key)
            } catch (e: IOException) {
                storageFailed(book, page, e)
            } catch (e: SQLException) {
                storageFailed(book, page, e)
            }
        }

    private fun storageFailed(
        book: BookDetail,
        page: BookPage,
        cause: Exception,
    ): PageDimensionResult {
        Log.w(TAG, "Failed to store page ${page.number} of ${book.id}", cause)
        return PageDimensionResult.Blocked
    }

    private suspend fun fetch(
        client: KomgaClient,
        book: BookDetail,
        page: BookPage,
        key: ResourceKey,
    ): PageDimensionResult {
        val convert = if (book.mediaProfile == BookMediaProfile.PDF) "jpeg" else null
        val image =
            cache.getOrFetch(key, PrefetchStore.RESOURCE_KIND_PAGE) {
                when (val body = client.getBookPage(book.id, page.number, convert)) {
                    is KomgaResult.Failure -> body
                    is KomgaResult.Success -> KomgaResult.Success(body.value.source())
                }
            }
        return when (image) {
            is KomgaResult.Failure ->
                if (image.error is KomgaError.Http) PageDimensionResult.Unavailable else PageDimensionResult.Blocked
            is KomgaResult.Success -> {
                if (!image.value.fromCache) trimmer.onDisplayed(book.serverId, book.id, page.number)
                image.value.file.measure(page)
            }
        }
    }

    private fun File?.measure(page: BookPage): PageDimensionResult {
        if (this == null) return PageDimensionResult.Unavailable
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) {
            PageDimensionResult.Found(page.copy(width = options.outWidth, height = options.outHeight))
        } else {
            PageDimensionResult.Unavailable
        }
    }

    private companion object {
        const val TAG = "PageDimensionResolver"
    }
}
