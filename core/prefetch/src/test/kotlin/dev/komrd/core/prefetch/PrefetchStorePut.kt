package dev.komrd.core.prefetch

import dev.komrd.core.cache.PrefetchEntry
import dev.komrd.core.cache.PrefetchStore
import okio.Buffer

/** テストデータをバイト列のまま保存する。 */
internal suspend fun PrefetchStore.put(
    serverId: String,
    bookId: String,
    resourcePath: String,
    resourceKind: String,
    variant: String,
    bytes: ByteArray,
    etag: String?,
): PrefetchEntry = put(serverId, bookId, resourcePath, resourceKind, variant, Buffer().write(bytes), etag)
