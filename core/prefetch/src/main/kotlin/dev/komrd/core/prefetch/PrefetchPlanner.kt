package dev.komrd.core.prefetch

import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubChapter
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.EpubResource
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.isEpub

object PrefetchPlanner {
    /** 画像系ページリーダー向けWindow計算。 */
    fun plan(
        currentBook: BookDetail,
        currentPageNumber: Int,
        nextBooks: List<NextBook>,
    ): List<PrefetchTarget> {
        val targets = mutableListOf<PrefetchTarget>()

        // 現Book: currentPageNumber以降〜末尾。page.numberが一致する位置から、不在なら先頭フォールバック。
        val startIndex =
            currentBook.pages.indexOfFirst { it.number == currentPageNumber }.let { if (it < 0) 0 else it }
        for (i in startIndex until currentBook.pages.size) {
            val page = currentBook.pages[i]
            targets += PrefetchTarget.page(currentBook.id, page.number, currentBook.mediaProfile)
        }
        addNextBooks(nextBooks, targets)
        return targets
    }

    /** 読む順に各Bookの先頭〜末尾。EPUBはページ画像を持たないため対象外。 */
    private fun addNextBooks(
        nextBooks: List<NextBook>,
        targets: MutableList<PrefetchTarget>,
    ) {
        for (nextBook in nextBooks.filterNot { it.mediaProfile.isEpub }) {
            for (pageNumber in 1..nextBook.pagesCount) {
                targets += PrefetchTarget.page(nextBook.bookId, pageNumber, nextBook.mediaProfile)
            }
        }
    }

    fun planEpub(
        currentBookId: String,
        currentManifest: EpubManifest,
        currentChapterIndex: Int,
        nextBooks: List<NextBook> = emptyList(),
    ): List<PrefetchTarget> {
        val targets = mutableListOf<PrefetchTarget>()
        val seen = mutableSetOf<Pair<String, String>>() // (resourcePath, variant)

        // 現Book: 現章以降〜readingOrder末尾。
        val chapters = currentManifest.readingOrder
        val startIndex = currentChapterIndex.coerceIn(0, chapters.size)
        for (i in startIndex until chapters.size) {
            addChapter(currentBookId, chapters[i], targets, seen)
        }
        // 現Bookのresources(補助リソース・章以降に紐づくCSS/画像/フォント)。
        for (resource in currentManifest.resources) {
            addResource(currentBookId, resource, targets, seen)
        }

        addNextBooks(nextBooks, targets)
        return targets
    }

    private fun addChapter(
        bookId: String,
        chapter: EpubChapter,
        targets: MutableList<PrefetchTarget>,
        seen: MutableSet<Pair<String, String>>,
    ) {
        val key = chapter.href to PrefetchStore.VARIANT_FULL
        if (seen.add(key)) {
            targets += PrefetchTarget.epubResource(bookId, chapter.href, PrefetchStore.RESOURCE_KIND_HTML)
        }
    }

    private fun addResource(
        bookId: String,
        resource: EpubResource,
        targets: MutableList<PrefetchTarget>,
        seen: MutableSet<Pair<String, String>>,
    ) {
        val kind = resourceKindFor(resource.type)
        val key = resource.href to PrefetchStore.VARIANT_FULL
        if (seen.add(key)) {
            targets += PrefetchTarget.epubResource(bookId, resource.href, kind)
        }
    }

    /** EPUBリソースのMIMEから[resourceKind]を判定(不明はIMAGE扱いで安全側)。 */
    private fun resourceKindFor(type: String?): String =
        when {
            type == null -> PrefetchStore.RESOURCE_KIND_IMAGE
            type.contains("css", ignoreCase = true) -> PrefetchStore.RESOURCE_KIND_CSS
            type.contains("font", ignoreCase = true) ||
                type.contains("woff", ignoreCase = true) ||
                type.contains("ttf", ignoreCase = true) ||
                type.contains("otf", ignoreCase = true) -> PrefetchStore.RESOURCE_KIND_FONT
            type.startsWith("image/", ignoreCase = true) -> PrefetchStore.RESOURCE_KIND_IMAGE
            type.startsWith("text/html", ignoreCase = true) ||
                type.contains("xhtml", ignoreCase = true) -> PrefetchStore.RESOURCE_KIND_HTML
            else -> PrefetchStore.RESOURCE_KIND_IMAGE
        }
}
