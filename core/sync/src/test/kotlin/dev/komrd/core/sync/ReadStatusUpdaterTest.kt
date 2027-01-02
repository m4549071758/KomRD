package dev.komrd.core.sync

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.offline.NoOpOfflineLibrary
import dev.komrd.core.data.offline.OfflineLibrary
import dev.komrd.core.database.dao.EpubProgressQueueDao
import dev.komrd.core.database.dao.ReadProgressQueueDao
import dev.komrd.core.database.entity.EpubProgressQueueEntity
import dev.komrd.core.database.entity.ReadProgressQueueEntity
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.InMemoryServerTrustStore
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReadStatusUpdaterTest {
    private val ws = MockWebServer()
    private val flushed = mutableListOf<String>()
    private val local = mutableListOf<String>()
    private val pages = PageQueue()
    private val chapters = ChapterQueue()

    private val pageProgress =
        object : ReadProgressSyncEngine {
            override suspend fun sync(
                server: Server,
                bookId: String,
                page: Int,
                completed: Boolean,
            ) = error("unused")

            override suspend fun flushBook(
                server: Server,
                bookId: String,
            ): PendingPage? = null.also { flushed += "page:$bookId" }

            override suspend fun flushPending(server: Server) {
                flushed += "page:all"
            }
        }

    private val epubProgress =
        object : EpubProgressSyncEngine {
            override suspend fun sync(
                server: Server,
                bookId: String,
                locator: EpubLocator,
                serverPositionUnknown: Boolean,
            ) = error("unused")

            override suspend fun flushBook(
                server: Server,
                bookId: String,
            ): EpubLocator? = null.also { flushed += "epub:$bookId" }

            override suspend fun flushPending(server: Server) {
                flushed += "epub:all"
            }
        }

    private val offline =
        object : OfflineLibrary by NoOpOfflineLibrary {
            override suspend fun setBookRead(
                server: Server,
                bookId: String,
                read: Boolean,
            ) {
                local += "$bookId=$read"
            }

            override suspend fun setSeriesRead(
                server: Server,
                seriesId: String,
                read: Boolean,
            ) {
                local += "$seriesId=$read"
            }
        }

    private val updater: ReadStatusUpdater =
        InMemoryServerTrustStore().let { trust ->
            ReadStatusUpdaterImpl(
                clientFactory = KomgaClientFactory(trustStore = trust),
                trustStore = trust,
                pageProgress = pageProgress,
                epubProgress = epubProgress,
                pageQueue = pages,
                epubQueue = chapters,
                offlineLibrary = offline,
            )
        }

    private val server get() = Server("s1", "Home", ws.url("/").toString(), AuthMethod.ApiKey("k"))

    @Before
    fun setUp() = ws.start()

    @After
    fun tearDown() = ws.close()

    @Test
    fun setBookRead_sendsRequest_andDropsProgressThatWouldOverwriteIt() =
        runTest {
            repeat(2) { ws.enqueue(MockResponse(code = 204)) }
            pages.row = ReadProgressQueueEntity("s1", "b1", page = 5, completed = false, updatedAt = 1L)
            chapters.row = EpubProgressQueueEntity("s1", "b1", "{}", updatedAt = 1L)

            assertTrue(updater.setBookRead(server, "b1", read = true) is KomgaResult.Success)
            assertTrue(updater.setBookRead(server, "b1", read = false) is KomgaResult.Success)

            val (read, unread) = List(2) { ws.takeRequest() }
            assertEquals("PATCH /api/v1/books/b1/read-progress", "${read.method} ${read.target}")
            assertEquals("""{"completed":true}""", read.body?.utf8())
            assertEquals("DELETE /api/v1/books/b1/read-progress", "${unread.method} ${unread.target}")
            assertEquals(listOf("page:b1", "epub:b1"), flushed.take(2))
            assertNull(pages.row)
            assertNull(chapters.row)
            assertEquals(listOf("b1=true", "b1=false"), local)
        }

    @Test
    fun setSeriesRead_sendsPendingProgressFirst() =
        runTest {
            repeat(2) { ws.enqueue(MockResponse(code = 204)) }

            updater.setSeriesRead(server, "x", read = true)
            updater.setSeriesRead(server, "x", read = false)

            val (read, unread) = List(2) { ws.takeRequest() }
            assertEquals("POST /api/v1/series/x/read-progress", "${read.method} ${read.target}")
            assertEquals("DELETE /api/v1/series/x/read-progress", "${unread.method} ${unread.target}")
            assertEquals(listOf("page:all", "epub:all"), flushed.take(2))
            assertEquals(listOf("x=true", "x=false"), local)
        }

    @Test
    fun failure_keepsUnsentProgressAndLocalPosition() =
        runTest {
            ws.enqueue(MockResponse(code = 500))
            pages.row = ReadProgressQueueEntity("s1", "b1", page = 5, completed = false, updatedAt = 1L)

            assertTrue(updater.setBookRead(server, "b1", read = true) is KomgaResult.Failure)

            assertEquals(5, pages.row?.page)
            assertTrue(local.isEmpty())
        }

    private class PageQueue : ReadProgressQueueDao {
        var row: ReadProgressQueueEntity? = null

        override suspend fun upsert(entity: ReadProgressQueueEntity) = error("unused")

        override suspend fun find(
            serverId: String,
            accountKey: String,
            bookId: String,
        ) = row

        override suspend fun findByAccount(
            serverId: String,
            accountKey: String,
        ) = error("unused")

        override suspend fun delete(
            serverId: String,
            accountKey: String,
            bookId: String,
            page: Int,
            completed: Boolean,
            updatedAt: Long,
        ) {
            row = null
        }
    }

    private class ChapterQueue : EpubProgressQueueDao {
        var row: EpubProgressQueueEntity? = null

        override suspend fun upsert(entity: EpubProgressQueueEntity) = error("unused")

        override suspend fun find(
            serverId: String,
            accountKey: String,
            bookId: String,
        ) = row

        override suspend fun findByAccount(
            serverId: String,
            accountKey: String,
        ) = error("unused")

        override suspend fun delete(
            serverId: String,
            accountKey: String,
            bookId: String,
            locatorJson: String,
            updatedAt: Long,
        ) {
            row = null
        }
    }
}
