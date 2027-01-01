package dev.komrd.search

import android.app.Application
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import coil3.ColorImage
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import com.github.takahirom.roborazzi.captureRoboImage
import dev.komrd.R
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.Book
import dev.komrd.core.model.Library
import dev.komrd.core.model.Series
import dev.komrd.core.model.Server
import dev.komrd.navigation.KomrdBottomBar
import dev.komrd.navigation.SearchDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 検索と下部タブの見た目。基準画像は`src/test/screenshots`にある。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ja-w390dp-h780dp-xhdpi", application = Application::class)
class SearchScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun search_light() = capture("search_light", query = "星図")

    @Test
    @Config(qualifiers = "en-night")
    fun search_emptyDarkInEnglish() = capture("search_empty_dark_en", query = "")

    private fun capture(
        name: String,
        query: String,
    ) {
        compose.setContent { KomrdTheme { Screen(query) } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Composable
    private fun Screen(query: String) {
        val navController = rememberNavController()
        Scaffold(
            bottomBar = { KomrdBottomBar(navController) },
            contentWindowInsets = WindowInsets(0),
        ) { padding ->
            NavHost(navController, startDestination = SearchDestination, modifier = Modifier.padding(padding)) {
                composable<SearchDestination> { Search(query) }
            }
        }
    }

    @Composable
    private fun Search(query: String) =
        Scaffold(topBar = { ScreenTopBar(title = stringResource(R.string.search_title)) }) { padding ->
            SearchContent(
                state =
                    SearchUiState(
                        loading = false,
                        servers = listOf(SERVER),
                        query = query,
                        libraries = listOf(Library("l1", "s1", "コミック")),
                    ),
                series = paged(SERIES),
                books = paged(emptyList<Book>()),
                imageLoaderFor = { coverLoader() },
                onQueryChanged = {},
                onTabSelected = {},
                onSelectLibrary = {},
                onOpenSeries = {},
                onOpenBook = {},
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }

    @Composable
    private fun <T : Any> paged(items: List<T>): LazyPagingItems<T> {
        val idle = LoadState.NotLoading(endOfPaginationReached = true)
        return remember { flowOf(PagingData.from(items, LoadStates(idle, idle, idle))) }.collectAsLazyPagingItems()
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
        val SERVER = Server("s1", "自宅", "https://k.example", AuthMethod.ApiKey("k"))
        val SERIES =
            List(4) { i ->
                Series("x$i", "s1", "l1", "星図の旅人 第${i + 1}部", "https://k.example/$i", unreadCount = i * 3)
            }
    }
}
