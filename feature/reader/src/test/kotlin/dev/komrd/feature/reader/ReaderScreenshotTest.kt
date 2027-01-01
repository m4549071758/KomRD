package dev.komrd.feature.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import com.github.takahirom.roborazzi.captureRoboImage
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.BookPage
import dev.komrd.core.model.BookPageImage
import dev.komrd.core.model.ReadingDirection
import dev.komrd.core.model.Server
import dev.komrd.core.model.SpreadMode
import dev.komrd.core.prefetch.PrefetchState
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** リーダーのメニューの見た目。基準画像は`src/test/screenshots`にある。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ja-w390dp-h780dp-xhdpi")
class ReaderScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun menu_light() = captureMenu("reader_menu_light")

    @Test
    @Config(qualifiers = "+night")
    fun menu_dark() = captureMenu("reader_menu_dark", PrefetchState.Running(remaining = 80, total = 124))

    @Test
    @Config(qualifiers = "+w780dp-h390dp-land")
    fun menu_landscape() = captureMenu("reader_menu_landscape")

    private fun captureMenu(
        name: String,
        prefetchState: PrefetchState = PrefetchState.Idle,
    ) {
        compose.setContent {
            KomrdTheme {
                ReaderScreen(
                    state = ReaderUiState.Ready(BOOK, ReadingDirection.RIGHT_TO_LEFT, 75, SERVER, prefetchState),
                    spreadMode = SpreadMode.LANDSCAPE_ONLY,
                    server = SERVER,
                    imageLoader = pageLoader(),
                    bookmarkedPages = setOf(76, 130),
                    onBack = {},
                    onRetry = {},
                    onVisiblePagesChanged = { _, _ -> },
                    onPageMeasured = { _, _, _ -> },
                    onSetSpreadMode = {},
                    onSetReadingDirection = {},
                    onToggleBookmark = {},
                )
            }
        }
        compose.onRoot().performTouchInput {
            down(Offset(width / 2f, height / 2f))
            up()
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private fun pageLoader(): ImageLoader =
        ImageLoader
            .Builder(RuntimeEnvironment.getApplication())
            .coroutineContext(Dispatchers.Main.immediate)
            .components {
                add(
                    Fetcher.Factory<BookPageImage> { _, _, _ ->
                        Fetcher { ImageFetchResult(page().asImage(), isSampled = false, DataSource.MEMORY) }
                    },
                )
            }.build()

    /** コマ割りだけのページ。 */
    private fun page(): Bitmap {
        val bitmap = Bitmap.createBitmap(700, 1000, Bitmap.Config.ARGB_8888)
        val frame =
            Paint().apply {
                style = Paint.Style.STROKE
                strokeWidth = 6f
                color = Color.BLACK
            }
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawRect(40f, 40f, 660f, 360f, frame)
            drawRect(40f, 390f, 335f, 680f, frame)
            drawRect(365f, 390f, 660f, 680f, frame)
            drawRect(40f, 710f, 660f, 960f, frame)
        }
        return bitmap
    }

    private companion object {
        val SERVER = Server("s1", "自宅", "https://k.example", AuthMethod.ApiKey("k"))
        val BOOK =
            BookDetail(
                id = "b1",
                serverId = "s1",
                name = "星図の旅人 3巻",
                pages = (1..200).map { BookPage(it, "u$it", width = 700, height = 1000) },
            )
    }
}
