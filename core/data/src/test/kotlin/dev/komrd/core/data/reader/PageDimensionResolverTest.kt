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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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
                val emitted = repository(BrokenStore(failure)).resolve(cachedOnly = false)
                assertTrue("$failure", emitted.isEmpty())
            }
        }

    private suspend fun ReaderRepository.resolve(cachedOnly: Boolean): List<List<BookPage>> {
        val server = Server("s1", "Home", ws.url("/").toString(), AuthMethod.ApiKey("k"))
        val book = BookDetail(id = "b", serverId = "s1", name = "b", pages = (1..100).map { BookPage(it, "u") })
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

    private companion object {
        val unusedStore =
            Proxy.newProxyInstance(
                PrefetchStore::class.java.classLoader,
                arrayOf(PrefetchStore::class.java),
            ) { _, method, _ -> error("unexpected call: ${method.name}") } as PrefetchStore
    }
}
