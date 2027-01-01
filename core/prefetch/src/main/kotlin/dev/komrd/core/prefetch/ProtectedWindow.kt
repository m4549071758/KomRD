package dev.komrd.core.prefetch

data class ProtectedWindow(
    val serverId: String,
    val currentBookId: String,
    val currentPageNumber: Int,
    val nextBookIds: Set<String>,
    val currentChapterIndex: Int? = null,
    val currentChapterHref: String? = null,
)
