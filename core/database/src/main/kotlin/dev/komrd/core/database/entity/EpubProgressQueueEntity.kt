package dev.komrd.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

@Entity(
    tableName = "epub_progress_queue",
    primaryKeys = ["serverId", "accountKey", "bookId"],
    foreignKeys = [
        ForeignKey(
            entity = ServerEntity::class,
            parentColumns = ["id"],
            childColumns = ["serverId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class EpubProgressQueueEntity(
    val serverId: String,
    val bookId: String,
    val locatorJson: String,
    val updatedAt: Long,
    /** [ServerEntity.accountKey]。 */
    val accountKey: String = "",
    /** サーバ上の位置を知らないまま読んだ。サーバの方が進んでいれば送らない。 */
    @ColumnInfo(defaultValue = "0")
    val serverPositionUnknown: Boolean = false,
)
