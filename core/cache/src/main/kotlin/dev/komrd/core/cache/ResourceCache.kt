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

/** [PrefetchStore]の一意キーと同じ。これ以外を含めると、同じ保存先への取得が重なる。 */
data class ResourceKey(
    val serverId: String,
    val bookId: String,
    val resourcePath: String,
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

    /**
     * [kind]は保存時に記録する種別。
     * [open]が返した本文は必ず閉じる。本文の受信中の失敗は通信エラーとして返し、保存の失敗は例外にする。
     */
    suspend fun getOrFetch(
        key: ResourceKey,
        kind: String,
        open: suspend () -> KomgaResult<Source>,
    ): KomgaResult<CachedResource> =
        withContext(dispatcher) {
            lookup(key) ?: locks.withLock(key) { lookup(key) ?: download(key, kind, open) }
        }

    /** 保存済みのファイル。通信はしない。 */
    suspend fun find(key: ResourceKey): File? = withContext(dispatcher) { entryOf(key)?.file }

    private suspend fun lookup(key: ResourceKey): KomgaResult<CachedResource>? =
        entryOf(key)?.let { KomgaResult.Success(CachedResource(it.file, fromCache = true)) }

    private suspend fun entryOf(key: ResourceKey): PrefetchEntry? {
        val (serverId, bookId) = key
        return store.get(serverId, bookId, key.resourcePath, key.variant)
    }

    private suspend fun download(
        key: ResourceKey,
        kind: String,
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
                        resourceKind = kind,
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
