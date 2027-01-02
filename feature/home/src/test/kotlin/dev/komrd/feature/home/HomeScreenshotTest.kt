package dev.komrd.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import com.github.takahirom.roborazzi.captureRoboImage
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.Book
import dev.komrd.core.model.Library
import dev.komrd.core.model.OfflineBook
import dev.komrd.core.model.ReadStatusFilter
import dev.komrd.core.model.Series
import dev.komrd.core.model.Server
import dev.komrd.feature.library.LibraryScreen
import dev.komrd.feature.library.LibraryUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ホームとライブラリの見た目。基準画像は`src/test/screenshots`にある。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ja-w390dp-h780dp-xhdpi")
class HomeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun home_light() = capture("home_light") { Home(BOOKS, BOOKS.reversed()) }

    @Test
    @Config(qualifiers = "+night")
    fun home_dark() = capture("home_dark") { Home(inProgress = BOOKS, read = BOOKS.reversed()) }

    @Test
    fun home_empty() = capture("home_empty") { Home(emptyList(), emptyList(), nextUp = emptyList()) }

    /** 読みかけが無いときは、次に読む巻から始まる。 */
    @Test
    fun home_nextUpOnly() = capture("home_next_up_only") { Home(inProgress = emptyList(), read = BOOKS) }

    @Test
    fun home_offline() = capture("home_offline") { Home(BOOKS, BOOKS, offlineBooks = OFFLINE_BOOKS) }

    @Test
    @Config(qualifiers = "+en-night", fontScale = 1.5f)
    fun home_offlineLargeTextInEnglish() =
        capture("home_offline_large_text_en") {
            Home(BOOKS, BOOKS, offlineBooks = OFFLINE_BOOKS)
        }

    @Test
    @Config(qualifiers = "en", fontScale = 1.5f)
    fun home_largeTextInEnglish() =
        capture("home_large_text_en") {
            val longTitle = BOOKS[0].copy(name = "A Very Long Book Title, Vol. 12")
            Home(inProgress = listOf(longTitle) + BOOKS.drop(1), read = BOOKS)
        }

    @Test
    fun library_light() = capture("library_light") { LibraryGrid(ReadStatusFilter.ALL) }

    @Test
    @Config(qualifiers = "+night")
    fun library_darkFiltered() = capture("library_dark_filtered") { LibraryGrid(ReadStatusFilter.UNREAD) }

    @Test
    fun library_error() = capture("library_error") { LibraryGrid(ReadStatusFilter.ALL, OFFLINE) }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { KomrdTheme { content() } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Composable
    private fun Home(
        inProgress: List<Book>,
        read: List<Book>,
        nextUp: List<Book> = NEXT_UP,
        offlineBooks: List<OfflineBook> = emptyList(),
    ) = HomeScreen(
        state =
            HomeUiState(
                loading = false,
                servers = listOf(SERVER),
                selectedServer = SERVER,
                offlineBooks = offlineBooks,
            ),
        inProgress = paged(inProgress),
        nextUp = paged(nextUp),
        read = paged(read),
        imageLoaderFor = { coverLoader() },
        onSelectServer = {},
        onAddServer = {},
        onOpenBook = { _, _ -> },
        onContinueReading = {},
        onBrowseLibrary = {},
        onOpenLibrary = { _, _ -> },
        onOpenCollection = {},
        onOpenReadList = {},
    )

    @Composable
    private fun LibraryGrid(
        filter: ReadStatusFilter,
        error: KomgaError? = null,
    ) = LibraryScreen(
        state =
            LibraryUiState(
                loading = false,
                selectedServer = SERVER,
                selectedLibrary = if (error == null) Library("l1", "s1", "コミック") else null,
                selectedServerError = error,
                readStatusFilter = filter,
            ),
        series = paged(SERIES),
        imageLoaderFor = { coverLoader() },
        onSelectLibrary = { _, _ -> },
        onSortChanged = {},
        onFilterChanged = {},
        onRetry = {},
        onAddServer = {},
        onOpenSeries = {},
        onOpenCollection = {},
        onOpenReadList = {},
    )

    @Composable
    private fun <T : Any> paged(items: List<T>): LazyPagingItems<T> {
        val idle = LoadState.NotLoading(endOfPaginationReached = true)
        val flow: Flow<PagingData<T>> = flowOf(PagingData.from(items, LoadStates(idle, idle, idle)))
        return androidx.compose.runtime
            .remember { flow }
            .collectAsLazyPagingItems()
    }

    /** URLの末尾を色相とする単色の表紙。`broken`は取得に失敗する。 */
    private fun coverLoader(): ImageLoader =
        ImageLoader
            .Builder(RuntimeEnvironment.getApplication())
            .coroutineContext(Dispatchers.Main.immediate)
            .components {
                add(
                    Fetcher.Factory<coil3.Uri> { data, _, _ ->
                        Fetcher {
                            val hue = data.toString().substringAfterLast('/').toFloat()
                            ImageFetchResult(cover(hue).asImage(), isSampled = false, DataSource.MEMORY)
                        }
                    },
                )
            }.build()

    private fun cover(hue: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(280, 400, Bitmap.Config.ARGB_8888)
        val top = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.6f))
        val bottom = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.8f, 0.3f))
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, 0f, 400f, top, bottom, Shader.TileMode.CLAMP) }
        Canvas(bitmap).drawRect(0f, 0f, 280f, 400f, paint)
        return bitmap
    }

    private companion object {
        val OFFLINE = KomgaError.Network("offline")
        val SERVER = Server("s1", "自宅", "https://k.example", AuthMethod.ApiKey("k"))
        val TITLES = listOf("星図の旅人 3巻", "赤い街道 1巻", "森の図書室 2巻", "夜行列車 5巻", "砂の王国 4巻")
        val HUES = listOf("224", "8", "150", "280", "broken")
        val BOOKS =
            TITLES.mapIndexed { i, title ->
                Book("b$i", "s1", "x", title, coverUrl(i), pagesCount = 200, lastReadPage = 76 + i * 25)
            }
        val NEXT_UP = BOOKS.drop(1).map { it.copy(id = "n${it.id}", lastReadPage = null) }
        val OFFLINE_BOOKS =
            listOf(
                OfflineBook(BOOKS[0], savedCount = 200, totalCount = 200),
                OfflineBook(BOOKS[2], savedCount = 84, totalCount = 200),
                OfflineBook(BOOKS[4].copy(isEpub = true), savedCount = 3, totalCount = 20),
            )
        val SERIES =
            List(14) { i ->
                Series("x$i", "s1", "l1", TITLES[i % 5], coverUrl(i), unreadCount = i * 3 % 13)
            }

        fun coverUrl(index: Int) = "https://k.example/${HUES[index % HUES.size]}"
    }
}
