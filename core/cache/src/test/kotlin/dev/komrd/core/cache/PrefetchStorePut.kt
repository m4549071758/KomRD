package dev.komrd.core.cache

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
