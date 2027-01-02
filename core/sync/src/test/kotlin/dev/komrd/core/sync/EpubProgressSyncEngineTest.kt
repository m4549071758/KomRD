package dev.komrd.core.sync

import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.offline.NoOpOfflineLibrary
import dev.komrd.core.data.offline.OfflineLibrary
import dev.komrd.core.database.dao.EpubProgressQueueDao
import dev.komrd.core.database.entity.EpubProgressQueueEntity
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.auth.InMemorySessionStore
import dev.komrd.core.network.tls.InMemoryServerTrustStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EpubProgressSyncEngineTest {
    private lateinit var ws: MockWebServer
    private lateinit var dao: FakeEpubQueueDao
    private lateinit var engine: EpubProgressSyncEngine
    private val books = FakeEpubRepository()
    private val localPositions = mutableListOf<EpubLocator?>()
    private val offline =
        object : OfflineLibrary by NoOpOfflineLibrary {
            override suspend fun saveLocator(
                server: Server,
                bookId: String,
                locator: EpubLocator?,
            ) {
                localPositions += locator
            }
        }

    @Before
    fun setUp() {
        ws = MockWebServer()
        ws.start()
        dao = FakeEpubQueueDao()
        engine =
            EpubProgressSyncEngineImpl(
                clientFactory =
                    KomgaClientFactory(
                        sessionStore = InMemorySessionStore(),
                        trustStore = InMemoryServerTrustStore(),
                    ),
                trustStore = InMemoryServerTrustStore(),
                queueDao = dao,
                epubRepository = books,
                offlineLibrary = offline,
                clock = { 0L },
            )
    }

    @After
    fun tearDown() {
        ws.close()
    }

    @Test
    fun sync_success_putsProgressionAndClearsQueue() =
        runTest {
            ws.enqueue(MockResponse.Builder().code(204).build())

            val locator = locator("OEBPS/ch1.xhtml", progression = 0.5f, totalProgression = 0.25f, position = 1)
            val result = engine.sync(server(), "book-1", locator, serverPositionUnknown = false)

            assertTrue(result is KomgaResult.Success)
            assertNull(dao.find("s1", "", "book-1"))
            assertEquals("送信後も圏外で再開する位置は残す", listOf(locator), localPositions)
            val recorded = ws.takeRequest()
            assertEquals("PUT", recorded.method)
            assertEquals("/api/v1/books/book-1/progression", recorded.target)
            val body = recorded.body?.utf8().orEmpty()
            assertTrue(body.contains("\"href\":\"OEBPS/ch1.xhtml\""))
            assertTrue(body.contains("\"progression\":0.5"))
            assertTrue(body.contains("\"device\""))
            assertTrue(body.contains("\"modified\""))
        }

    @Test
    fun sync_failure_retainsQueueForRetry() =
        runTest {
            ws.enqueue(MockResponse.Builder().code(500).build())

            val locator = locator("OEBPS/ch1.xhtml", progression = 0f, totalProgression = 0f, position = 0)
            val result = engine.sync(server(), "book-1", locator, serverPositionUnknown = false)

            assertTrue(result is KomgaResult.Failure)
            assertTrue((result as KomgaResult.Failure).error is KomgaError.Http)
            // 失敗時はキューへ残留(オフライン/瞬断)。最新locatorが集約済みで残る。
            val entry = dao.find("s1", "", "book-1")
            assertEquals("book-1", entry?.bookId)
            assertTrue(entry?.locatorJson?.contains("OEBPS/ch1.xhtml") == true)
        }

    @Test
    fun sync_sameBook_aggregatesToLatestBeforePut() =
        runTest {
            // 連続settle: 章頭→スクロール着地。各syncがキューを上書きし、PUTは最新1回。
            ws.enqueue(MockResponse.Builder().code(500).build()) // 1回目失敗(残留)
            ws.enqueue(MockResponse.Builder().code(204).build()) // 2回目成功

            engine.sync(server(), "book-1", locator("ch1.xhtml", 0f, 0f, 0), serverPositionUnknown = false)
            engine.sync(server(), "book-1", locator("ch1.xhtml", 0.75f, 0.375f, 0), serverPositionUnknown = false)

            assertNull(dao.find("s1", "", "book-1"))
            assertEquals(2, ws.requestCount)
            ws.takeRequest() // 1回目(0f・500失敗)
            val second = ws.takeRequest() // 2回目(0.75f・204成功)
            val body = second.body?.utf8().orEmpty()
            assertTrue(body.contains("\"progression\":0.75"))
        }

    @Test
    fun flushPending_drainsAllBooksForServer() =
        runTest {
            dao.upsert(entry("s1", "b1", "ch1.xhtml", 0.5f, 1L))
            dao.upsert(entry("s1", "b2", "ch2.xhtml", 0.1f, 2L))
            ws.enqueue(MockResponse.Builder().code(204).build())
            ws.enqueue(MockResponse.Builder().code(204).build())

            engine.flushPending(server())

            assertNull(dao.find("s1", "", "b1"))
            assertNull(dao.find("s1", "", "b2"))
            assertEquals(2, ws.requestCount)
        }

    @Test
    fun flushPending_leavesFailedEntriesForNextRetry() =
        runTest {
            dao.upsert(entry("s1", "b1", "ch1.xhtml", 0.5f, 1L))
            dao.upsert(entry("s1", "b2", "ch2.xhtml", 0.1f, 2L))
            ws.enqueue(MockResponse.Builder().code(500).build()) // b1 失敗
            ws.enqueue(MockResponse.Builder().code(204).build()) // b2 成功

            engine.flushPending(server())

            assertTrue(dao.find("s1", "", "b1") != null) // 残留
            assertNull(dao.find("s1", "", "b2"))
        }

    @Test
    fun newerLocatorQueuedWhileSending_survivesSuccessfulSend() =
        runTest {
            ws.dispatcher =
                object : mockwebserver3.Dispatcher() {
                    private var sent = 0

                    override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                        if (sent++ > 0) return MockResponse.Builder().code(500).build()
                        // 1件目の応答前に、同じ本の新しい位置がキューへ入る。
                        kotlinx.coroutines.runBlocking { dao.upsert(entry("s1", "b1", "ch2.xhtml", 0.9f, 2L)) }
                        return MockResponse.Builder().code(204).build()
                    }
                }

            engine.sync(server(), "b1", locator("ch1.xhtml", 0.1f, 0.1f, 1), serverPositionUnknown = false)

            assertTrue(dao.find("s1", "", "b1")?.locatorJson?.contains("ch2.xhtml") == true)
        }

    @Test
    fun concurrentSyncsOfSameBook_arriveInOrder_latestLast() =
        runTest {
            repeat(5) {
                ws.enqueue(
                    MockResponse
                        .Builder()
                        .code(204)
                        .headersDelay(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                        .build(),
                )
            }

            (1..5)
                .map { n -> locator("c$n", 0f, 0f, n) }
                .map {
                    async(kotlinx.coroutines.Dispatchers.IO) {
                        engine.sync(server(), "b1", it, serverPositionUnknown = false)
                    }
                }.awaitAll()

            assertNull(dao.find("s1", "", "b1"))
            assertEquals("同時に送らない", 1, maxConcurrentRequests(ws))
        }

    @Test
    fun conflictOrInvalidPosition_isDroppedInsteadOfRetriedForever() =
        runTest {
            for (code in listOf(409, 400)) {
                dao.upsert(entry("s1", "b1", "ch1.xhtml", 0.5f, 1L))
                ws.enqueue(MockResponse.Builder().code(code).build())
                assertNull("HTTP $code", engine.flushBook(server(), "b1"))
            }
        }

    @Test
    fun flush_sendsTimeOfReading_notTimeOfSending() =
        runTest {
            dao.upsert(entry("s1", "b1", "ch1.xhtml", 0.5f, updatedAt = 1_700_000_000_000L))
            ws.enqueue(MockResponse.Builder().code(204).build())

            engine.flushPending(server())

            assertTrue(
                ws
                    .takeRequest()
                    .body!!
                    .utf8()
                    .contains("2023-11-14T22:13:20Z"),
            )
        }

    @Test
    fun flushBook_sendsOnlyThatBook_andReturnsWhatRemains() =
        runTest {
            dao.upsert(entry("s1", "b1", "ch1.xhtml", 0.5f, 1L))
            dao.upsert(entry("s1", "b2", "ch2.xhtml", 0.1f, 2L))
            ws.enqueue(MockResponse.Builder().code(503).build())

            val remaining = engine.flushBook(server(), "b1")

            assertEquals(0.5f, remaining?.progression)
            assertEquals(1, ws.requestCount)
        }

    @Test
    fun exactPosition_isSentAsIs_andOnlyPastLastPositionIsPulledBack() =
        runTest {
            books.positions =
                KomgaResult.Success(
                    listOf(0f, 0.25f, 0.5f, 0.75f).mapIndexed { i, p -> locator("ch1.xhtml", p, p / 2, i + 1) },
                )
            for (read in listOf(0.6f, 1f)) {
                ws.enqueue(MockResponse.Builder().code(204).build())
                engine.sync(server(), "b1", locator("ch1.xhtml", read, read, 0), serverPositionUnknown = false)
            }

            val (between, pastLast) = List(2) { ws.takeRequest().body!!.utf8() }
            assertTrue(between, "\"progression\":0.6" in between && "\"position\":3" in between)
            assertTrue(pastLast, "\"progression\":0.75" in pastLast && "\"position\":4" in pastLast)
        }

    @Test
    fun positionsUnavailable_keepsExactPosition_andSendsItOnceTheyArrive() =
        runTest {
            books.positions = KomgaResult.Failure(KomgaError.Network("timeout"))

            val result =
                engine.sync(server(), "b1", locator("ch1.xhtml", 0.6f, 0.3f, 0), serverPositionUnknown = false)
            assertTrue(result is KomgaResult.Failure)
            assertEquals("章頭で代用して送らない", 0, ws.requestCount)
            assertEquals(0.6f, engine.flushBook(server(), "b1")?.progression)

            books.positions =
                KomgaResult.Success(listOf(locator("ch1.xhtml", 0f, 0f, 1), locator("ch1.xhtml", 0.9f, 0.4f, 2)))
            ws.enqueue(MockResponse.Builder().code(204).build())
            engine.flushPending(server())

            assertTrue("\"progression\":0.6" in ws.takeRequest().body!!.utf8())
            assertNull(dao.find("s1", "", "b1"))
        }

    @Test
    fun unknownServerPosition_waitsUntilConfirmed_andNeverMovesServerBack() =
        runTest {
            suspend fun read(total: Float): KomgaResult<Boolean> {
                val locator = locator("ch1.xhtml", 0.5f, total, 0)
                return engine.sync(server(), "b1", locator, serverPositionUnknown = true)
            }

            books.progression = KomgaResult.Failure(KomgaError.Network("offline"))
            assertTrue(read(0.1f) is KomgaResult.Failure)
            assertEquals("通信できるまで端末に残す", 0.5f, engine.flushBook(server(), "b1")?.progression)

            books.progression = KomgaResult.Success(locator("ch9.xhtml", 0f, 0.8f, 9))
            assertEquals(KomgaResult.Success(false), read(0.2f))
            assertNull("サーバの方が進んでいる", dao.find("s1", "", "b1"))
            assertEquals(0, ws.requestCount)

            ws.enqueue(MockResponse.Builder().code(204).build())
            assertEquals(KomgaResult.Success(true), read(0.9f))
        }

    @Test
    fun positionOfAnotherAccount_isNeitherReturnedNorSent() =
        runTest {
            dao.upsert(entry("s1", "b1", "ch1.xhtml", 0.5f, 1L).copy(accountKey = "alice"))
            val bob = server().copy(accountKey = "bob")

            assertNull(engine.flushBook(bob, "b1"))
            engine.flushPending(bob)

            assertEquals(0, ws.requestCount)
            assertTrue(dao.find("s1", "alice", "b1") != null)
        }

    /** 前の応答を返す前に次の要求が届いていれば、接続が2本以上になる。 */
    private fun maxConcurrentRequests(server: MockWebServer): Int =
        (1..server.requestCount).map { server.takeRequest().connectionIndex }.distinct().size

    private fun server() =
        Server(
            id = "s1",
            name = "Home",
            baseUrl = ws.url("/").toString(),
            auth = AuthMethod.ApiKey("api-key-1"),
        )

    private fun locator(
        href: String,
        progression: Float,
        totalProgression: Float,
        position: Int,
    ) = EpubLocator(
        href = href,
        progression = progression,
        totalProgression = totalProgression,
        position = position,
    )

    private fun locatorJson(
        href: String,
        progression: Float,
    ): String = "{\"href\":\"$href\",\"type\":\"application/xhtml+xml\",\"locations\":{\"progression\":$progression}}"

    private fun entry(
        serverId: String,
        bookId: String,
        href: String,
        progression: Float,
        updatedAt: Long,
    ) = EpubProgressQueueEntity(
        serverId = serverId,
        bookId = bookId,
        locatorJson = locatorJson(href, progression),
        updatedAt = updatedAt,
    )

    /** キューをインメモリMap(複合PK)で模倣。upsert=同book上書き(集約)。 */
    private class FakeEpubQueueDao : EpubProgressQueueDao {
        private val map = java.util.concurrent.ConcurrentHashMap<Triple<String, String, String>, EpubEntry>()

        override suspend fun upsert(entity: EpubEntry) {
            map[Triple(entity.serverId, entity.accountKey, entity.bookId)] = entity
        }

        override suspend fun find(
            serverId: String,
            accountKey: String,
            bookId: String,
        ): EpubEntry? = map[Triple(serverId, accountKey, bookId)]

        override suspend fun findByAccount(
            serverId: String,
            accountKey: String,
        ): List<EpubEntry> = map.values.filter { it.serverId == serverId && it.accountKey == accountKey }

        override suspend fun delete(
            serverId: String,
            accountKey: String,
            bookId: String,
            locatorJson: String,
            updatedAt: Long,
        ) {
            map.values.removeIf {
                it.serverId == serverId &&
                    it.accountKey == accountKey &&
                    it.bookId == bookId &&
                    it.locatorJson == locatorJson &&
                    it.updatedAt == updatedAt
            }
        }
    }
}

private typealias EpubEntry = EpubProgressQueueEntity

private class FakeEpubRepository : dev.komrd.core.data.epub.EpubRepository {
    var positions: KomgaResult<List<EpubLocator>> = KomgaResult.Success(emptyList())
    var progression: KomgaResult<EpubLocator?> = KomgaResult.Success(null)

    override suspend fun loadManifest(
        server: Server,
        bookId: String,
    ) = error("unused")

    override suspend fun loadResource(
        server: Server,
        bookId: String,
        href: String,
    ) = error("unused")

    override suspend fun loadPositions(
        server: Server,
        bookId: String,
    ) = positions

    override suspend fun loadProgression(
        server: Server,
        bookId: String,
    ) = progression
}
