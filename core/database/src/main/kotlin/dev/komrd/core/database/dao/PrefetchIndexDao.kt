package dev.komrd.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.komrd.core.database.entity.PrefetchIndexEntity

@Dao
@Suppress("TooManyFunctions")
interface PrefetchIndexDao {
    @Upsert
    suspend fun upsert(entity: PrefetchIndexEntity)

    @Query(
        """
        SELECT * FROM prefetch_index
        WHERE serverId = :serverId AND bookId = :bookId
            AND resourcePath = :resourcePath AND variant = :variant
        """,
    )
    suspend fun find(
        serverId: String,
        bookId: String,
        resourcePath: String,
        variant: String,
    ): PrefetchIndexEntity?

    @Query(
        """
        SELECT sizeBytes FROM prefetch_index
        WHERE serverId = :serverId AND bookId = :bookId
            AND resourcePath = :resourcePath AND variant = :variant
        """,
    )
    suspend fun sizeOf(
        serverId: String,
        bookId: String,
        resourcePath: String,
        variant: String,
    ): Long?

    @Query("SELECT * FROM prefetch_index WHERE serverId = :serverId AND bookId = :bookId ORDER BY lastAccessedAt ASC")
    suspend fun listByBook(
        serverId: String,
        bookId: String,
    ): List<PrefetchIndexEntity>

    @Query("SELECT * FROM prefetch_index ORDER BY lastAccessedAt ASC")
    suspend fun listAll(): List<PrefetchIndexEntity>

    @Query("SELECT * FROM prefetch_index WHERE serverId = :serverId AND resourceKind = :resourceKind")
    suspend fun listByKind(
        serverId: String,
        resourceKind: String,
    ): List<PrefetchIndexEntity>

    @Query("SELECT * FROM prefetch_index WHERE fetchedAt < :fetchedBefore LIMIT :limit")
    suspend fun listExpired(
        fetchedBefore: Long,
        limit: Int,
    ): List<PrefetchIndexEntity>

    @Query(
        """
        SELECT * FROM prefetch_index
        WHERE NOT (serverId = :serverId AND bookId IN (:bookIds)) AND resourceKind != 'INFO'
        ORDER BY lastAccessedAt ASC LIMIT :limit
        """,
    )
    suspend fun listOutside(
        serverId: String,
        bookIds: Set<String>,
        limit: Int,
    ): List<PrefetchIndexEntity>

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM prefetch_index")
    suspend fun sumBytes(): Long

    /** [fetchedAt]が一致する行だけを消す。取得し直した行は残る。削除件数を返す。 */
    @Query(
        """
        DELETE FROM prefetch_index
        WHERE serverId = :serverId AND bookId = :bookId
            AND resourcePath = :resourcePath AND variant = :variant AND fetchedAt = :fetchedAt
        """,
    )
    suspend fun deleteGeneration(
        serverId: String,
        bookId: String,
        resourcePath: String,
        variant: String,
        fetchedAt: Long,
    ): Int

    @Query("DELETE FROM prefetch_index WHERE serverId = :serverId AND bookId = :bookId")
    suspend fun deleteByBook(
        serverId: String,
        bookId: String,
    ): Int

    @Query("DELETE FROM prefetch_index WHERE serverId = :serverId")
    suspend fun deleteByServer(serverId: String): Int

    @Query(
        """
        UPDATE prefetch_index SET lastAccessedAt = :timestamp
        WHERE serverId = :serverId AND bookId = :bookId
            AND resourcePath = :resourcePath AND variant = :variant
        """,
    )
    suspend fun touchLastAccessedAt(
        serverId: String,
        bookId: String,
        resourcePath: String,
        variant: String,
        timestamp: Long,
    )
}
