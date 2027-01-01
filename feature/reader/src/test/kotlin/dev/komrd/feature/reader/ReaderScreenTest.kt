package dev.komrd.feature.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import coil3.ColorImage
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.BookPageImage
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.Server
import dev.komrd.core.model.SpreadMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var currentPage by mutableStateOf(0)
    private var lastVisiblePage = 0
    private var direction by mutableStateOf(ReadingDirection.LEFT_TO_RIGHT)
    private var spreadMode by mutableStateOf(SpreadMode.OFF)
    private var book by mutableStateOf(BOOK)
    private val requestedPages = mutableSetOf<Int>()

    @Test
    fun swipe_turnsPage() {
        show()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(1, currentPage)
    }

    @Test
    fun tapOnSides_turnsPage_followingReadingDirection() {
        show()
        tapAt(0.9f)
        assertEquals(1, currentPage)
        tapAt(0.1f)
        assertEquals(0, currentPage)

        compose.runOnIdle { direction = ReadingDirection.RIGHT_TO_LEFT }
        tapAt(0.1f)
        assertEquals(1, currentPage)
    }

    @Test
    fun verticalSwipe_turnsPage() {
        direction = ReadingDirection.VERTICAL
        show()
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(1, currentPage)
    }

    @Test
    fun webtoonSwipe_scrolls_withoutLoadingEveryPage() {
        direction = ReadingDirection.WEBTOON
        show()
        assertTrue("表示範囲外まで一括で読み込まない: $requestedPages", requestedPages.size < PAGE_COUNT / 2)
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue("スクロールでページが進む", currentPage > 0)
    }

    @Test
    fun opensAtGivenPage_inEveryDirection() {
        currentPage = 7
        show()
        ReadingDirection.entries.forEach {
            compose.runOnIdle { direction = it }
            compose.waitForIdle()
            assertEquals("$it", 7, currentPage)
        }
    }

    @Test
    fun togglingSpread_keepsReadingPosition() {
        currentPage = 9
        show()
        compose.runOnIdle { spreadMode = SpreadMode.ALWAYS }
        compose.waitForIdle()
        assertTrue("見開き切替後もページ9を含む見開き: $currentPage", currentPage in 9..10)
        compose.runOnIdle { spreadMode = SpreadMode.OFF }
        compose.waitForIdle()
        assertTrue("単ページに戻しても位置を維持: $currentPage", currentPage in 9..10)
    }

    @Test
    fun lastSpread_reportsFinalPageAsVisible() {
        spreadMode = SpreadMode.ALWAYS
        currentPage = PAGE_COUNT - 3
        show()
        tapAt(0.9f)
        assertEquals(PAGE_COUNT - 1, lastVisiblePage)
    }

    @Test
    fun webtoonEnd_reportsFinalPageAsVisible() {
        direction = ReadingDirection.WEBTOON
        currentPage = PAGE_COUNT - 3
        show()
        repeat(4) { compose.onRoot().performTouchInput { swipeUp() } }
        compose.waitForIdle()
        assertEquals(PAGE_COUNT - 1, lastVisiblePage)
    }

    @Test
    fun webtoon_keepsScrollOffset_whenOtherPagesGetDimensions() {
        direction = ReadingDirection.WEBTOON
        currentPage = 3
        show()
        dragUpByPages(0.6f)
        assertEquals(3, currentPage)

        compose.runOnIdle {
            book = book.copy(pages = book.pages.map { if (it.number == 4) it else it.copy(width = 700, height = 2000) })
        }
        dragUpByPages(0.6f)

        assertEquals("ページの途中まで進んだ位置から続く", 4, currentPage)
    }

    /** 慣性を付けずに、縦横比0.7のページの高さを単位に動かす。 */
    private fun dragUpByPages(pages: Float) {
        compose.onRoot().performTouchInput {
            val distance = width / 0.7f * pages + viewConfiguration.touchSlop
            down(Offset(width / 2f, height - 1f))
            repeat(10) { moveBy(Offset(0f, -distance / 10), delayMillis = 50) }
            repeat(3) { moveBy(Offset.Zero, delayMillis = 100) }
            up()
        }
        compose.waitForIdle()
    }

    @Test
    fun bookmarkJump_movesPager() {
        show(bookmarks = setOf(12))
        tapAt(0.5f)
        compose.onNodeWithText("Bookmarks").performClick()
        compose.onNodeWithText("12", substring = true).performClick()
        compose.waitForIdle()
        assertEquals(11, currentPage)
    }

    @Test
    fun rapidSwipes_eachAdvanceOnePage() {
        show()
        repeat(5) { compose.onRoot().performTouchInput { swipeLeft(durationMillis = 60) } }
        compose.waitForIdle()
        assertEquals(5, currentPage)
    }

    private fun tapAt(fraction: Float) {
        compose.onRoot().performTouchInput {
            down(Offset(width * fraction, height / 2f))
            up()
        }
        compose.waitForIdle()
    }

    private fun show(bookmarks: Set<Int> = emptySet()) {
        val loader =
            ImageLoader
                .Builder(RuntimeEnvironment.getApplication())
                .components {
                    add(
                        Fetcher.Factory<BookPageImage> { data, _, _ ->
                            Fetcher {
                                requestedPages += data.pageNumber
                                ImageFetchResult(ColorImage(width = 700, height = 1000), false, DataSource.MEMORY)
                            }
                        },
                    )
                }.build()
        compose.setContent {
            KomrdTheme {
                ReaderScreen(
                    state = ReaderUiState.Ready(book, direction, currentPage, server),
                    spreadMode = spreadMode,
                    server = server,
                    imageLoader = loader,
                    bookmarkedPages = bookmarks,
                    onBack = {},
                    onRetry = {},
                    onVisiblePagesChanged = { first, last ->
                        currentPage = first
                        lastVisiblePage = last
                    },
                    onPageMeasured = { _, _, _ -> },
                    onSetSpreadMode = {},
                    onSetReadingDirection = {},
                    onToggleBookmark = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val PAGE_COUNT = 21
        val server = Server("s1", "Home", "https://example.com/", AuthMethod.ApiKey("k"))
        val BOOK =
            BookDetail(
                id = "b1",
                serverId = "s1",
                name = "Book",
                pages = (1..PAGE_COUNT).map { BookPage(it, "u$it", width = 700, height = 1000) },
            )
    }
}
