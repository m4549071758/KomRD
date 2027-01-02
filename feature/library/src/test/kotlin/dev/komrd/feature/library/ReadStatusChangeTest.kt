package dev.komrd.feature.library

import coil3.ImageLoader
import dev.komrd.core.common.error.CertificateInfo
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.library.ImageLoaderProvider
import dev.komrd.core.data.library.LibraryRepository
import dev.komrd.core.data.reader.BookOverviewRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookOverview
import dev.komrd.core.model.ReadStatus
import dev.komrd.core.model.ReadStatusFilter
import dev.komrd.core.model.Server
import dev.komrd.core.sync.ReadStatusUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.cert.X509Certificate

/** 詳細画面とシリーズ画面からの既読・未読の切り替え。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadStatusChangeTest {
    private val dispatcher = StandardTestDispatcher()
    private val updater = FakeUpdater()
    private var overview = BookOverview("b1", "s1", "B", null, 10, null, "")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun bookDetail_changesStatusOnlyWhenServerAccepts() =
        runTest(dispatcher) {
            val viewModel = bookDetail()
            advanceUntilIdle()

            updater.result = KomgaResult.Failure(KomgaError.Network("offline"))
            viewModel.setRead(true)
            assertTrue(viewModel.success().updating)
            viewModel.setRead(true)
            advanceUntilIdle()
            assertEquals("連打しても1回だけ送る", listOf("b1=true"), updater.calls)
            assertEquals(ReadStatus.UNREAD, viewModel.success().overview.readStatus)
            assertTrue(viewModel.success().updateFailed)
            assertFalse(viewModel.success().updating)

            updater.result = KomgaResult.Success(Unit)
            viewModel.setRead(true)
            advanceUntilIdle()
            assertEquals(ReadStatus.READ, viewModel.success().overview.readStatus)
            assertFalse(viewModel.success().updateFailed)
        }

    @Test
    fun bookDetail_reflectsProgressAfterReading() =
        runTest(dispatcher) {
            val viewModel = bookDetail()
            advanceUntilIdle()

            overview = overview.copy(readStatus = ReadStatus.IN_PROGRESS)
            viewModel.refresh()
            advanceUntilIdle()

            assertEquals(ReadStatus.IN_PROGRESS, viewModel.success().overview.readStatus)
        }

    @Test
    fun series_changesAfterConfirmation_andKeepsDialogOnFailure() =
        runTest(dispatcher) {
            val viewModel = SeriesDetailViewModel(Servers, NoBooks, updater, NoImages)
            var changed = 0
            val collecting = launch { viewModel.readChanged.collect { changed++ } }
            viewModel.bind("s1", "x")
            advanceUntilIdle()

            viewModel.requestReadChange(read = false)
            viewModel.cancelReadChange()
            viewModel.confirmReadChange()
            advanceUntilIdle()
            assertTrue("取り消したら送らない", updater.calls.isEmpty())

            updater.result = KomgaResult.Failure(KomgaError.Network("offline"))
            viewModel.requestReadChange(read = true)
            viewModel.confirmReadChange()
            advanceUntilIdle()
            assertEquals(SeriesReadChange(read = true, failed = true), viewModel.readChange.value)
            assertEquals(0, changed)

            updater.result = KomgaResult.Success(Unit)
            viewModel.confirmReadChange()
            advanceUntilIdle()
            assertNull(viewModel.readChange.value)
            assertEquals(1, changed)
            assertEquals(listOf("x=true", "x=true"), updater.calls)
            collecting.cancel()
        }

    private fun bookDetail(): BookDetailViewModel {
        val books =
            object : BookOverviewRepository {
                override suspend fun loadOverview(
                    server: Server,
                    bookId: String,
                ) = KomgaResult.Success(overview)
            }
        return BookDetailViewModel(Servers, books, updater, NoImages).apply { bind("s1", "b1") }
    }

    private fun BookDetailViewModel.success() = state.value as BookDetailUiState.Success

    private class FakeUpdater : ReadStatusUpdater {
        var result: KomgaResult<Unit> = KomgaResult.Success(Unit)
        val calls = mutableListOf<String>()

        override suspend fun setBookRead(
            server: Server,
            bookId: String,
            read: Boolean,
        ) = result.also { calls += "$bookId=$read" }

        override suspend fun setSeriesRead(
            server: Server,
            seriesId: String,
            read: Boolean,
        ) = result.also { calls += "$seriesId=$read" }
    }

    private object NoImages : ImageLoaderProvider {
        override fun forServer(server: Server): ImageLoader = error("unused")
    }

    private object NoBooks : LibraryRepository {
        override suspend fun libraries(server: Server) = error("unused")

        override fun seriesPager(
            server: Server,
            libraryId: String,
            sort: List<String>,
            readStatusFilter: ReadStatusFilter,
        ) = error("unused")

        override fun booksPager(
            server: Server,
            seriesId: String,
            sort: List<String>,
        ) = error("unused")

        override fun readStatusBooksPager(
            server: Server,
            readStatus: String,
            sort: List<String>,
        ) = error("unused")

        override fun nextUpPager(server: Server) = error("unused")
    }

    private object Servers : ServerRepository {
        private val server = Server("s1", "Home", "https://k.example", AuthMethod.ApiKey("k"))
        override val servers = flowOf(listOf(server))

        override suspend fun byId(id: String) = server

        override suspend fun add(server: Server) = error("unused")

        override suspend fun update(server: Server) = error("unused")

        override suspend fun delete(id: String) = error("unused")

        override suspend fun verifyConnection(server: Server) = error("unused")

        override suspend fun pinCertificate(
            serverId: String,
            certificate: CertificateInfo,
        ) = error("unused")

        override suspend fun pinCustomCa(
            serverId: String,
            certificates: List<X509Certificate>,
        ) = error("unused")

        override fun existingPinMismatch(
            serverId: String,
            newFingerprint: String,
        ) = error("unused")

        override fun hasPinnedCertificate(serverId: String) = error("unused")

        override suspend fun unpinCertificate(serverId: String) = error("unused")

        override fun certificateInfoOf(error: KomgaError) = error("unused")
    }
}
