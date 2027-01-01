package dev.komrd.core.data.reader

import dev.komrd.core.cache.PrefetchEntry
import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.cache.ResourceCache
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.InMemoryServerTrustStore
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.buffer
import okio.sink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageDimensionResolverTest {
    private val ws = MockWebServer()

    @Before
    fun setup() {
        ws.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body("image").build()
            }
        ws.start()
    }

    @After
    fun teardown() = ws.close()

    @Test
    fun cachedOnly_neverTouchesNetwork_evenWhenEveryPageIsMissing() =
        runTest {
            val emitted = repository(BrokenStore(IOException("unused"))).resolve(cachedOnly = true)

            assertTrue(emitted.isEmpty())
            assertEquals(0, ws.requestCount)
        }

    @Test
    fun storageFailure_leavesPagesAsTheyAre() =
        runTest {
            for (failure in listOf(IOException("disk full"), android.database.SQLException("constraint"))) {
                val before = ws.requestCount
                val emitted = repository(BrokenStore(failure)).resolve(cachedOnly = false)
                assertTrue("$failure", emitted.isEmpty())
                assertEquals("保存できないのに取得を続けない", 2, ws.requestCount - before)
            }
        }

    @Test
    fun brokenPagesAtStart_doNotStopTheRest() =
        runTest {
            for (broken in listOf(MockResponse.Builder().code(404).build(), image("broken".toByteArray()))) {
                answer { page -> if (page <= 2) broken else image(PNG_1X1) }

                val pages = repository(MemoryStore()).resolve(cachedOnly = false).last()

                assertEquals(listOf(null, null), pages.take(2).map { it.width })
                assertTrue(pages.drop(2).all { it.width == 1 && it.height == 1 })
            }
        }

    @Test
    fun serverFailingEveryPage_isNotAskedForAllPages() =
        runTest {
            answer { MockResponse.Builder().code(503).build() }

            repository(MemoryStore()).resolve(cachedOnly = false)

            assertEquals(20, ws.requestCount)
        }

    @Test
    fun offline_stopsImmediately_andWorksAfterRecovery() =
        runTest {
            val store = MemoryStore()
            assertTrue(repository(store).resolve(cachedOnly = false, baseUrl = "http://127.0.0.1:1/").isEmpty())
            assertEquals("最初の組で止まる", 2, store.lookedUp.size)

            answer { image(PNG_1X1) }
            assertTrue(repository(store).resolve(cachedOnly = false).last().all { it.width == 1 })
        }

    @Test
    fun pageKnowingOnlyWidth_isMeasuredToo() =
        runTest {
            answer { image(PNG_1X1) }
            val page = BookPage(1, "u", width = 9)
            val pages = repository(MemoryStore()).resolve(cachedOnly = false, pages = listOf(page))
            assertEquals(listOf(1 to 1), pages.last().map { it.width to it.height })
        }

    private fun answer(respond: (page: Int) -> MockResponse) {
        ws.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    respond(
                        request.url.pathSegments
                            .last()
                            .toInt(),
                    )
            }
    }

    private fun image(bytes: ByteArray) = MockResponse.Builder().body(okio.Buffer().write(bytes)).build()

    private suspend fun ReaderRepository.resolve(
        cachedOnly: Boolean,
        pages: List<BookPage> = (1..100).map { BookPage(it, "u") },
        baseUrl: String = ws.url("/").toString(),
    ): List<List<BookPage>> {
        val server = Server("s1", "Home", baseUrl, AuthMethod.ApiKey("k"))
        val book = BookDetail(id = "b", serverId = "s1", name = "b", pages = pages)
        return resolveDimensions(server, book, fromIndex = 0, cachedOnly = cachedOnly).toList()
    }

    private fun repository(store: PrefetchStore): ReaderRepository {
        val trustStore = InMemoryServerTrustStore()
        return ReaderRepositoryImpl(
            clientFactory = KomgaClientFactory(trustStore = trustStore),
            trustStore = trustStore,
            dimensionResolver = BitmapFactoryPageDimensionResolver(ResourceCache(store)) { _, _, _ -> },
        )
    }

    /** 何も保存されておらず、保存は[failure]で失敗する。 */
    private class BrokenStore(
        private val failure: Exception,
    ) : PrefetchStore by unusedStore {
        override suspend fun get(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
        ): PrefetchEntry? = null

        override suspend fun put(
            serverId: String,
            bookId: String,
            resourcePath: String,
            resourceKind: String,
            variant: String,
            source: okio.Source,
            etag: String?,
        ): PrefetchEntry = throw failure
    }

    private class MemoryStore : PrefetchStore by unusedStore {
        private val files = java.util.concurrent.ConcurrentHashMap<String, java.io.File>()
        val lookedUp: MutableSet<String> =
            java.util.concurrent.ConcurrentHashMap
                .newKeySet()

        override suspend fun get(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
        ): PrefetchEntry? {
            lookedUp += resourcePath
            return files[resourcePath]?.let { entry(resourcePath, it) }
        }

        override suspend fun put(
            serverId: String,
            bookId: String,
            resourcePath: String,
            resourceKind: String,
            variant: String,
            source: okio.Source,
            etag: String?,
        ): PrefetchEntry {
            val file =
                java.io.File
                    .createTempFile("page", null)
                    .apply { deleteOnExit() }
            file.sink().buffer().use { it.writeAll(source) }
            files[resourcePath] = file
            return entry(resourcePath, file)
        }

        private fun entry(
            path: String,
            file: java.io.File,
        ) = PrefetchEntry("s1", "b", path, "PAGE", "full", file, file.length(), 0L, 0L, etag = null)
    }

    private companion object {
        val PNG_1X1: ByteArray =
            java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
            )

        val unusedStore =
            Proxy.newProxyInstance(
                PrefetchStore::class.java.classLoader,
                arrayOf(PrefetchStore::class.java),
            ) { _, method, _ -> error("unexpected call: ${method.name}") } as PrefetchStore
    }
}
