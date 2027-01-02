package dev.komrd.core.data.reader

import dev.komrd.core.data.offline.OfflineBookRecord
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.Server
import dev.komrd.core.model.toBookMediaProfile
import dev.komrd.core.network.KomgaThumbnails
import dev.komrd.core.network.dto.BookPageDto

internal fun OfflineBookRecord.toBookDetail(server: Server): BookDetail =
    BookDetail(
        id = book.id,
        seriesId = book.seriesId,
        serverId = server.id,
        name = book.metadata.title?.takeIf { it.isNotBlank() } ?: book.name,
        pages = pages.map { it.toDomain(server.baseUrl, book.id) },
        readingDirection = seriesReadingDirection.toReadingDirection(),
        mediaProfile = book.media.mediaProfile.toBookMediaProfile(),
        mediaType = book.media.mediaType,
        lastReadPage = book.readProgress?.takeUnless { it.completed }?.page,
    )

internal fun BookPageDto.toDomain(
    baseUrl: String,
    bookId: String,
): BookPage =
    BookPage(
        number = number,
        url = KomgaThumbnails.bookPageUrl(baseUrl, bookId, number),
        width = width,
        height = height,
        sizeBytes = sizeBytes,
    )

/**
 * KomgaのreadingDirection文字列をenumへ。LTR/RTL/VERTICAL/WEBTOONの4値に対応し、
 * 不明・nullはnull（③グローバル既定で解決させる）。
 */
internal fun String?.toReadingDirection(): ReadingDirection? =
    when (this) {
        "LEFT_TO_RIGHT" -> ReadingDirection.LEFT_TO_RIGHT
        "RIGHT_TO_LEFT" -> ReadingDirection.RIGHT_TO_LEFT
        "VERTICAL" -> ReadingDirection.VERTICAL
        "WEBTOON" -> ReadingDirection.WEBTOON
        else -> null
    }
