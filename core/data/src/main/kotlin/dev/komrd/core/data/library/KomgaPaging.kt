package dev.komrd.core.data.library

import androidx.paging.PagingConfig

/** Komgaはページ番号で区切るため、全ての取得で同じ件数を使わないと範囲が重なる。 */
internal fun komgaPagingConfig() =
    PagingConfig(
        pageSize = LibraryRepository.PAGE_SIZE,
        initialLoadSize = LibraryRepository.PAGE_SIZE,
        enablePlaceholders = false,
    )
