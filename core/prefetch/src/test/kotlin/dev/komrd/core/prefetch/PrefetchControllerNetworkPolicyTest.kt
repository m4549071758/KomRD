package dev.komrd.core.prefetch

import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.Server
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor

@OptIn(ExperimentalCoroutinesApi::class)
class PrefetchControllerNetworkPolicyTest {
    @Test
    fun offlinePauses_resumesOnRun_completesRemaining() =
        runTest {
            val fetcher = FakePageFetcher().apply { gate = CompletableDeferred() }
            val store = FakePrefetchStore()
            val policy = FakeNetworkPolicy(NetworkDecision.Pause(NetworkPauseReason.Offline))
            val ctrl = controller(this, fetcher, store, policy, parallelism = 1)

            ctrl.start(server(), book("b1", listOf(1, 2, 3)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()
            assertEquals("判定がPauseなら1件も取得しない", 0, fetcher.calls.size)

            fetcher.releaseGate()

            policy.emit(NetworkDecision.Run) // NetworkCallback復帰想定
            advanceUntilIdle()
            ctrl.stop()

            assertEquals("復帰後は残り全件取得", 3, fetcher.calls.size)
        }

    @Test
    fun becomingBlockedWhileIdle_preventsLaterTargetsFromDownloading() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val policy = FakeNetworkPolicy(NetworkDecision.Run)
            val ctrl = controller(this, fetcher, store, policy, parallelism = 2)
            ctrl.start(server(), book("b1", listOf(1, 2, 3)), currentPageNumber = 3, nextBooks = emptyList())
            advanceUntilIdle() // page3を取得し終え、ワーカーは次の対象を待っている
            assertEquals(1, fetcher.calls.size)

            policy.emit(NetworkDecision.Pause(NetworkPauseReason.MobileBlocked))
            advanceUntilIdle()
            ctrl.onPageChanged(1)
            advanceUntilIdle()
            assertEquals("待機中に禁止へ変わったら取得しない", 1, fetcher.calls.size)

            policy.emit(NetworkDecision.Run)
            advanceUntilIdle()
            ctrl.stop()
            assertTrue("復帰後に欠けなく取得する", (1..3).all { store.isCached("s1", "b1", it) })
        }

    @Test
    fun runProceeds_completesAll() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val policy = FakeNetworkPolicy(NetworkDecision.Run)
            val ctrl = controller(this, fetcher, store, policy, parallelism = 1)

            ctrl.start(server(), book("b1", listOf(1, 2, 3)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()
            ctrl.stop()

            assertEquals("Run中は全件取得", 3, fetcher.calls.size)
        }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun controller(
        scope: TestScope,
        fetcher: FakePageFetcher,
        store: FakePrefetchStore,
        policy: NetworkPolicy,
        parallelism: Int,
    ): PrefetchControllerImpl {
        val dispatcher = scope.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        return PrefetchControllerImpl(
            scope = scope,
            pageFetcher = fetcher,
            store = store,
            networkPolicy = policy,
            parallelismFlow = kotlinx.coroutines.flow.flowOf(parallelism),
            backoff = BackoffConfig(baseMillis = 100, maxAttempts = 5),
            dispatcher = dispatcher,
        )
    }

    private fun server(): Server =
        Server(
            id = "s1",
            name = "Home",
            baseUrl = "https://example.com",
            auth = AuthMethod.ApiKey("api-key-1"),
        )

    private fun book(
        id: String,
        pages: List<Int>,
    ): BookDetail =
        BookDetail(
            id = id,
            serverId = "s1",
            name = id,
            pages = pages.map { BookPage(number = it, url = "u$it") },
        )
}
