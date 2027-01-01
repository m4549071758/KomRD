package dev.komrd.core.prefetch

import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.epubResourceKindOf
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.isEpub

/** `nextManifests`は続きの巻のうちEPUBのもの。まだ取得できていない巻は対象に入れない。 */
object PrefetchPlanner {
    /** 画像系ページリーダー向けWindow計算。 */
    fun plan(
        currentBook: BookDetail,
        currentPageNumber: Int,
        nextBooks: List<NextBook>,
        nextManifests: Map<String, EpubManifest> = emptyMap(),
    ): List<PrefetchTarget> {
        val targets = mutableListOf<PrefetchTarget>()

        // 現Book: currentPageNumber以降〜末尾。page.numberが一致する位置から、不在なら先頭フォールバック。
        val startIndex =
            currentBook.pages.indexOfFirst { it.number == currentPageNumber }.let { if (it < 0) 0 else it }
        for (i in startIndex until currentBook.pages.size) {
            val page = currentBook.pages[i]
            targets += PrefetchTarget.page(currentBook.id, page.number, currentBook.mediaProfile)
        }
        addNextBooks(nextBooks, nextManifests, targets)
        return targets
    }

    /** 読む順に各Bookの先頭〜末尾。 */
    private fun addNextBooks(
        nextBooks: List<NextBook>,
        nextManifests: Map<String, EpubManifest>,
        targets: MutableList<PrefetchTarget>,
    ) {
        for (nextBook in nextBooks) {
            if (nextBook.mediaProfile.isEpub) {
                nextManifests[nextBook.bookId]?.let { addEpub(nextBook.bookId, it, fromChapter = 0, targets) }
            } else {
                for (pageNumber in 1..nextBook.pagesCount) {
                    targets += PrefetchTarget.page(nextBook.bookId, pageNumber, nextBook.mediaProfile)
                }
            }
        }
    }

    fun planEpub(
        currentBookId: String,
        currentManifest: EpubManifest,
        currentChapterIndex: Int,
        nextBooks: List<NextBook> = emptyList(),
        nextManifests: Map<String, EpubManifest> = emptyMap(),
    ): List<PrefetchTarget> {
        val targets = mutableListOf<PrefetchTarget>()
        addEpub(currentBookId, currentManifest, currentChapterIndex, targets)
        addNextBooks(nextBooks, nextManifests, targets)
        return targets
    }

    /** [fromChapter]以降の章と、本全体の補助リソース(CSS/画像/フォント)。 */
    private fun addEpub(
        bookId: String,
        manifest: EpubManifest,
        fromChapter: Int,
        targets: MutableList<PrefetchTarget>,
    ) {
        val seen = mutableSetOf<String>()
        for (chapter in manifest.readingOrder.drop(fromChapter.coerceAtLeast(0))) {
            if (seen.add(chapter.href)) {
                targets += PrefetchTarget.epubResource(bookId, chapter.href, PrefetchStore.RESOURCE_KIND_HTML)
            }
        }
        for (resource in manifest.resources) {
            if (seen.add(resource.href)) {
                targets += PrefetchTarget.epubResource(bookId, resource.href, epubResourceKindOf(resource.type))
            }
        }
    }
}
