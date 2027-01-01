package dev.komrd.feature.readerepub

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.BookDetail
import dev.komrd.core.model.EpubChapter
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.Server
import dev.komrd.core.prefetch.PrefetchState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** EPUBリーダーの枠の見た目。本文(WebView)は描かれない。基準画像は`src/test/screenshots`にある。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ja-w390dp-h780dp-xhdpi")
class EpubReaderScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun epub_ready() =
        capture(
            "epub_ready",
            EpubReaderUiState.Ready(
                book = BookDetail(id = "b1", serverId = "s1", name = "夜の手紙", pages = emptyList()),
                manifest = MANIFEST,
                currentChapterIndex = 2,
                locator = null,
                prefetchState = PrefetchState.Running(remaining = 8, total = 20),
            ),
        )

    @Test
    @Config(qualifiers = "en-night")
    fun epub_errorInEnglish() {
        val offline = EpubReaderUiState.Error(R.string.reader_epub_error_network)
        capture("epub_error_dark_en", offline)
    }

    private fun capture(
        name: String,
        state: EpubReaderUiState,
    ) {
        compose.setContent {
            KomrdTheme {
                EpubReaderScreen(
                    state = state,
                    server = SERVER,
                    webViewHost = NoContentHost,
                    onBack = {},
                    onRetry = {},
                    onPrevChapter = {},
                    onNextChapter = {},
                    onSelectChapter = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private object NoContentHost : EpubWebViewHost {
        override fun onScrollProgression(progression: Float) = Unit

        override fun onChapterLinkFollowed(chapterIndex: Int) = Unit

        override suspend fun loadResource(href: String): File? = null
    }

    private companion object {
        val SERVER = Server("s1", "自宅", "https://k.example", AuthMethod.ApiKey("k"))
        val MANIFEST =
            EpubManifest(
                readingOrder = List(9) { EpubChapter("c$it.xhtml", type = null, title = "第${it + 1}章 夜の手紙") },
                toc = emptyList(),
                resources = emptyList(),
                title = "夜の手紙",
                readingProgression = null,
            )
    }
}
