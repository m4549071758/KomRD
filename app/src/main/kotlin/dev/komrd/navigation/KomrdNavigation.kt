package dev.komrd.navigation

import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import dev.komrd.core.model.Book
import dev.komrd.core.model.Collection
import dev.komrd.core.model.ReadListSummary
import dev.komrd.core.model.Series

internal fun NavHostController.openSeries(series: Series) {
    navigate(SeriesDetailDestination(serverId = series.serverId, seriesId = series.id, seriesName = series.name))
}

internal fun NavHostController.openCollection(collection: Collection) {
    navigate(
        CollectionDetailDestination(
            serverId = collection.serverId,
            collectionId = collection.id,
            collectionName = collection.name,
        ),
    )
}

internal fun NavHostController.openReadList(readList: ReadListSummary) {
    navigate(
        ReadListDetailDestination(
            serverId = readList.serverId,
            readListId = readList.id,
            readListName = readList.name,
        ),
    )
}

internal fun NavHostController.openBook(
    serverId: String,
    bookId: String,
) {
    navigate(BookDetailDestination(serverId = serverId, bookId = bookId))
}

/** 読んでいた位置から直接開く。 */
internal fun NavHostController.continueReading(book: Book) {
    navigate(
        if (book.isEpub) {
            EpubReaderDestination(serverId = book.serverId, bookId = book.id)
        } else {
            ReaderDestination(serverId = book.serverId, bookId = book.id)
        },
    )
}

/** 下部タブの画面へ切り替える。それまでのタブの状態は残す。 */
internal fun NavHostController.switchTab(
    route: KomrdRoute,
    restore: Boolean = true,
) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = restore
    }
}
