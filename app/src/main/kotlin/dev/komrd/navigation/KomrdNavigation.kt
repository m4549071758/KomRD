package dev.komrd.navigation

import androidx.navigation.NavHostController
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
