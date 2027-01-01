package dev.komrd.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.komrd.core.database.entity.BookmarkEntity
import kotlinx.coroutines.flow.Flow

/** 読み取りと削除は、サーバの現在の利用者のしおりだけを対象にする。 */
@Dao
interface BookmarkDao {
    @Query("SELECT accountKey FROM servers WHERE id = :serverId")
    suspend fun currentAccountKey(serverId: String): String?

    @Upsert
    suspend fun upsert(entity: BookmarkEntity)

    @Query(
        """
        DELETE FROM bookmarks
        WHERE serverId = :serverId AND bookId = :bookId AND pageNumber = :pageNumber
            AND accountKey = (SELECT accountKey FROM servers WHERE id = :serverId)
        """,
    )
    suspend fun delete(
        serverId: String,
        bookId: String,
        pageNumber: Int,
    )

    @Query(
        """
        SELECT * FROM bookmarks
        WHERE serverId = :serverId AND bookId = :bookId
            AND accountKey = (SELECT accountKey FROM servers WHERE id = :serverId)
        ORDER BY pageNumber ASC
        """,
    )
    fun observeByBook(
        serverId: String,
        bookId: String,
    ): Flow<List<BookmarkEntity>>
}
