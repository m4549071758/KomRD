package dev.komrd.core.model

data class Book(
    val id: String,
    val serverId: String,
    val seriesId: String?,
    val name: String,
    val thumbnailUrl: String,
    val pagesCount: Int? = null,
    /** 読みかけのページ番号(1始まり)。未読・読了済みはnull。 */
    val lastReadPage: Int? = null,
    val isEpub: Boolean = false,
    val isRead: Boolean = false,
) {
    /** 読みかけの進捗(0..1)。未読・読了済み・ページ数不明はnull。 */
    val progress: Float?
        get() {
            val page = lastReadPage ?: return null
            val count = pagesCount?.takeIf { it > 0 } ?: return null
            return (page.toFloat() / count).coerceIn(0f, 1f)
        }
}
