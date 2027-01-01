package dev.komrd.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.komrd.core.data.prefetch.PrefetchCacheRepository
import dev.komrd.core.datastore.DataStorePrefetchSettingsStore
import dev.komrd.core.datastore.DataStoreReadingDirectionStore
import dev.komrd.core.datastore.DataStoreSpreadModeStore
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.model.PrefetchCacheSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 設定の見た目(既定値)。基準画像は`src/test/screenshots`にある。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ja-w390dp-h780dp-xhdpi")
class SettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun settings_light() = capture("settings_light")

    @Test
    @Config(qualifiers = "en-night")
    fun settings_darkInEnglish() = capture("settings_dark_en")

    private fun capture(name: String) {
        val context = RuntimeEnvironment.getApplication()
        val viewModel =
            SettingsViewModel(
                context,
                DataStoreReadingDirectionStore(context),
                DataStoreSpreadModeStore(context),
                DataStorePrefetchSettingsStore(context),
                EmptyCache,
            )
        compose.setContent { KomrdTheme { SettingsRoute(viewModel = viewModel) } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private object EmptyCache : PrefetchCacheRepository {
        override fun summaries(): Flow<List<PrefetchCacheSummary>> = flowOf(emptyList())

        override suspend fun purge(
            serverId: String,
            bookId: String,
        ): Int = 0

        override suspend fun refresh() = Unit
    }
}
