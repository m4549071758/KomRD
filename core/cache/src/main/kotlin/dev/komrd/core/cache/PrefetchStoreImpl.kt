package dev.komrd.core.cache

import dev.komrd.core.database.dao.PrefetchIndexDao
import dev.komrd.core.database.entity.PrefetchIndexEntity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Source
import okio.buffer
import okio.sink
import java.io.File
import java.io.IOException
import javax.inject.Inject

@Suppress("TooManyFunctions") // CRUD+list系+内部ヘルパ。Storeの責務集約。分割は可読性を搕くため見送り。
class PrefetchStoreImpl
    @Inject
    constructor(
        private val dao: PrefetchIndexDao,
        private val prefetchDir: File,
        private val clock: () -> Long = System::currentTimeMillis,
    ) : PrefetchStore {
        /** 索引の変更と[totalBytes]の更新を一組にする。 */
        private val indexLock = Mutex()

        /** 保持バイト数の合計。nullなら次に必要になったとき索引から数え直す。 */
        private var totalBytes: Long? = null

        override suspend fun put(
            serverId: String,
            bookId: String,
            resourcePath: String,
            resourceKind: String,
            variant: String,
            source: Source,
            etag: String?,
        ): PrefetchEntry {
            val file = fileFor(serverId, bookId, resourcePath, variant)
            replaceAtomically(file) { temp -> copy(source, temp) }
            val now = clock()
            val entity =
                PrefetchIndexEntity(
                    serverId = serverId,
                    bookId = bookId,
                    pageNumber = resourcePath.toIntOrNull(),
                    variant = variant,
                    resourcePath = resourcePath,
                    resourceKind = resourceKind,
                    filePath = file.absolutePath,
                    sizeBytes = file.length(),
                    fetchedAt = now,
                    lastAccessedAt = now,
                    etag = etag,
                )
            var indexed = false
            try {
                changeIndex { total ->
                    val replaced = dao.sizeOf(serverId, bookId, resourcePath, variant) ?: 0L
                    dao.upsert(entity)
                    total + entity.sizeBytes - replaced
                }
                indexed = true
            } finally {
                // サーバ削除と競合すると索引だけ登録できない。追跡できないファイルを残さない。
                if (!indexed) file.delete()
            }
            return toEntry(entity)
        }

        override suspend fun get(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
        ): PrefetchEntry? {
            val entity = dao.find(serverId, bookId, resourcePath, variant)
            if (entity == null || !File(entity.filePath).exists()) {
                entity?.let { deleteRow(it) }
                return null
            }
            return toEntry(entity, lastAccessedAt = touch(entity))
        }

        /** 前回から間隔が空いていれば最終アクセス時刻を更新する。記録されている時刻を返す。 */
        private suspend fun touch(entity: PrefetchIndexEntity): Long {
            val now = clock()
            if (now - entity.lastAccessedAt < TOUCH_INTERVAL_MS) return entity.lastAccessedAt
            with(entity) { dao.touchLastAccessedAt(serverId, bookId, resourcePath, variant, now) }
            return now
        }

        override suspend fun listByBook(
            serverId: String,
            bookId: String,
        ): List<PrefetchEntry> = dao.listByBook(serverId, bookId).toEntries()

        override suspend fun listAll() = dao.listAll().toEntries()

        override suspend fun listByKind(
            serverId: String,
            resourceKind: String,
        ): List<PrefetchEntry> = dao.listByKind(serverId, resourceKind).toEntries()

        override suspend fun listExpired(
            fetchedBefore: Long,
            limit: Int,
        ): List<PrefetchEntry> = dao.listExpired(fetchedBefore, limit).toEntries()

        override suspend fun listOutside(
            serverId: String,
            bookIds: Set<String>,
            limit: Int,
        ): List<PrefetchEntry> = dao.listOutside(serverId, bookIds, limit).toEntries()

        override suspend fun sumBytes(): Long = indexLock.withLock { currentTotal() }

        override suspend fun delete(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
        ): Boolean {
            val entity = dao.find(serverId, bookId, resourcePath, variant) ?: return false
            File(entity.filePath).delete()
            deleteRow(entity)
            return true
        }

        override suspend fun deleteByBook(
            serverId: String,
            bookId: String,
        ): Int {
            directoryOf(serverId, bookId).deleteRecursively()
            return indexLock.withLock {
                totalBytes = null
                dao.deleteByBook(serverId, bookId)
            }
        }

        override suspend fun deleteByServer(serverId: String): Int {
            directoryOf(serverId).deleteRecursively()
            return indexLock.withLock {
                totalBytes = null
                dao.deleteByServer(serverId)
            }
        }

        private suspend fun deleteRow(entity: PrefetchIndexEntity) =
            changeIndex { total ->
                // 取得し直しと入れ違いになった場合は、新しい行を消さない。
                val deleted =
                    with(entity) { dao.deleteGeneration(serverId, bookId, resourcePath, variant, fetchedAt) }
                if (deleted > 0) total - entity.sizeBytes else total
            }

        /** [change]が失敗したら合計を捨て、次回に索引から数え直す。 */
        private suspend fun changeIndex(change: suspend (total: Long) -> Long) =
            indexLock.withLock {
                val before = currentTotal()
                totalBytes = null
                totalBytes = change(before)
            }

        private suspend fun currentTotal(): Long = totalBytes ?: dao.sumBytes().also { totalBytes = it }

        private suspend fun copy(
            source: Source,
            target: File,
        ) {
            target.sink().buffer().use { sink ->
                while (source.read(sink.buffer, COPY_CHUNK_BYTES) != -1L) {
                    currentCoroutineContext().ensureActive()
                    sink.emitCompleteSegments()
                }
            }
        }

        private fun directoryOf(vararg segments: String): File = contained(segments.fold(prefetchDir, ::File))

        private fun fileFor(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
        ): File {
            val base = File(directoryOf(serverId, bookId), resourcePath)
            return contained(File(base.parentFile, "${base.name}_$variant"))
        }

        /** EPUB内のパスはサーバ由来のため、`..`で保存先の外へ出るものを拒む。 */
        private fun contained(file: File): File {
            if (!file.canonicalPath.startsWith(prefetchDir.canonicalPath + File.separator)) {
                throw IOException("Resource path escapes the cache directory: $file")
            }
            return file
        }

        private fun toEntry(
            entity: PrefetchIndexEntity,
            lastAccessedAt: Long = entity.lastAccessedAt,
        ): PrefetchEntry =
            PrefetchEntry(
                serverId = entity.serverId,
                bookId = entity.bookId,
                resourcePath = entity.resourcePath,
                resourceKind = entity.resourceKind,
                variant = entity.variant,
                file = File(entity.filePath),
                sizeBytes = entity.sizeBytes,
                fetchedAt = entity.fetchedAt,
                lastAccessedAt = lastAccessedAt,
                etag = entity.etag,
                pageNumber = entity.pageNumber,
            )

        private fun List<PrefetchIndexEntity>.toEntries(): List<PrefetchEntry> = map { toEntry(it) }

        private companion object {
            const val COPY_CHUNK_BYTES = 64L * 1024

            /** 破棄順を大きく狂わせずに、再表示のたびのDB書き込みを避ける間隔。 */
            const val TOUCH_INTERVAL_MS = 10L * 60 * 1000
        }
    }
