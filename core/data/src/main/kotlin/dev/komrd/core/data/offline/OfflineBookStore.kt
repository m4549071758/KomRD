package dev.komrd.core.data.offline

import android.database.SQLException
import android.util.Log
import dev.komrd.core.cache.PrefetchEntry
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.pageVariantFor
import dev.komrd.core.data.epub.toEpubManifest
import dev.komrd.core.data.library.toDomain
import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.OfflineBook
import dev.komrd.core.model.Server
import dev.komrd.core.model.isEpub
import dev.komrd.core.model.toBookMediaProfile
import dev.komrd.core.network.KomgaJson
import dev.komrd.core.network.dto.WPPublicationDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import okio.Buffer
import java.io.IOException

/**
 * 圏外で本を開くための情報を、先読みしたページと同じ場所に保存する。
 * 保存期限・本やサーバ単位の削除は[PrefetchStore]に従う。
 * 補助機能のため、読み書きの失敗は記録だけして、本の表示を妨げない。
 */
@Suppress("TooManyFunctions") // 本の情報・目次・位置の読み書きを1か所に集約する。
class OfflineBookStore(
    private val store: PrefetchStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : OfflineLibrary {
    private class Stored<T>(
        val value: T,
        val savedAt: Long,
    )

    internal suspend fun saveBook(
        server: Server,
        record: OfflineBookRecord,
    ) = write(server, record.book.id, BOOK_PATH, OfflineBookRecord.serializer(), record)

    /** サーバから取得した後に端末で読み進めていれば、進捗をその位置に置き換えて返す。 */
    internal suspend fun findBook(
        server: Server,
        bookId: String,
    ): OfflineBookRecord? {
        val stored = read(server, bookId, BOOK_PATH, OfflineBookRecord.serializer()) ?: return null
        val position = read(server, bookId, POSITION_PATH, OfflinePosition.serializer())
        val record = stored.value
        return if (position == null || position.savedAt < stored.savedAt) {
            record
        } else {
            val progress = position.value.toReadProgress(record.book.media.pagesCount ?: 0)
            record.copy(book = record.book.copy(readProgress = progress))
        }
    }

    internal suspend fun saveManifest(
        server: Server,
        bookId: String,
        manifest: WPPublicationDto,
    ) = write(server, bookId, MANIFEST_PATH, WPPublicationDto.serializer(), manifest)

    internal suspend fun findManifest(
        server: Server,
        bookId: String,
    ): WPPublicationDto? = read(server, bookId, MANIFEST_PATH, WPPublicationDto.serializer())?.value

    override suspend fun savePage(
        server: Server,
        bookId: String,
        page: Int,
        completed: Boolean,
    ) = savePosition(server, bookId, OfflinePosition(page = page, completed = completed))

    override suspend fun saveLocator(
        server: Server,
        bookId: String,
        locator: EpubLocator?,
    ) = savePosition(
        server,
        bookId,
        OfflinePosition(
            href = locator?.href,
            progression = locator?.progression,
            totalProgression = locator?.totalProgression,
        ),
    )

    override suspend fun findLocator(
        server: Server,
        bookId: String,
    ): EpubLocator? {
        val position = read(server, bookId, POSITION_PATH, OfflinePosition.serializer())?.value
        val href = position?.href ?: return null
        return EpubLocator(href, position.progression, position.totalProgression, position = null)
    }

    override suspend fun setBookRead(
        server: Server,
        bookId: String,
        read: Boolean,
    ) = savePosition(server, bookId, OfflinePosition(completed = read))

    override suspend fun setSeriesRead(
        server: Server,
        seriesId: String,
        read: Boolean,
    ) = records(server).filter { it.book.seriesId == seriesId }.forEach { setBookRead(server, it.book.id, read) }

    override suspend fun listBooks(server: Server): List<OfflineBook> {
        val shelved =
            records(server).mapNotNull { record ->
                val entries = withContext(dispatcher) { store.listByBook(server.id, record.book.id) }
                val content = entries.filter { it.resourceKind != PrefetchStore.RESOURCE_KIND_INFO }
                availability(server, record, content)?.let { book ->
                    Shelved(book, record.book.metadata.numberSort ?: 0f, content.maxOf { it.lastAccessedAt })
                }
            }
        return shelved
            .groupBy { it.offline.book.seriesId ?: it.offline.book.id }
            .values
            .sortedByDescending { volumes -> volumes.maxOf { it.usedAt } }
            .flatMap { volumes -> volumes.sortedBy { it.number } }
            .map { it.offline }
    }

    private class Shelved(
        val offline: OfflineBook,
        val number: Float,
        val usedAt: Long,
    )

    private suspend fun availability(
        server: Server,
        record: OfflineBookRecord,
        content: List<PrefetchEntry>,
    ): OfflineBook? {
        val profile =
            record.book.media.mediaProfile
                .toBookMediaProfile()
        val saved =
            if (profile.isEpub) {
                content.mapTo(mutableSetOf()) { it.resourcePath }
            } else {
                content.filter { it.variant == pageVariantFor(profile) }.mapTo(mutableSetOf()) { it.resourcePath }
            }
        val needed =
            if (profile.isEpub) {
                val manifest = findManifest(server, record.book.id)?.toEpubManifest() ?: return null
                (manifest.readingOrder.map { it.href } + manifest.resources.map { it.href }).toSet()
            } else {
                record.pages.mapTo(mutableSetOf()) { it.number.toString() }
            }
        val savedCount = needed.count { it in saved }
        return if (savedCount == 0) null else OfflineBook(record.book.toDomain(server), savedCount, needed.size)
    }

    private suspend fun records(server: Server): List<OfflineBookRecord> =
        withContext(dispatcher) { store.listByKind(server.id, PrefetchStore.RESOURCE_KIND_INFO) }
            .filter { it.resourcePath == BOOK_PATH }
            .mapNotNull { findBook(server, it.bookId) }

    private suspend fun savePosition(
        server: Server,
        bookId: String,
        position: OfflinePosition,
    ) = write(server, bookId, POSITION_PATH, OfflinePosition.serializer(), position)

    private suspend fun <T> write(
        server: Server,
        bookId: String,
        path: String,
        serializer: KSerializer<T>,
        value: T,
    ) = withContext(dispatcher) {
        val scoped = AccountScoped(server.accountKey, value)
        val json = KomgaJson.encodeToString(AccountScoped.serializer(serializer), scoped)
        try {
            store.put(
                serverId = server.id,
                bookId = bookId,
                resourcePath = path,
                resourceKind = PrefetchStore.RESOURCE_KIND_INFO,
                variant = VARIANT,
                source = Buffer().writeUtf8(json),
                etag = null,
            )
        } catch (e: IOException) {
            Log.w(TAG, "Failed to save $path of $bookId", e)
        } catch (e: SQLException) {
            Log.w(TAG, "Failed to save $path of $bookId", e)
        }
        Unit
    }

    private suspend fun <T> read(
        server: Server,
        bookId: String,
        path: String,
        serializer: KSerializer<T>,
    ): Stored<T>? =
        withContext(dispatcher) {
            val entry = store.get(server.id, bookId, path, VARIANT) ?: return@withContext null
            try {
                val scoped = KomgaJson.decodeFromString(AccountScoped.serializer(serializer), entry.file.readText())
                if (scoped.accountKey == server.accountKey) Stored(scoped.value, entry.fetchedAt) else null
            } catch (e: IOException) {
                Log.w(TAG, "Failed to read $path of $bookId", e)
                null
            } catch (e: SerializationException) {
                Log.w(TAG, "Failed to parse $path of $bookId", e)
                null
            }
        }

    private companion object {
        const val TAG = "OfflineBookStore"
        const val VARIANT = "info"

        // EPUB内のファイル名と重ならない名前にする。
        const val BOOK_PATH = ".komrd-book"
        const val MANIFEST_PATH = ".komrd-manifest"
        const val POSITION_PATH = ".komrd-position"
    }
}
