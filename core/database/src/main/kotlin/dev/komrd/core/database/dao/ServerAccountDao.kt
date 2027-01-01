package dev.komrd.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.komrd.core.database.entity.ServerEntity

/** しおりと未送信の進捗を、利用者ごとのキーの間で移し替える。 */
@Dao
abstract class ServerAccountDao {
    /**
     * 利用者が変わった[server]を保存する。[previousKey]のデータを[archiveKey]として残し、
     * [restoredKeys]に以前残したものがあれば、新しい利用者のデータとして戻す。
     */
    @Transaction
    open suspend fun switchAccount(
        server: ServerEntity,
        previousKey: String,
        archiveKey: String,
        restoredKeys: List<String>,
    ) {
        if (archiveKey != previousKey) moveAll(server.id, previousKey, archiveKey)
        upsert(server)
        restoredKeys.forEach { moveAll(server.id, it, server.accountKey) }
    }

    /** [archiveKey]として残したデータを[accountKey]へ合流させる。両方にあるものは[accountKey]側を採る。 */
    @Transaction
    open suspend fun mergeArchive(
        serverId: String,
        accountKey: String,
        archiveKey: String,
    ) {
        moveAll(serverId, accountKey, archiveKey)
        moveAll(serverId, archiveKey, accountKey)
    }

    private suspend fun moveAll(
        serverId: String,
        from: String,
        to: String,
    ) {
        moveReadProgress(serverId, from, to)
        moveEpubProgress(serverId, from, to)
        moveBookmarks(serverId, from, to)
    }

    @Upsert
    protected abstract suspend fun upsert(server: ServerEntity)

    @Query(
        """
        UPDATE OR REPLACE read_progress_queue SET accountKey = :to
        WHERE serverId = :serverId AND accountKey = :from
        """,
    )
    protected abstract suspend fun moveReadProgress(
        serverId: String,
        from: String,
        to: String,
    )

    @Query(
        """
        UPDATE OR REPLACE epub_progress_queue SET accountKey = :to
        WHERE serverId = :serverId AND accountKey = :from
        """,
    )
    protected abstract suspend fun moveEpubProgress(
        serverId: String,
        from: String,
        to: String,
    )

    @Query("UPDATE OR REPLACE bookmarks SET accountKey = :to WHERE serverId = :serverId AND accountKey = :from")
    protected abstract suspend fun moveBookmarks(
        serverId: String,
        from: String,
        to: String,
    )
}
