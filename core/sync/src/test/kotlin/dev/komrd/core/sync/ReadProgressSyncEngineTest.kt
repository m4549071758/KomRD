package dev.komrd.core.sync

import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.offline.NoOpOfflineLibrary
import dev.komrd.core.data.offline.OfflineLibrary
import dev.komrd.core.database.dao.ReadProgressQueueDao
import dev.komrd.core.database.entity.ReadProgressQueueEntity
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.auth.InMemorySessionStore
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

class ReadProgressSyncEngineTest {
    private lateinit var ws: MockWebServer
    private lateinit var dao: FakeQueueDao
    private lateinit var engine: ReadProgressSyncEngine
    private val localPages = mutableListOf<Pair<Int, Boolean>>()
    private val offline =
        object : OfflineLibrary by NoOpOfflineLibrary {
            override suspend fun savePage(
                server: Server,
                bookId: String,
                page: Int,
                completed: Boolean,
            ) {
                localPages += page to completed
            }
        }

    @Before
    fun setUp() {
        ws = MockWebServer()
        ws.start()
        dao = FakeQueueDao()
        engine =
            ReadProgressSyncEngineImpl(
                clientFactory =
                    KomgaClientFactory(
                        sessionStore = InMemorySessionStore(),
                        trustStore = InMemoryServerTrustStore(),
                    ),
                trustStore = InMemoryServerTrustStore(),
                queueDao = dao,
                offlineLibrary = offline,
                clock = { 0L },
            )
    }

    @After
    fun tearDown() {
        ws.close()
    }

    @Test
    fun sync_success_patchesLatestAndClearsQueue() =
        runTest {
            ws.enqueue(MockResponse.Builder().code(200).build())

            val result = engine.sync(server(), "book-1", page = 7, completed = true)

            assertTrue(result is KomgaResult.Success)
            assertNull(dao.find("s1", "", "book-1"))
            assertEquals("送信後も圏外で再開する位置は残す", listOf(7 to true), localPages)
            val recorded = ws.takeRequest()
            assertEquals("PATCH", recorded.method)
            assertEquals("/api/v1/books/book-1/read-progress", recorded.target)
            assertEquals("""{"page":7,"completed":true}""", recorded.body?.utf8())
        }

    @Test
    fun sync_failure_retainsQueueForRetry() =
        runTest {
            ws.enqueue(MockResponse.Builder().code(500).build())

            val result = engine.sync(server(), "book-1", page = 5, completed = false)

            assertTrue(result is KomgaResult.Failure)
            assertTrue((result as KomgaResult.Failure).error is KomgaError.Http)
            // 失敗時はキューへ残留(オフライン/瞬断)。最新ページが集約済みで残る。
            val entry = dao.find("s1", "", "book-1")
            assertEquals(5, entry?.page)
            assertEquals(false, entry?.completed)
        }

    @Test
    fun sync_sameBook_aggregatesToLatestBeforePatch() =
        runTest {
            // 連続settle 5→6→最終7(completed)。各syncがキューを上書きし、PATCHは最新7のみ。
            ws.enqueue(MockResponse.Builder().code(200).build())
            ws.enqueue(MockResponse.Builder().code(500).build()) // 6送信失敗(残留)
            ws.enqueue(MockResponse.Builder().code(200).build()) // 7送信成功

            engine.sync(server(), "book-1", page = 5, completed = false)
            engine.sync(server(), "book-1", page = 6, completed = false)
            val last = engine.sync(server(), "book-1", page = 7, completed = true)

            assertTrue(last is KomgaResult.Success)
            assertNull(dao.find("s1", "", "book-1"))
            // 最後のPATCH本体は最新(7, completed=true)
            ws.takeRequest() // 5
            ws.takeRequest() // 6
            val third = ws.takeRequest()
            assertEquals("""{"page":7,"completed":true}""", third.body?.utf8())
        }

    @Test
    fun flushPending_drainsAllBooksForServer() =
        runTest {
            // オフライン蓄積: 2book分のキューがある状態で復帰→各book最新を1回PATCH
            dao.upsert(ReadProgressQueueEntity("s1", "b1", page = 3, completed = false, updatedAt = 1L))
            dao.upsert(ReadProgressQueueEntity("s1", "b2", page = 9, completed = true, updatedAt = 2L))
            repeat(2) {
                ws.enqueueBook(readDate = null)
                ws.enqueue(MockResponse.Builder().code(200).build())
            }

            engine.flushPending(server())

            assertNull(dao.find("s1", "", "b1"))
            assertNull(dao.find("s1", "", "b2"))
            assertEquals(4, ws.requestCount)
        }

    @Test
    fun flushPending_leavesFailedEntriesForNextRetry() =
        runTest {
            dao.upsert(ReadProgressQueueEntity("s1", "b1", page = 3, completed = false, updatedAt = 1L))
            dao.upsert(ReadProgressQueueEntity("s1", "b2", page = 9, completed = true, updatedAt = 2L))
            ws.enqueueBook(readDate = null)
            ws.enqueue(MockResponse.Builder().code(500).build()) // b1 失敗
            ws.enqueueBook(readDate = null)
            ws.enqueue(MockResponse.Builder().code(200).build()) // b2 成功

            engine.flushPending(server())

            assertEquals(3, dao.find("s1", "", "b1")?.page) // 残留
            assertNull(dao.find("s1", "", "b2"))
        }

    @Test
    fun flush_dropsProgressOlderThanWhatServerRecorded() =
        runTest {
            dao.upsert(ReadProgressQueueEntity("s1", "b1", page = 3, completed = false, updatedAt = 1_000L))
            ws.enqueueBook(readDate = "2024-01-01T00:00:00Z")

            assertNull(engine.flushBook(server(), "b1"))

            assertEquals("PATCHは送らない", 1, ws.requestCount)
        }

    @Test
    fun flush_sendsProgressNewerThanServer() =
        runTest {
            dao.upsert(ReadProgressQueueEntity("s1", "b1", 3, false, updatedAt = 4_000_000_000_000L))
            ws.enqueueBook(readDate = "2024-01-01T00:00:00Z")
            ws.enqueue(MockResponse.Builder().code(204).build())

            assertNull(engine.flushBook(server(), "b1"))

            assertEquals(2, ws.requestCount)
        }

    @Test
    fun flushBook_offline_returnsUnsentPage() =
        runTest {
            dao.upsert(ReadProgressQueueEntity("s1", "b1", page = 3, completed = false, updatedAt = 1L))
            ws.enqueue(MockResponse.Builder().code(503).build())

            assertEquals(PendingPage(3, false), engine.flushBook(server(), "b1"))
        }

    @Test
    fun newerPageQueuedWhileSending_survivesSuccessfulSend() =
        runTest {
            ws.dispatcher =
                object : mockwebserver3.Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                        kotlinx.coroutines.runBlocking {
                            dao.upsert(ReadProgressQueueEntity("s1", "b1", 9, completed = false, updatedAt = 5L))
                        }
                        return MockResponse.Builder().code(200).build()
                    }
                }

            engine.sync(server(), "b1", page = 5, completed = false)

            assertEquals(9, dao.find("s1", "", "b1")?.page)
        }

    private fun MockWebServer.enqueueBook(readDate: String?) {
        val progress = readDate?.let { ""","readProgress":{"page":8,"completed":false,"readDate":"$it"}""" }.orEmpty()
        enqueue(
            MockResponse
                .Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("""{"id":"b","name":"B"$progress}""")
                .build(),
        )
    }

    @Test
    fun progressOfAnotherAccount_isNeitherReturnedNorSent() =
        runTest {
            dao.upsert(ReadProgressQueueEntity("s1", "b1", 9, completed = false, updatedAt = 1L, accountKey = "alice"))
            val bob = server().copy(accountKey = "bob")

            assertEquals(null, engine.flushBook(bob, "b1"))
            engine.flushPending(bob)

            assertEquals(0, ws.requestCount)
            assertEquals(9, dao.find("s1", "alice", "b1")?.page)
        }

    private fun server() =
        Server(
            id = "s1",
            name = "Home",
            baseUrl = ws.url("/").toString(),
            auth = AuthMethod.ApiKey("api-key-1"),
        )

    /** キューをインメモリMap(複合PK)で模倣。upsert=同book上書き(集約)。 */
    private class FakeQueueDao : ReadProgressQueueDao {
        private val map = java.util.concurrent.ConcurrentHashMap<Triple<String, String, String>, QueueEntry>()

        override suspend fun upsert(entity: QueueEntry) {
            map[Triple(entity.serverId, entity.accountKey, entity.bookId)] = entity
        }

        override suspend fun find(
            serverId: String,
            accountKey: String,
            bookId: String,
        ): QueueEntry? = map[Triple(serverId, accountKey, bookId)]

        override suspend fun findByAccount(
            serverId: String,
            accountKey: String,
        ): List<QueueEntry> = map.values.filter { it.serverId == serverId && it.accountKey == accountKey }

        override suspend fun delete(
            serverId: String,
            accountKey: String,
            bookId: String,
            page: Int,
            completed: Boolean,
            updatedAt: Long,
        ) {
            map.remove(
                Triple(serverId, accountKey, bookId),
                QueueEntry(serverId, bookId, page, completed, updatedAt, accountKey),
            )
        }
    }
}

private typealias QueueEntry = ReadProgressQueueEntity
