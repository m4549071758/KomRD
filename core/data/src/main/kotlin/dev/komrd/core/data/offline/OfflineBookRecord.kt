package dev.komrd.core.data.offline

import dev.komrd.core.network.dto.BookDto
import dev.komrd.core.network.dto.BookPageDto
import dev.komrd.core.network.dto.BookReadProgressDto
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** 本を開くのに必要なサーバの応答。[pages]はEPUBでは空。 */
@Serializable
internal data class OfflineBookRecord(
    val book: BookDto,
    val pages: List<BookPageDto> = emptyList(),
    val seriesName: String? = null,
    val seriesReadingDirection: String? = null,
)

/** 端末で最後に読んだ位置。画像の本は[page]、EPUBは[href]以下を使う。どれも無ければ未読。 */
@Serializable
internal data class OfflinePosition(
    val page: Int? = null,
    val completed: Boolean = false,
    val href: String? = null,
    val progression: Float? = null,
    val totalProgression: Float? = null,
) {
    fun toReadProgress(pagesCount: Int): BookReadProgressDto? =
        when {
            completed -> BookReadProgressDto(page = page ?: pagesCount, completed = true)
            page != null -> BookReadProgressDto(page = page, completed = false)
            totalProgression != null ->
                BookReadProgressDto(
                    page = (totalProgression * pagesCount).roundToInt().coerceAtLeast(1),
                    completed = false,
                )
            else -> null
        }
}

/** 利用者を変えた後に、前の利用者の本や位置を見せない。 */
@Serializable
internal data class AccountScoped<T>(
    val accountKey: String,
    val value: T,
)
