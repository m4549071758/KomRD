package dev.komrd.core.prefetch

import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.pageVariantFor
import dev.komrd.core.model.BookMediaProfile

data class PrefetchTarget(
    val bookId: String,
    val resourcePath: String,
    val resourceKind: String,
    val variant: String,
    val pageNumber: Int? = null,
    /** このtargetが属するBookの形式。続きの巻は表示中のBookと異なる場合がある。 */
    val mediaProfile: BookMediaProfile = BookMediaProfile.IMAGE,
) {
    companion object {
        fun page(
            bookId: String,
            pageNumber: Int,
            mediaProfile: BookMediaProfile,
        ): PrefetchTarget =
            PrefetchTarget(
                bookId = bookId,
                resourcePath = pageNumber.toString(),
                resourceKind = PrefetchStore.RESOURCE_KIND_PAGE,
                variant = pageVariantFor(mediaProfile),
                pageNumber = pageNumber,
                mediaProfile = mediaProfile,
            )

        fun epubResource(
            bookId: String,
            href: String,
            resourceKind: String,
        ): PrefetchTarget =
            PrefetchTarget(
                bookId = bookId,
                resourcePath = href,
                resourceKind = resourceKind,
                variant = PrefetchStore.VARIANT_FULL,
                mediaProfile = BookMediaProfile.EPUB,
            )
    }
}
