package dev.komrd.core.cache

import dev.komrd.core.common.concurrent.KeyedMutex
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import java.io.File
import java.io.IOException

data class ResourceKey(
    val serverId: String,
    val bookId: String,
    val resourcePath: String,
    val resourceKind: String,
    val variant: String,
)

data class CachedResource(
    val file: File,
    val fromCache: Boolean,
)

/**
 * 保存済みならそれを返し、無ければ取得して保存する。
 * 表示・先読み・寸法解決が同じリソースを同時に要求しても、ダウンロードは1回で済む。
 */
class ResourceCache(
    private val store: PrefetchStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val locks = KeyedMutex<ResourceKey>()

    /** [open]が返した本文は必ず閉じる。本文の受信中の失敗は通信エラーとして返し、保存の失敗は例外にする。 */
    suspend fun getOrFetch(
        key: ResourceKey,
        open: suspend () -> KomgaResult<Source>,
    ): KomgaResult<CachedResource> =
        withContext(dispatcher) {
            lookup(key) ?: locks.withLock(key) { lookup(key) ?: download(key, open) }
        }

    private suspend fun lookup(key: ResourceKey): KomgaResult<CachedResource>? =
        store
            .get(key.serverId, key.bookId, key.resourcePath, key.variant)
            ?.let { KomgaResult.Success(CachedResource(it.file, fromCache = true)) }

    private suspend fun download(
        key: ResourceKey,
        open: suspend () -> KomgaResult<Source>,
    ): KomgaResult<CachedResource> {
        val source =
            when (val opened = open()) {
                is KomgaResult.Failure -> return opened
                is KomgaResult.Success -> opened.value
            }
        return try {
            val entry =
                DownloadSource(source).use { body ->
                    store.put(
                        serverId = key.serverId,
                        bookId = key.bookId,
                        resourcePath = key.resourcePath,
                        resourceKind = key.resourceKind,
                        variant = key.variant,
                        source = body,
                        etag = null,
                    )
                }
            KomgaResult.Success(CachedResource(entry.file, fromCache = false))
        } catch (e: DownloadInterruptedException) {
            KomgaResult.Failure(KomgaError.Network(e.message ?: "Download interrupted."))
        }
    }
}

private class DownloadInterruptedException(
    cause: IOException,
) : IOException(cause.message, cause)

/** 受信側の失敗を、保存先の失敗と区別できるようにする。 */
private class DownloadSource(
    delegate: Source,
) : ForwardingSource(delegate) {
    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long =
        try {
            super.read(sink, byteCount)
        } catch (e: IOException) {
            throw DownloadInterruptedException(e)
        }
}
