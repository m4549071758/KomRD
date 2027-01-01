package dev.komrd.core.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BookDto(
    val id: String,
    val seriesId: String? = null,
    val libraryId: String? = null,
    val name: String,
    val metadata: BookMetadataDto = BookMetadataDto(),
    val media: BookMediaDto = BookMediaDto(),
    val readProgress: BookReadProgressDto? = null,
)

/** [page]は1始まり。未読のBookではreadProgress自体がnull。 */
@Serializable
data class BookReadProgressDto(
    val page: Int,
    val completed: Boolean,
    /** サーバが最後に記録した読書日時(ISO 8601)。 */
    val readDate: String? = null,
)

@Serializable
data class BookMetadataDto(
    val title: String? = null,
    val number: String? = null,
    val numberSort: Float? = null,
    val readingDirection: String? = null,
)

@Serializable
data class BookMediaDto(
    val pagesCount: Int? = null,
    @SerialName("mediaProfile") val mediaProfile: String? = null,
    val mediaType: String? = null,
)
