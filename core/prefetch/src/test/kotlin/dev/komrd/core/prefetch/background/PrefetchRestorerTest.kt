package dev.komrd.core.prefetch.background

import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import dev.komrd.core.prefetch.FakePrefetchController
import dev.komrd.core.prefetch.NetworkDecision
import dev.komrd.core.prefetch.NetworkPauseReason
import dev.komrd.core.prefetch.NetworkPolicy
import dev.komrd.core.prefetch.PrefetchContext
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PrefetchRestorer] の単体テスト（M4 / 純JVM）。
 *
 * 依存はすべて interface のため in-memory Fake で差し替え、runTest で restore() を検証する。
 * restore() は「ContextStore→server→loadBook→controller.start」の順で復元し、
 * いずれかの段階で失敗したら何もせず false を返す。
 */
class PrefetchRestorerTest {
    private val server: Server =
        Server(
            id = "s1",
            name = "Home",
            baseUrl = "https://example.com",
            auth = AuthMethod.ApiKey("api-key-1"),
        )

    private fun book(
        id: String,
        seriesId: String? = "series-1",
    ): BookDetail =
        BookDetail(
            id = id,
            seriesId = seriesId,
            serverId = "s1",
            name = id,
            pages = (1..10).map { BookPage(number = it, url = "u$it") },
        )

    @Test
    fun restore_withoutContext_returnsFalse_andDoesNotStart() =
        runTest {
            val ctxStore = FakePrefetchContextStore(initial = null)
            val controller = FakePrefetchController()
            val restorer =
                PrefetchRestorer(
                    ctxStore,
                    FakeServerRepository(mapOf("s1" to server)),
                    FakeReaderRepository(KomgaResult.Success(book("b1"))),
                    controller,
                    FakePrefetchSettingsStore(),
                    fetchPolicy(),
                )

            assertFalse(restorer.restore())
            assertNull(controller.lastStart)
        }

    @Test
    fun restore_whenPrefetchDisabled_doesNotStart() =
        runTest {
            val controller = FakePrefetchController()
            val restorer =
                PrefetchRestorer(
                    FakePrefetchContextStore(PrefetchContext("s1", "b1", 3, emptyList())),
                    FakeServerRepository(mapOf("s1" to server)),
                    FakeReaderRepository(KomgaResult.Success(book("b1"))),
                    controller,
                    FakePrefetchSettingsStore(enabled = false),
                    fetchPolicy(),
                )

            assertFalse(restorer.restore())
            assertNull(controller.lastStart)
        }

    @Test
    fun restore_withoutServer_returnsFalse_andDoesNotStart() =
        runTest {
            val ctxStore = FakePrefetchContextStore(PrefetchContext("s1", "b1", 3, emptyList()))
            val controller = FakePrefetchController()
            val restorer =
                PrefetchRestorer(
                    ctxStore,
                    FakeServerRepository(mapOf()), // server無し
                    FakeReaderRepository(KomgaResult.Success(book("b1"))),
                    controller,
                    FakePrefetchSettingsStore(),
                    fetchPolicy(),
                )

            assertFalse(restorer.restore())
            assertNull(controller.lastStart)
        }

    @Test
    fun restore_loadBookFailure_returnsFalse_andDoesNotStart() =
        runTest {
            val ctxStore = FakePrefetchContextStore(PrefetchContext("s1", "b1", 3, emptyList()))
            val controller = FakePrefetchController()
            val restorer =
                PrefetchRestorer(
                    ctxStore,
                    FakeServerRepository(mapOf("s1" to server)),
                    FakeReaderRepository(KomgaResult.Failure(KomgaError.Network("net"))),
                    controller,
                    FakePrefetchSettingsStore(),
                    fetchPolicy(),
                )

            assertFalse(restorer.restore())
            assertNull(controller.lastStart)
        }

    @Test
    fun restore_success_startsControllerWithRestoredContext() =
        runTest {
            val ctxStore =
                FakePrefetchContextStore(
                    PrefetchContext("s1", "b1", 3, listOf(NextBook("b2", 30), NextBook("b3", 8))),
                )
            val controller = FakePrefetchController()
            val restorer =
                PrefetchRestorer(
                    ctxStore,
                    FakeServerRepository(mapOf("s1" to server)),
                    FakeReaderRepository(KomgaResult.Success(book("b1"))),
                    controller,
                    FakePrefetchSettingsStore(),
                    fetchPolicy(),
                )

            assertTrue(restorer.restore())
            val call = controller.lastStart
            assertEquals("b1", call?.book?.id)
            assertEquals(3, call?.currentPage)
            assertEquals(listOf(NextBook("b2", 30), NextBook("b3", 8)), call?.nextBooks)
        }

    @Test
    fun restore_afterAccountChanged_doesNotContinueForPreviousUser() =
        runTest {
            val controller = FakePrefetchController()
            val context = PrefetchContext("s1", "b1", 3, emptyList(), accountKey = "alice")
            val reader = FakeReaderRepository(KomgaResult.Success(book("b1")))
            val restorer =
                PrefetchRestorer(
                    FakePrefetchContextStore(context),
                    FakeServerRepository(mapOf("s1" to server.copy(accountKey = "bob"))),
                    reader,
                    controller,
                    FakePrefetchSettingsStore(),
                    fetchPolicy(),
                )

            assertFalse(restorer.restore())
            assertEquals(0, reader.loads)
        }

    @Test
    fun restore_onBlockedNetwork_waitsWithoutRequests() =
        runTest {
            val network = MutableStateFlow<NetworkDecision>(NetworkDecision.Pause(NetworkPauseReason.MobileBlocked))
            val controller = FakePrefetchController()
            val reader = FakeReaderRepository(KomgaResult.Success(book("b1")))
            val restorer =
                PrefetchRestorer(
                    FakePrefetchContextStore(PrefetchContext("s1", "b1", 3, emptyList())),
                    FakeServerRepository(mapOf("s1" to server)),
                    reader,
                    controller,
                    FakePrefetchSettingsStore(),
                    fetchPolicy(
                        object : NetworkPolicy {
                            override val decisions = network
                        },
                    ),
                )

            val restored = async { restorer.restore() }
            testScheduler.runCurrent()
            assertEquals(0, reader.loads)

            network.value = NetworkDecision.Run
            assertTrue(restored.await())
            assertEquals(1, reader.loads)
        }
}
