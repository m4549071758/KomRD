package dev.komrd.core.prefetch

import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.prefetch.NextBookResolver
import dev.komrd.core.datastore.PrefetchSettingsStore
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import dev.komrd.core.prefetch.background.FakePrefetchContextStore
import dev.komrd.core.prefetch.background.FakePrefetchSettingsStore
import dev.komrd.core.prefetch.background.fetchPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingPrefetcherTest {
    private val controller = FakePrefetchController()
    private val contextStore = FakePrefetchContextStore()
    private val count = MutableStateFlow(3)

    /** リードリストごとの続き。nullは取得失敗。 */
    private val nextBooks = mutableMapOf<String?, List<String>?>(null to listOf("b2", "b3", "b4"))

    private val alice = Server("s1", "Home", "https://k", AuthMethod.ApiKey("k"), accountKey = "alice")

    @Test
    fun sameBookOfAnotherServerOrAccount_startsItsOwnSession() =
        runTest {
            read(alice)
            val others = listOf(alice.copy(id = "s2"), alice.copy(accountKey = "bob"))
            others.forEach { read(it) }

            assertEquals(listOf(alice) + others, controller.startCalls.map { it.server })
            val turned = prefetcher().apply { onPageChanged(alice, "b1", 5) }
            assertEquals("別の利用者の先読みへページ送りを伝えない", emptyList<Int>(), controller.pageChanges)
            turned.onPageChanged(others.last(), "b1", 5)
            assertEquals(listOf(5), controller.pageChanges)
        }

    @Test
    fun reopeningSameBook_reusesRunningSession() =
        runTest {
            read(alice)
            read(alice.copy(name = "renamed"))

            assertEquals(1, controller.startCalls.size)
        }

    @Test
    fun changingCount_isAppliedWhileReading_andWhenReopened() =
        runTest {
            val reading = launch { prefetcher().follow(alice, book, readListId = null) { 1 } }
            advanceUntilIdle()
            count.value = 1
            advanceUntilIdle()
            reading.cancel()
            count.value = 0
            read(alice)

            assertEquals(listOf(listOf("b2", "b3", "b4"), listOf("b2"), emptyList()), controller.nextBookUpdates)
            assertEquals(emptyList<String>(), savedNextBooks())
        }

    @Test
    fun endOfReadList_clearsPreviousBooks_butFailureKeepsThem() =
        runTest {
            nextBooks["broken"] = null
            nextBooks["last"] = emptyList()

            read(alice)
            read(alice, readListId = "broken")
            assertEquals("取得失敗では消さない", listOf("b2", "b3", "b4"), savedNextBooks())
            assertEquals(1, controller.nextBookUpdates.size)

            read(alice, readListId = "last")
            assertEquals(emptyList<String>(), savedNextBooks())
            assertEquals(emptyList<String>(), controller.nextBookUpdates.last())
        }

    private suspend fun savedNextBooks() =
        contextStore.prefetchContext
            .first()
            ?.nextBooks
            ?.map { it.bookId }

    /** 読書画面を開いて閉じる。 */
    private fun TestScope.read(
        server: Server,
        readListId: String? = null,
    ) {
        val reading = launch { prefetcher().follow(server, book, readListId) { 1 } }
        advanceUntilIdle()
        reading.cancel()
    }

    private fun prefetcher() =
        ReadingPrefetcher(
            controller = controller,
            settingsStore =
                object : PrefetchSettingsStore by FakePrefetchSettingsStore() {
                    override val nextBooks = count
                },
            contextStore = contextStore,
            nextBookResolver =
                object : NextBookResolver {
                    override suspend fun resolve(
                        server: Server,
                        currentBookId: String,
                        readListId: String?,
                        count: Int,
                    ): KomgaResult<List<NextBook>> {
                        val found = nextBooks[readListId] ?: return KomgaResult.Failure(KomgaError.Network("net"))
                        return KomgaResult.Success(found.take(count).map { NextBook(it, 1) })
                    }
                },
            backgroundFetchPolicy = fetchPolicy(),
        )

    private companion object {
        val book = BookDetail(id = "b1", serverId = "s1", name = "b1", pages = emptyList())
    }
}
