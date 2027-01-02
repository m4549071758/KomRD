package dev.komrd.feature.library

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import coil3.ColorImage
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import com.github.takahirom.roborazzi.captureRoboImage
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.LoadErrorMessage
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookOverview
import dev.komrd.core.model.ReadStatus
import dev.komrd.core.model.Server
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 本の詳細の見た目。基準画像は`src/test/screenshots`にある。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ja-w390dp-h780dp-xhdpi")
class BookDetailScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bookDetail_light() = capture("book_detail_light") { Detail() }

    @Test
    @Config(qualifiers = "+night")
    fun bookDetail_dark() = capture("book_detail_dark") { Detail(ReadStatus.READ) }

    @Test
    @Config(qualifiers = "en", fontScale = 1.5f)
    fun bookDetail_inProgressLargeTextInEnglish() =
        capture("book_detail_in_progress_large_text_en") { Detail(ReadStatus.IN_PROGRESS, updateFailed = true) }

    @Test
    @Config(qualifiers = "en")
    fun bookDetail_errorInEnglish() =
        capture("book_detail_error_en") {
            Screen { LoadErrorMessage(stringResource(R.string.book_detail_load_error), onRetry = {}, modifier = it) }
        }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { KomrdTheme { content() } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Composable
    private fun Detail(
        readStatus: ReadStatus = ReadStatus.UNREAD,
        updateFailed: Boolean = false,
    ) {
        val state =
            BookDetailUiState.Success(
                overview = OVERVIEW.copy(readStatus = readStatus),
                server = Server("s1", "自宅", "https://k.example", AuthMethod.ApiKey("k")),
                updateFailed = updateFailed,
            )
        Screen { modifier ->
            BookDetailContent(state, coverLoader(), onRead = {}, onSetRead = {}, modifier = modifier)
        }
    }

    @Composable
    private fun Screen(content: @Composable (Modifier) -> Unit) =
        Scaffold(topBar = { ScreenTopBar(title = "", onBack = {}) }) { padding ->
            content(Modifier.fillMaxSize().padding(padding))
        }

    private fun coverLoader(): ImageLoader =
        ImageLoader
            .Builder(RuntimeEnvironment.getApplication())
            .coroutineContext(Dispatchers.Main.immediate)
            .components {
                add(
                    Fetcher.Factory<coil3.Uri> { _, _, _ ->
                        Fetcher { ImageFetchResult(ColorImage(COVER_COLOR, 280, 400), false, DataSource.MEMORY) }
                    },
                )
            }.build()

    private companion object {
        const val COVER_COLOR = 0xFF2F4A9E.toInt()
        val OVERVIEW =
            BookOverview(
                id = "b1",
                serverId = "s1",
                name = "星図の旅人 3巻",
                seriesName = "星図の旅人",
                pagesCount = 200,
                mediaType = "application/zip",
                thumbnailUrl = "https://k.example/b1",
            )
    }
}
