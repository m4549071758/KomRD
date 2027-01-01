package dev.komrd.core.cache

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.BookPageImage
import okhttp3.Call
import okhttp3.Request
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.Source
import java.io.File
import java.io.IOException

class PrefetchFetcherFactory(
    private val callFactory: Call.Factory,
    private val cache: ResourceCache,
    private val trimmer: DisplayCacheTrimmer,
) : Fetcher.Factory<BookPageImage> {
    override fun create(
        data: BookPageImage,
        options: Options,
        imageLoader: ImageLoader,
    ): Fetcher = PrefetchFetcher(data, callFactory, cache, trimmer)
}

internal class PrefetchFetcher(
    private val data: BookPageImage,
    private val callFactory: Call.Factory,
    private val cache: ResourceCache,
    private val trimmer: DisplayCacheTrimmer,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val key =
            ResourceKey(
                serverId = data.serverId,
                bookId = data.bookId,
                resourcePath = data.pageNumber.toString(),
                resourceKind = PrefetchStore.RESOURCE_KIND_PAGE,
                variant = data.variant,
            )
        val page =
            when (val result = cache.getOrFetch(key) { openPage() }) {
                is KomgaResult.Success -> result.value
                is KomgaResult.Failure -> throw IOException("Page fetch failed: ${result.error.message}")
            }
        if (!page.fromCache) trimmer.onDisplayed(data.serverId, data.bookId, data.pageNumber)
        return SourceFetchResult(
            source = ImageSource(page.file.toOkioPath(), FileSystem.SYSTEM),
            mimeType = sniffFileMime(page.file),
            dataSource = if (page.fromCache) DataSource.DISK else DataSource.NETWORK,
        )
    }

    private fun openPage(): KomgaResult<Source> {
        val response = callFactory.newCall(Request.Builder().url(data.url).build()).execute()
        if (response.isSuccessful) return KomgaResult.Success(response.body.source())
        response.close()
        return KomgaResult.Failure(KomgaError.Http(response.code, "HTTP ${response.code}"))
    }
}

class PrefetchKeyer : Keyer<BookPageImage> {
    override fun key(
        data: BookPageImage,
        options: Options,
    ): String = "prefetch:${data.serverId}:${data.bookId}:${data.pageNumber}:${data.variant}"
}

/** 画像magic bytesからMIMEを推定(不明はnull・Coil Decoderへ推譲)。 */
internal fun sniffImageMime(bytes: ByteArray): String? =
    when {
        bytes.size < 4 -> null
        isJpeg(bytes) -> "image/jpeg"
        isPng(bytes) -> "image/png"
        isWebp(bytes) -> "image/webp"
        isGif(bytes) -> "image/gif"
        else -> null
    }

private fun isJpeg(bytes: ByteArray): Boolean = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

private fun isPng(bytes: ByteArray): Boolean =
    bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte()

private fun isWebp(bytes: ByteArray): Boolean =
    bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() &&
        bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() &&
        bytes[11] == 'P'.code.toByte()

private fun isGif(bytes: ByteArray): Boolean =
    bytes[0] == 'G'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == '8'.code.toByte()

/** ファイル先頭16バイトを読んでMIMEを推定(全文読込回避)。 */
internal fun sniffFileMime(file: File): String? {
    file.inputStream().use { input ->
        val head = ByteArray(16)
        val read = input.read(head)
        if (read <= 0) return null
        return sniffImageMime(if (read < 16) head.copyOf(read) else head)
    }
}
