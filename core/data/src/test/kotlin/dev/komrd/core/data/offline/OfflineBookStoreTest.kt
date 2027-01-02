package dev.komrd.core.data.offline

import androidx.room.Room
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.PrefetchStoreImpl
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.epub.EpubRepositoryImpl
import dev.komrd.core.data.prefetch.PrefetchCacheRepositoryImpl
import dev.komrd.core.data.reader.BookOverviewRepositoryImpl
import dev.komrd.core.data.reader.ReaderRepositoryImpl
import dev.komrd.core.database.KomrdDatabase
import dev.komrd.core.database.entity.ServerEntity
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.ReadStatus
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.InMemoryServerTrustStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 一度つながったときに残した情報だけで、サーバ無しでも本を開けること。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfflineBookStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val ws = MockWebServer()
    private val responses = mutableMapOf<String, String>()
    private var status = 200
    private var now = 1_000L

    private lateinit var db: KomrdDatabase
    private lateinit var cache: PrefetchStore
    private lateinit var offline: OfflineBookStore
    private lateinit var server: Server
    private val trust = InMemoryServerTrustStore()
    private val clients = KomgaClientFactory(trustStore = trust)

    @Before
    fun setUp() =
        runTest {
            ws.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val body = responses[request.url.encodedPath.removePrefix("/api/v1/")]
                        val code = if (status == 200 && body == null) 404 else status
                        val headers = Headers.headersOf("Content-Type", "application/json")
                        return MockResponse(code = code, headers = headers, body = body.orEmpty())
                    }
                }
            ws.start()
            server = Server("s1", "Home", ws.url("/").toString(), AuthMethod.ApiKey("k"))
            db =
                Room
                    .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), KomrdDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            db.serversDao().upsert(ServerEntity("s1", "Home", "u", "API_KEY", null, byteArrayOf(1), byteArrayOf(1), 0L))
            cache = PrefetchStoreImpl(db.prefetchIndexDao(), folder.root) { now++ }
            offline = OfflineBookStore(cache)
        }

    @After
    fun tearDown() {
        ws.close()
        db.close()
    }

    private val reader get() = ReaderRepositoryImpl(clients, trust, offlineBooks = offline)
    private val epub get() = EpubRepositoryImpl(clients, trust, offline)

    @Test
    fun openedBook_reopensWithoutServer_atTheLastReadPage() =
        runTest {
            serveVolume(1, progress = """{"page": 2, "completed": false}""")
            val online = reader.loadBook(server, "v1")
            ws.close()

            assertEquals("サーバ有りと同じ内容で開く", online, reader.loadBook(server, "v1"))
            assertEquals(ReadingDirection.RIGHT_TO_LEFT, loaded("v1").readingDirection)

            offline.savePage(server, "v1", page = 3, completed = false)
            assertEquals("端末で読み進めた位置から再開する", 3, loaded("v1").lastReadPage)
            offline.savePage(server, "v1", page = 4, completed = true)
            assertNull("読み終えた本は先頭から", loaded("v1").lastReadPage)

            val overview = BookOverviewRepositoryImpl(clients, trust, offline).loadOverview(server, "v1")
            assertEquals(ReadStatus.READ, (overview as KomgaResult.Success).value.readStatus)
            assertEquals("Series", overview.value.seriesName)
        }

    @Test
    fun progressFetchedLater_winsOverOlderLocalPosition() =
        runTest {
            serveVolume(1, progress = null)
            offline.savePage(server, "v1", page = 2, completed = false)
            serveVolume(1, progress = """{"page": 4, "completed": false}""")
            reader.loadBook(server, "v1")
            ws.close()

            assertEquals(4, loaded("v1").lastReadPage)
        }

    @Test
    fun savedBook_isUsedOnlyWhenServerIsUnreachable() =
        runTest {
            serveVolume(1)
            reader.loadBook(server, "v1")

            status = 401
            val denied = reader.loadBook(server, "v1") as KomgaResult.Failure
            assertTrue(denied.error is KomgaError.Unauthorized)
            status = 404
            assertTrue("消された本は開かない", reader.loadBook(server, "v1") is KomgaResult.Failure)
            status = 503
            assertEquals("v1", loaded("v1").id)
            val unknown = reader.loadBook(server, "other") as KomgaResult.Failure
            assertEquals(503, (unknown.error as KomgaError.Http).statusCode)
        }

    @Test
    fun anotherAccount_doesNotSeeSavedBooks() =
        runTest {
            serveVolume(1)
            reader.loadBook(server, "v1")
            savePages("v1", 1)
            ws.close()
            val other = server.copy(accountKey = "other")

            assertTrue(reader.loadBook(other, "v1") is KomgaResult.Failure)
            assertTrue(offline.listBooks(other).isEmpty())
            assertEquals(1, offline.listBooks(server).size)
        }

    @Test
    fun brokenFile_isTreatedAsNotSaved() =
        runTest {
            serveVolume(1)
            reader.loadBook(server, "v1")
            cache.listByKind("s1", PrefetchStore.RESOURCE_KIND_INFO).forEach { it.file.writeText("{broken") }
            ws.close()

            assertTrue(reader.loadBook(server, "v1") is KomgaResult.Failure)
        }

    @Test
    fun listBooks_ordersVolumesAndCountsSavedPages() =
        runTest {
            for (volume in listOf(3, 1, 2, 4)) {
                serveVolume(volume)
                reader.loadBook(server, "v$volume")
            }
            savePages("v2", 1, 2, 3, 4)
            savePages("v1", 3, 4)
            savePages("v3", 1)

            val books = offline.listBooks(server)

            assertEquals("ページの無い4巻は出さない", listOf("v1", "v2", "v3"), books.map { it.book.id })
            assertEquals(listOf(2, 4, 1), books.map { it.savedCount })
            assertEquals(listOf(false, true, false), books.map { it.isComplete })
            val summaries = PrefetchCacheRepositoryImpl(cache).summaries().first()
            assertEquals("設定の一覧にはページだけを数える", 7, summaries.sumOf { it.entryCount })
        }

    @Test
    fun setSeriesRead_updatesOnlyThatSeries() =
        runTest {
            serveVolume(1, progress = """{"page": 2, "completed": false}""")
            responses["books/other"] = """{"id": "other", "name": "O", "media": {"pagesCount": 4}}"""
            responses["books/other/pages"] = PAGES
            for (id in listOf("v1", "other")) {
                reader.loadBook(server, id)
                savePages(id, 1)
            }

            offline.setSeriesRead(server, "series", read = true)
            val read = offline.listBooks(server).associate { it.book.id to it.book.isRead }
            assertEquals(mapOf("v1" to true, "other" to false), read)

            offline.setSeriesRead(server, "series", read = false)
            val unread = offline.listBooks(server).first { it.book.id == "v1" }.book
            assertEquals(false, unread.isRead)
            assertNull(unread.lastReadPage)
        }

    @Test
    fun epub_reopensWithoutServer_andKnowsWhetherAllFilesAreSaved() =
        runTest {
            val media = """{"pagesCount": 10, "mediaProfile": "EPUB"}"""
            responses["books/e1"] = """{"id": "e1", "name": "E", "media": $media}"""
            responses["books/e1/manifest/epub"] = MANIFEST
            reader.loadBook(server, "e1")
            val online = epub.loadManifest(server, "e1")
            val locator = EpubLocator("ch1.xhtml", progression = 0.5f, totalProgression = 0.4f, position = null)
            offline.saveLocator(server, "e1", locator)
            ws.close()

            assertEquals(online, epub.loadManifest(server, "e1"))
            assertEquals(locator, offline.findLocator(server, "e1"))
            save("e1", "ch1.xhtml", PrefetchStore.RESOURCE_KIND_HTML)
            val partial = offline.listBooks(server).single()
            assertEquals(false, partial.isComplete)
            assertEquals(0.4f, partial.book.progress)
            save("e1", "style.css", PrefetchStore.RESOURCE_KIND_CSS)
            assertEquals(true, offline.listBooks(server).single().isComplete)

            offline.saveLocator(server, "e1", null)
            assertNull(offline.findLocator(server, "e1"))
        }

    private suspend fun loaded(bookId: String) = (reader.loadBook(server, bookId) as KomgaResult.Success).value

    private fun serveVolume(
        volume: Int,
        progress: String? = null,
    ) {
        responses["series/series"] =
            """{"id": "series", "name": "Series", "metadata": {"readingDirection": "RIGHT_TO_LEFT"}}"""
        responses["books/v$volume"] =
            """
            {"id": "v$volume", "seriesId": "series", "name": "V$volume", "metadata": {"numberSort": $volume},
             "media": {"pagesCount": 4, "mediaProfile": "DIVINA"}, "readProgress": $progress}
            """.trimIndent()
        responses["books/v$volume/pages"] = PAGES
    }

    private suspend fun savePages(
        bookId: String,
        vararg pages: Int,
    ) = pages.forEach { save(bookId, it.toString(), PrefetchStore.RESOURCE_KIND_PAGE) }

    private suspend fun save(
        bookId: String,
        path: String,
        kind: String,
    ) {
        cache.put("s1", bookId, path, kind, PrefetchStore.VARIANT_FULL, Buffer().writeUtf8("x"), etag = null)
    }

    private companion object {
        const val PAGES = """[{"number": 1}, {"number": 2}, {"number": 3}, {"number": 4}]"""
        const val MANIFEST =
            """{"readingOrder": [{"href": "ch1.xhtml"}], "resources": [{"href": "style.css", "type": "text/css"}]}"""
    }
}
