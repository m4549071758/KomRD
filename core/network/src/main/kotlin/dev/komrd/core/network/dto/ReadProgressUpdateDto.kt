package dev.komrd.core.network.dto

import kotlinx.serialization.Serializable

/** [completed]がtrueなら[page]は省ける。 */
@Serializable
data class ReadProgressUpdateDto(
    val page: Int? = null,
    val completed: Boolean,
)
