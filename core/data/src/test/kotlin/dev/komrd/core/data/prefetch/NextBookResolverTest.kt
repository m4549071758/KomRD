package dev.komrd.core.data.prefetch

import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.InMemoryServerTrustStore
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NextBookResolverTest {
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.close()
    }

    @Test
    fun resolve_series_nextBookExists_returnsNextByNumberSort() =
        runTest {
            server.enqueueJson(bookJson("book-2", pagesCount = 5))

            val result = resolver().resolve(server(), "book-1", readListId = null, count = 1)

            assertTrue(result is KomgaResult.Success)
            val next = (result as KomgaResult.Success).value.singleOrNull()
            assertEquals("book-2", next?.bookId)
            assertEquals(5, next?.pagesCount)
            assertEquals("/api/v1/books/book-1/next", server.takeRequest().url.encodedPath)
        }

    @Test
    fun resolve_multipleBooks_returnsFollowingBooksInOrder_upToAvailable() =
        runTest {
            listOf("book-2", "book-3", "book-4").forEach { server.enqueueJson(bookJson(it, pagesCount = 9)) }
            server.enqueueNotFound()

            val two = resolver().resolve(server(), "book-1", readListId = null, count = 2) as KomgaResult.Success
            val rest = resolver().resolve(server(), "book-3", readListId = null, count = 3) as KomgaResult.Success

            assertEquals(listOf("book-2", "book-3"), two.value.map { it.bookId })
            assertEquals(listOf("book-4"), rest.value.map { it.bookId })
        }

    @Test
    fun resolve_series_currentIsLast_returnsNull() =
        runTest {
            server.enqueueNotFound()

            val result = resolver().resolve(server(), "book-2", readListId = null, count = 1)

            assertTrue(result is KomgaResult.Success)
            assertTrue((result as KomgaResult.Success).value.isEmpty())
        }

    @Test
    fun resolve_series_currentNotInList_returnsNull() =
        runTest {
            server.enqueueNotFound()

            val result = resolver().resolve(server(), "book-9", readListId = null, count = 1)

            assertTrue(result is KomgaResult.Success)
            assertTrue((result as KomgaResult.Success).value.isEmpty())
        }

    @Test
    fun resolve_series_pagesCountMissing_fallsBackToGetBook() =
        runTest {
            server.enqueueJson(bookJson("book-2", pagesCount = null))
            server.enqueueJson("""{"id":"book-2","name":"Book Two","media":{"pagesCount":4}}""")

            val result = resolver().resolve(server(), "book-1", readListId = null, count = 1)

            assertTrue(result is KomgaResult.Success)
            val next = (result as KomgaResult.Success).value.singleOrNull()
            assertEquals("book-2", next?.bookId)
            assertEquals(4, next?.pagesCount)
            val requests = listOf(server.takeRequest(), server.takeRequest())
            assertEquals("/api/v1/books/book-2", requests[1].url.encodedPath)
        }

    @Test
    fun resolve_readList_nextBookExists_returnsNextInReadListOrder() =
        runTest {
            server.enqueueJson(bookJson("book-b", pagesCount = 6))

            val result = resolver().resolve(server(), "book-a", readListId = "rl-1", count = 1)

            assertTrue(result is KomgaResult.Success)
            val next = (result as KomgaResult.Success).value.singleOrNull()
            assertEquals("book-b", next?.bookId)
            assertEquals(6, next?.pagesCount)
            assertEquals("/api/v1/readlists/rl-1/books/book-a/next", server.takeRequest().url.encodedPath)
        }

    @Test
    fun resolve_readList_currentIsLast_returnsNull() =
        runTest {
            server.enqueueNotFound()

            val result = resolver().resolve(server(), "book-a", readListId = "rl-1", count = 1)

            assertTrue(result is KomgaResult.Success)
            assertTrue((result as KomgaResult.Success).value.isEmpty())
        }

    @Test
    fun resolve_series_unauthorized_returnsFailure() =
        runTest {
            server.enqueue(MockResponse.Builder().code(401).build())

            val result = resolver().resolve(server(), "book-1", readListId = null, count = 1)

            assertTrue(result is KomgaResult.Failure)
            assertTrue((result as KomgaResult.Failure).error is KomgaError.Unauthorized)
        }

    @Test
    fun epubWithoutPageCount_isKept_withoutExtraRequest() =
        runTest {
            for (pagesCount in listOf("null", "0", "12")) {
                server.enqueueJson("""{"id":"e","name":"e","media":{"pagesCount":$pagesCount,"mediaProfile":"EPUB"}}""")
                val result = resolver().resolve(server(), "book-1", readListId = null, count = 1)
                assertEquals(pagesCount, listOf("e"), (result as KomgaResult.Success).value.map { it.bookId })
            }
            assertEquals("本の情報を取り直さない", 3, server.requestCount)
        }

    @Test
    fun pdfWithoutPageCount_isLookedUpAgain_thenSkipped() =
        runTest {
            val pdf = """{"id":"p","name":"p","media":{"pagesCount":null,"mediaProfile":"PDF"}}"""
            repeat(2) { server.enqueueJson(pdf) }

            val result = resolver().resolve(server(), "book-1", readListId = null, count = 1)

            assertEquals(emptyList<String>(), (result as KomgaResult.Success).value.map { it.bookId })
            assertEquals(2, server.requestCount)
        }

    private fun resolver(): NextBookResolver =
        NextBookResolverImpl(
            clientFactory = KomgaClientFactory(trustStore = InMemoryServerTrustStore()),
            trustStore = InMemoryServerTrustStore(),
        )

    private fun server(): Server =
        Server(
            id = "s1",
            name = "Home",
            baseUrl = server.url("/").toString(),
            auth = AuthMethod.ApiKey("api-key-1"),
        )

    private fun MockWebServer.enqueueJson(body: String) {
        enqueue(
            MockResponse
                .Builder()
                .code(200)
                .headers(Headers.headersOf("Content-Type", "application/json"))
                .body(body)
                .build(),
        )
    }

    private fun MockWebServer.enqueueNotFound() = enqueue(MockResponse.Builder().code(404).build())

    private fun bookJson(
        id: String,
        pagesCount: Int?,
    ): String =
        if (pagesCount != null) {
            """{"id":"$id","name":"$id","metadata":{"number":"1"},"media":{"pagesCount":$pagesCount}}"""
        } else {
            """{"id":"$id","name":"$id","metadata":{"number":"1"}}"""
        }
}
