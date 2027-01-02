package dev.komrd.core.prefetch

import dev.komrd.core.cache.PrefetchStore
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.epub.EpubRepository
import dev.komrd.core.data.offline.OfflineBookSaver
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookMediaProfile
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.EpubChapter
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.EpubResource
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.Server
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.ContinuationInterceptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class PrefetchControllerImplTest {
    @Test
    fun parallelismRespected_capsConcurrentFetches() =
        runTest {
            val fetcher = FakePageFetcher().apply { gate = CompletableDeferred() }
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 2)

            ctrl.start(server(), book("b1", (1..5).toList()), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle() // 2ワーカーがgateで待機

            assertEquals(2, fetcher.maxConcurrent.get())

            fetcher.releaseGate()
            advanceUntilIdle()
            ctrl.stop()

            assertEquals(5, fetcher.calls.size)
            assertEquals(2, fetcher.maxConcurrent.get())
        }

    @Test
    fun nextBooks_areMadeReadableOffline_onceEach_retryingOnDisconnect() =
        runTest {
            val loaded = mutableListOf<String>()
            val saver =
                OfflineBookSaver { _, bookId ->
                    loaded += bookId
                    if (loaded.size == 1) OFFLINE else KomgaResult.Success(Unit)
                }
            val ctrl =
                controller(this, FakePageFetcher(), FakePrefetchStore(), parallelism = 1, offlineBookSaver = saver)
            val next = listOf(NextBook("b2", 1, BookMediaProfile.IMAGE))

            ctrl.start(server(), book("b1", listOf(1)), currentPageNumber = 1, nextBooks = next)
            advanceUntilIdle()
            assertEquals("開いた本は保存済み。失敗した巻は取り直す", listOf("b2", "b2"), loaded)

            ctrl.setNextBooks(server(), "b1", next + NextBook("b3", 1, BookMediaProfile.IMAGE))
            advanceUntilIdle()
            assertEquals(listOf("b2", "b2", "b3"), loaded)

            ctrl.start(server(), book("e1", emptyList(), BookMediaProfile.EPUB), 0, emptyList())
            advanceUntilIdle()
            ctrl.stop()
            assertEquals("EPUBは読書画面が本の情報を取得しない", "e1", loaded.last())
        }

    @Test
    fun cachedPagesSkipped_notFetched() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            store.prepopulate("s1", "b1", 2) // page2はキャッシュ済
            val ctrl = controller(this, fetcher, store, parallelism = 1)

            ctrl.start(server(), book("b1", listOf(1, 2, 3)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()
            ctrl.stop()

            val fetched = fetcher.calls.map { it.second }.toSet()
            assertFalse("キャッシュ済みpage2は取得されない", 2 in fetched)
            assertTrue("page1/3は取得される", setOf(1, 3).all { it in fetched })
        }

    @Test
    fun demandPreemptsSequential_fetchedBeforeRemainingPrefetch() =
        runTest {
            val fetcher = FakePageFetcher().apply { gate = CompletableDeferred() }
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 1)

            ctrl.start(server(), book("b1", listOf(1, 2, 3, 4)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle() // 1ワーカーがpage1でgate待機

            // スライダージャンプ想定のDemand Fetch(page9=Window外へジャンプ)
            ctrl.demand("b1", 9)
            fetcher.releaseGate()
            advanceUntilIdle()
            ctrl.stop()

            val calls = fetcher.calls.map { it.second }
            assertTrue("demand(9)は取得される", 9 in calls)
            assertTrue(
                "demand(9)は残り順次Prefetch(2)より先に取得される",
                calls.indexOf(9) < calls.indexOf(2),
            )
        }

    @Test
    fun recenterOnPageChanged_drainsOldAndEnqueuesNewWindow() =
        runTest {
            val fetcher = FakePageFetcher().apply { gate = CompletableDeferred() }
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 2)

            ctrl.start(server(), book("b1", (1..10).toList()), currentPageNumber = 2, nextBooks = emptyList())
            advanceUntilIdle() // 2ワーカーがpage2,3でgate待機(残り4..10はchannel)

            ctrl.onPageChanged(8) // 再センタリング: channelをdrain→新Window 8,9,10
            fetcher.releaseGate()
            advanceUntilIdle()
            ctrl.stop()

            val fetched = fetcher.calls.map { it.second }.toSet()
            assertTrue("新Window 8,9,10は取得される", listOf(8, 9, 10).all { it in fetched })
            assertFalse("drainされた旧Window 4..7は取得されない", listOf(4, 5, 6, 7).any { it in fetched })
        }

    @Test
    fun recenter_doesNotRefetchInFlightPages_andStaysRunningUntilAllDone() =
        runTest {
            val fetcher = FakePageFetcher().apply { gate = CompletableDeferred() }
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 2)

            ctrl.start(server(), book("b1", (1..6).toList()), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle() // page1,2が取得中
            ctrl.onPageChanged(2)
            advanceUntilIdle()
            assertEquals(PrefetchState.Running(remaining = 5, total = 5), ctrl.state.value)

            fetcher.releaseGate()
            advanceUntilIdle()
            ctrl.stop()

            assertEquals("各ページの取得は1回だけ", (1..6).toList(), fetcher.calls.map { it.second }.sorted())
        }

    @Test
    fun recenter_staysRunning_whileNewWindowIsFetching() =
        runTest {
            val fetcher = FakePageFetcher().apply { delayMillis = 100 }
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 2)

            ctrl.start(server(), book("b1", (1..10).toList()), currentPageNumber = 1, nextBooks = emptyList())
            testScheduler.advanceTimeBy(50) // page1,2が取得中
            ctrl.onPageChanged(8) // 新Window=8,9,10
            testScheduler.advanceTimeBy(100) // 旧page1,2が完了し8,9が取得中
            assertEquals(PrefetchState.Running(remaining = 3, total = 3), ctrl.state.value)

            advanceUntilIdle()
            assertEquals(PrefetchState.Idle, ctrl.state.value)
            ctrl.stop()
        }

    @Test
    fun storeFailure_doesNotKillWorker() =
        runTest {
            val fetcher = FakePageFetcher()
            val store =
                FakePrefetchStore().apply {
                    putFailure = { page -> if (page == "1") java.io.IOException("disk full") else null }
                }
            val ctrl = controller(this, fetcher, store, parallelism = 1)

            ctrl.start(server(), book("b1", listOf(1, 2)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()

            assertTrue("保存失敗後も次ページの先読みを続ける", store.isCached("s1", "b1", 2))
            assertEquals(PrefetchState.Idle, ctrl.state.value)
            ctrl.stop()
        }

    @Test
    fun pausedDuringBackoff_waitsForResumeInsteadOfGivingUp() =
        runTest {
            val fetcher = FakePageFetcher()
            fetcher.failThenSuccess("b1", 1, KomgaError.Network("offline"), times = 1)
            val store = FakePrefetchStore()
            val ctrl =
                controller(
                    this,
                    fetcher,
                    store,
                    parallelism = 1,
                    backoff = BackoffConfig(baseMillis = 100, maxAttempts = 1),
                )

            ctrl.start(server(), book("b1", listOf(1)), currentPageNumber = 1, nextBooks = emptyList())
            testScheduler.advanceTimeBy(50) // 1回目が失敗しバックオフ中
            ctrl.pause()
            advanceUntilIdle()
            assertEquals("圏外の間は再試行しない", 1, fetcher.calls.size)

            ctrl.resume()
            advanceUntilIdle()
            assertTrue("復帰後に取得する", store.isCached("s1", "b1", 1))
            ctrl.stop()
        }

    @Test
    fun backoffRetriesOnNetworkError_thenSucceeds() =
        runTest {
            val fetcher = FakePageFetcher()
            fetcher.failThenSuccess("b1", 3, KomgaError.Network("net"), times = 2)
            val store = FakePrefetchStore()
            val ctrl =
                controller(
                    this,
                    fetcher,
                    store,
                    parallelism = 1,
                    backoff = BackoffConfig(baseMillis = 100, maxAttempts = 5),
                )

            ctrl.start(server(), book("b1", listOf(1, 2, 3)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle() // 仮想時間でバックオフdelay(100ms,200ms)を進めて再試行
            ctrl.stop()

            assertEquals("page3は失敗2回+成功1回=3回呼出", 3, fetcher.calls.count { it.second == 3 })
            assertTrue("再試行後にpage3がキャッシュされる", store.isCached("s1", "b1", 3))
        }

    @Test
    fun nonRetryableErrorSkipsTarget_noRetry() =
        runTest {
            val fetcher = FakePageFetcher()
            fetcher.enqueueResult("b1", 2, KomgaResult.Failure(KomgaError.Unauthorized()))
            val store = FakePrefetchStore()
            val ctrl =
                controller(
                    this,
                    fetcher,
                    store,
                    parallelism = 1,
                    backoff = BackoffConfig(baseMillis = 100, maxAttempts = 5),
                )

            ctrl.start(server(), book("b1", listOf(1, 2, 3)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()
            ctrl.stop()

            assertEquals("401はretryしない(1回のみ)", 1, fetcher.calls.count { it.second == 2 })
            assertFalse("page2はキャッシュされない", store.isCached("s1", "b1", 2))
            assertTrue("page1/3はキャッシュされる", store.isCached("s1", "b1", 1) && store.isCached("s1", "b1", 3))
        }

    @Test
    fun pauseSuspendsResumeContinues() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 1)
            ctrl.pause()

            ctrl.start(server(), book("b1", listOf(1, 2, 3)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()

            assertTrue("pause中は取得しない", fetcher.calls.isEmpty())

            ctrl.resume()
            advanceUntilIdle()
            ctrl.stop()

            assertEquals("resume後は全件取得", 3, fetcher.calls.size)
        }

    @Test
    fun overBudget_truncatesRemainingPrefetch() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            // 予算0=必ず予算超。put後ただちに打ち切り(drain)し残りprefetchを停止する。
            val config = PrefetchEvictionConfig(retentionDays = 3, maxBytes = 0)
            val evictor = PrefetchEvictorImpl(store, flowOf(config))
            val ctrl = controller(this, fetcher, store, parallelism = 1, evictor = evictor)

            ctrl.start(server(), book("b1", listOf(1, 2, 3, 4, 5)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()
            ctrl.stop()

            val fetched = fetcher.calls.map { it.second }
            assertTrue("現在位置page1は取得される", 1 in fetched)
            assertFalse(
                "予算超で打ち切り・page3以降は取得されない",
                listOf(3, 4, 5).any { it in fetched },
            )
        }

    @Test
    fun pdfBook_storesWithJpegVariant_andPassesPdfMediaProfile() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 1)

            ctrl.start(
                server(),
                book("b1", listOf(1, 2, 3), mediaProfile = BookMediaProfile.PDF),
                currentPageNumber = 1,
                nextBooks = emptyList(),
            )
            advanceUntilIdle()
            ctrl.stop()

            assertTrue("page1はjpeg variantでキャッシュ", store.isCached("s1", "b1", 1, PrefetchStore.VARIANT_JPEG))
            assertTrue(
                "page2/3もjpeg variant",
                store.isCached("s1", "b1", 2, PrefetchStore.VARIANT_JPEG) &&
                    store.isCached("s1", "b1", 3, PrefetchStore.VARIANT_JPEG),
            )
            // full variantには入らない
            assertFalse("画像系full variantには入らない", store.isCached("s1", "b1", 1, PrefetchStore.VARIANT_FULL))
            // FetcherへmediaProfile=PDFが伝播(convert=jpegの元)。
            assertTrue("全fetchがPDF mediaProfile", fetcher.mediaProfiles.all { it == BookMediaProfile.PDF })
        }

    @Test
    fun imageBook_storesWithFullVariant_andPassesImageMediaProfile() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 1)

            ctrl.start(
                server(),
                book("b1", listOf(1, 2), mediaProfile = BookMediaProfile.IMAGE),
                currentPageNumber = 1,
                nextBooks = emptyList(),
            )
            advanceUntilIdle()
            ctrl.stop()

            assertTrue("page1はfull variantでキャッシュ", store.isCached("s1", "b1", 1, PrefetchStore.VARIANT_FULL))
            assertFalse("jpeg variantには入らない", store.isCached("s1", "b1", 1, PrefetchStore.VARIANT_JPEG))
            assertTrue("全fetchがIMAGE mediaProfile", fetcher.mediaProfiles.all { it == BookMediaProfile.IMAGE })
        }

    @Test
    fun readingForward_keepsFetchingRest_withoutReplanning() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 1)
            ctrl.pause()
            ctrl.start(server(), book("b1", (1..50).toList()), 1, listOf(NextBook("b2", 2)))
            val plannedLists = store.listByBookCalls

            (2..40).forEach(ctrl::onPageChanged)
            assertEquals("ページ送りでは索引を読み直さない", plannedLists, store.listByBookCalls)
            assertEquals(PrefetchState.Running(remaining = 13, total = 13), ctrl.state.value)

            ctrl.resume()
            advanceUntilIdle()
            val expected = (40..50).map { "b1" to it } + listOf("b2" to 1, "b2" to 2)
            assertEquals("現在位置から最後まで順に取得する", expected, fetcher.calls)
            ctrl.stop()
        }

    @Test
    fun jumpBack_fetchesSkippedPages() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 1)
            ctrl.start(server(), book("b1", (1..6).toList()), currentPageNumber = 5, nextBooks = emptyList())
            advanceUntilIdle()

            ctrl.onPageChanged(2)
            advanceUntilIdle()
            ctrl.stop()

            assertEquals(listOf(5, 6, 2, 3, 4), fetcher.calls.map { it.second })
        }

    @Test
    fun mixedFormatNextBook_isFetchedInItsOwnFormat() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 1)
            val next = listOf(NextBook("pdf", 1, BookMediaProfile.PDF))

            ctrl.start(server(), book("b1", listOf(1)), currentPageNumber = 1, nextBooks = next)
            advanceUntilIdle()
            ctrl.stop()

            assertEquals(listOf(BookMediaProfile.IMAGE, BookMediaProfile.PDF), fetcher.mediaProfiles)
            assertTrue(store.isCached("s1", "pdf", 1, PrefetchStore.VARIANT_JPEG))
        }

    @Test
    fun expiredPages_areEvictedBeforePlanning_andFetchedAgain() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            store.putEntry("s1", "b1", 2, sizeBytes = 1, fetchedAt = 0, lastAccessedAt = 0)
            val evictor = PrefetchEvictorImpl(store, flowOf(PrefetchEvictionConfig()))
            val ctrl = controller(this, fetcher, store, parallelism = 1, evictor = evictor)

            ctrl.start(server(), book("b1", listOf(1, 2)), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()
            ctrl.stop()

            assertEquals(listOf(1, 2), fetcher.calls.map { it.second })
        }

    @Test
    fun disablingPrefetch_stopsRunningSession_andPreventsRestart() =
        runTest {
            val fetcher = FakePageFetcher().apply { delayMillis = 100 }
            val store = FakePrefetchStore()
            val enabled = MutableStateFlow(true)
            val ctrl = controller(this, fetcher, store, parallelism = 1, enabled = enabled)
            ctrl.start(server(), book("b1", (1..9).toList()), currentPageNumber = 1, nextBooks = emptyList())
            testScheduler.advanceTimeBy(150)

            enabled.value = false
            advanceUntilIdle()
            assertEquals(PrefetchState.Idle, ctrl.state.value)
            val fetched = fetcher.calls.size
            assertTrue(fetched in 1..2)

            ctrl.start(server(), book("b1", (1..9).toList()), currentPageNumber = 1, nextBooks = emptyList())
            advanceUntilIdle()
            assertEquals("OFFの間はstartしても取得しない", fetched, fetcher.calls.size)
        }

    @Test
    fun stopFor_onlyStopsMatchingServer_andWaitsForWorkers() =
        runTest {
            val fetcher = FakePageFetcher().apply { gate = CompletableDeferred() }
            val store = FakePrefetchStore()
            val ctrl = controller(this, fetcher, store, parallelism = 2)
            ctrl.start(server(), book("b1", (1..4).toList()), currentPageNumber = 1, nextBooks = emptyList())
            testScheduler.runCurrent()

            ctrl.stopFor("other")
            assertTrue(ctrl.isBoundTo(server(), "b1"))

            ctrl.stopFor("s1")
            fetcher.releaseGate()
            advanceUntilIdle()
            assertTrue("停止後に書き込まない", store.listAll().isEmpty())
        }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Suppress("LongParameterList") // テストDSL・EPUB分岐のFake注入を一括指定
    private fun controller(
        scope: TestScope,
        fetcher: FakePageFetcher,
        store: FakePrefetchStore,
        parallelism: Int,
        backoff: BackoffConfig = BackoffConfig(baseMillis = 100, maxAttempts = 5),
        evictor: PrefetchEvictor = NoOpPrefetchEvictor,
        enabled: Flow<Boolean> = flowOf(true),
        epubRepository: EpubRepository? = null,
        resourceFetcher: ResourceFetcher? = null,
        networkPolicy: NetworkPolicy = NoOpNetworkPolicy,
        nextBooksLimit: Flow<Int> = flowOf(Int.MAX_VALUE),
        offlineBookSaver: OfflineBookSaver? = null,
    ): PrefetchControllerImpl {
        // backgroundScope自身のdispatcherを使う（advanceUntilIdleで確実に進めるため）
        val dispatcher = scope.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        return PrefetchControllerImpl(
            scope = scope,
            pageFetcher = fetcher,
            store = store,
            evictor = evictor,
            enabledFlow = enabled,
            parallelismFlow = flowOf(parallelism),
            backoff = backoff,
            dispatcher = dispatcher,
            epubRepository = epubRepository,
            resourceFetcher = resourceFetcher,
            networkPolicy = networkPolicy,
            nextBooksLimitFlow = nextBooksLimit,
            offlineBookSaver = offlineBookSaver,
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
        mediaProfile: BookMediaProfile = BookMediaProfile.IMAGE,
    ): BookDetail =
        BookDetail(
            id = id,
            serverId = "s1",
            name = id,
            pages = pages.map { BookPage(number = it, url = "u$it") },
            mediaProfile = mediaProfile,
        )

    @Test
    fun epubBook_fetchesChapterResourcesAndStoresWithFullVariant() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val epubRepo =
                FakeEpubRepository(
                    manifest =
                        EpubManifest(
                            readingOrder =
                                listOf(
                                    EpubChapter("ch1.xhtml", "application/xhtml+xml", "Ch1"),
                                    EpubChapter("ch2.xhtml", "application/xhtml+xml", "Ch2"),
                                ),
                            toc = emptyList(),
                            resources = listOf(EpubResource("style.css", "text/css", null)),
                            title = "Book",
                            readingProgression = "ltr",
                        ),
                )
            val resourceFetcher = FakeResourceFetcher()
            val ctrl =
                controller(
                    this,
                    fetcher,
                    store,
                    parallelism = 1,
                    epubRepository = epubRepo,
                    resourceFetcher = resourceFetcher,
                )

            // EPUBはpages空・mediaProfile=EPUB。currentPageNumberは0-based章インデックス(0=ch1)。
            val book = book("b1", emptyList(), BookMediaProfile.EPUB)
            ctrl.start(server(), book, currentPageNumber = 0, nextBooks = emptyList())
            advanceUntilIdle()
            ctrl.stop()

            // ch1以降(ch1,ch2)+style.css が取得される・variant=full。
            assertTrue("ch1取得", resourceFetcher.calls.any { it.second == "ch1.xhtml" })
            assertTrue("ch2取得", resourceFetcher.calls.any { it.second == "ch2.xhtml" })
            assertTrue("style.css取得", resourceFetcher.calls.any { it.second == "style.css" })
            assertTrue(
                "ch1はHTML/fullでキャッシュ",
                store.isCachedResource("s1", "b1", "ch1.xhtml", PrefetchStore.VARIANT_FULL),
            )
            assertTrue(
                "style.cssはCSS/fullでキャッシュ",
                store.isCachedResource("s1", "b1", "style.css", PrefetchStore.VARIANT_FULL),
            )
            // 画像系PageFetcherはEPUB媒体では呼ばれない。
            assertTrue("EPUBでPageFetcherは不使用", fetcher.calls.isEmpty())
        }

    @Test
    fun epub_preparationWaitsForAllowedNetwork_andGivenManifestIsReused() =
        runTest {
            val policy = FakeNetworkPolicy(NetworkDecision.Pause(NetworkPauseReason.MobileBlocked))
            val books = FakeEpubRepository(manifest = SMALL_EPUB)
            val resources = FakeResourceFetcher()
            val ctrl =
                controller(
                    this,
                    FakePageFetcher(),
                    FakePrefetchStore(),
                    parallelism = 1,
                    epubRepository = books,
                    resourceFetcher = resources,
                    networkPolicy = policy,
                )
            val epub = book("b1", emptyList(), BookMediaProfile.EPUB)

            ctrl.start(server(), epub, currentPageNumber = 0, nextBooks = emptyList(), epubManifest = SMALL_EPUB)
            ctrl.setNextBooks(server(), "b1", listOf(NextBook("b2", 3, BookMediaProfile.EPUB)))
            advanceUntilIdle()
            assertTrue("禁止中は一切通信しない", books.manifestRequests.isEmpty() && resources.calls.isEmpty())

            policy.emit(NetworkDecision.Run)
            advanceUntilIdle()
            ctrl.stop()
            assertEquals("表示側の目次を使い回す", listOf("b2"), books.manifestRequests)
        }

    @Test
    fun nextBooks_areAddedAfterStart_forEveryMediaCombination() =
        runTest {
            for (current in listOf(BookMediaProfile.EPUB, BookMediaProfile.IMAGE)) {
                val pages = FakePageFetcher()
                val resources = FakeResourceFetcher()
                val store = FakePrefetchStore()
                val ctrl =
                    controller(
                        this,
                        pages,
                        store,
                        parallelism = 1,
                        epubRepository = FakeEpubRepository(manifest = SMALL_EPUB),
                        resourceFetcher = resources,
                    )
                ctrl.start(server(), book("b1", listOf(1), current), 0, emptyList(), SMALL_EPUB)
                ctrl.setNextBooks(
                    server(),
                    "b1",
                    listOf(
                        NextBook("epub", 9, BookMediaProfile.EPUB),
                        NextBook("pdf", 1, BookMediaProfile.PDF),
                        NextBook("image", 1, BookMediaProfile.IMAGE),
                    ),
                )
                advanceUntilIdle()
                ctrl.stop()

                val fetched = resources.calls.filter { it.first == "epub" }.map { it.second }
                assertEquals("$current", listOf("ch1.xhtml", "style.css"), fetched)
                assertTrue("$current", store.isCachedResource("s1", "pdf", "1", "jpeg"))
                assertTrue("$current", store.isCachedResource("s1", "image", "1", PrefetchStore.VARIANT_FULL))
            }
        }

    @Test
    fun session_isIdentifiedByServerAccountAndBook() =
        runTest {
            val ctrl = controller(this, FakePageFetcher(), FakePrefetchStore(), parallelism = 1)
            val alice = server().copy(accountKey = "alice")
            ctrl.start(alice, book("b1", listOf(1)), currentPageNumber = 1, nextBooks = emptyList())

            assertTrue(ctrl.isBoundTo(alice.copy(name = "renamed"), "b1"))
            assertFalse(ctrl.isBoundTo(alice, "b2"))
            assertFalse(ctrl.isBoundTo(alice.copy(id = "s2"), "b1"))
            assertFalse(ctrl.isBoundTo(alice.copy(accountKey = "bob"), "b1"))
            ctrl.stop()
        }

    @Test
    fun loweringNextBookCount_dropsQueuedBooksOfRunningSession() =
        runTest {
            val fetcher = FakePageFetcher()
            val limit = MutableStateFlow(3)
            val policy = FakeNetworkPolicy(NetworkDecision.Pause(NetworkPauseReason.Offline))
            val ctrl =
                controller(this, fetcher, FakePrefetchStore(), 1, networkPolicy = policy, nextBooksLimit = limit)
            val next = listOf("b2", "b3", "b4").map { NextBook(it, 1) }
            ctrl.start(server(), book("b1", listOf(1)), currentPageNumber = 1, nextBooks = next)
            advanceUntilIdle()
            assertEquals(PrefetchState.Running(4, 4), ctrl.state.value)

            limit.value = 1
            advanceUntilIdle()
            policy.emit(NetworkDecision.Run)
            advanceUntilIdle()
            ctrl.stop()

            assertEquals(listOf("b1", "b2"), fetcher.calls.map { it.first })
        }

    private companion object {
        val OFFLINE = KomgaResult.Failure(KomgaError.Network("offline"))
        val SMALL_EPUB =
            EpubManifest(
                readingOrder = listOf(EpubChapter("ch1.xhtml", "application/xhtml+xml", null)),
                toc = emptyList(),
                resources = listOf(EpubResource("style.css", "text/css", null)),
                title = null,
                readingProgression = null,
            )
    }

    @Test
    fun epubBook_manifestLoadFailure_skipsPrefetchGracefully() =
        runTest {
            val fetcher = FakePageFetcher()
            val store = FakePrefetchStore()
            val epubRepo = FakeEpubRepository(manifestResult = KomgaResult.Failure(KomgaError.Network("net")))
            val resourceFetcher = FakeResourceFetcher()
            val ctrl =
                controller(
                    this,
                    fetcher,
                    store,
                    parallelism = 1,
                    epubRepository = epubRepo,
                    resourceFetcher = resourceFetcher,
                )

            val book = book("b1", emptyList(), BookMediaProfile.EPUB)
            ctrl.start(server(), book, currentPageNumber = 0, nextBooks = emptyList())
            advanceUntilIdle()
            ctrl.stop()

            // manifest取得失敗=非致命・prefetch無し・例外伝播無し。
            assertTrue("manifest失敗時はresource取得なし", resourceFetcher.calls.isEmpty())
            assertTrue("store空", store.listAll().isEmpty())
        }
}

/** [ResourceFetcher]のテスト用Fake。 */
class FakeResourceFetcher : ResourceFetcher {
    val calls = mutableListOf<Pair<String, String>>() // (bookId, resourcePath)
    var result: (bookId: String, resourcePath: String) -> KomgaResult<ByteArray> =
        { _, path -> KomgaResult.Success(path.toByteArray()) }

    override suspend fun fetch(
        server: Server,
        bookId: String,
        resourcePath: String,
    ): KomgaResult<okio.Source> {
        calls += bookId to resourcePath
        return result(bookId, resourcePath).asSource()
    }
}

/** [EpubRepository]のテスト用Fake。 */
class FakeEpubRepository(
    private val manifest: EpubManifest? = null,
    private val manifestResult: KomgaResult<EpubManifest>? = null,
) : EpubRepository {
    val manifestRequests = mutableListOf<String>()

    override suspend fun loadManifest(
        server: Server,
        bookId: String,
    ): KomgaResult<EpubManifest> {
        manifestRequests += bookId
        return manifestResult ?: KomgaResult.Success(manifest!!)
    }

    override suspend fun loadResource(
        server: Server,
        bookId: String,
        href: String,
    ): KomgaResult<ByteArray> = KomgaResult.Success(byteArrayOf(0))

    override suspend fun loadPositions(
        server: Server,
        bookId: String,
    ): KomgaResult<List<dev.komrd.core.model.EpubLocator>> = KomgaResult.Success(emptyList())

    override suspend fun loadProgression(
        server: Server,
        bookId: String,
    ): KomgaResult<dev.komrd.core.model.EpubLocator?> = KomgaResult.Success(null)
}
