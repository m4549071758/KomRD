package dev.komrd.core.model

data class NextBook(
    val bookId: String,
    val pagesCount: Int,
    val mediaProfile: BookMediaProfile = BookMediaProfile.IMAGE,
)
