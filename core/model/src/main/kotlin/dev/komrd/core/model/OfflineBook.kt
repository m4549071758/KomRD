package dev.komrd.core.model

/** サーバにつながらなくても開ける本。[savedCount]と[totalCount]は、画像の本ではページ数、EPUBではファイル数。 */
data class OfflineBook(
    val book: Book,
    val savedCount: Int,
    val totalCount: Int,
) {
    val isComplete: Boolean get() = savedCount >= totalCount
}
