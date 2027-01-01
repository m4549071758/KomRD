package dev.komrd.feature.server

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.Server
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** サーバ一覧の見た目。基準画像は`src/test/screenshots`にある。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ja-w390dp-h780dp-xhdpi")
class ServerScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun servers_light() = capture("servers_light")

    @Test
    @Config(qualifiers = "+night")
    fun servers_dark() = capture("servers_dark")

    private fun capture(name: String) {
        compose.setContent {
            KomrdTheme {
                ServerScreenScaffold(
                    state = ServerUiState(loading = false, servers = SERVERS, activeServerId = "s1"),
                    onBack = {},
                    onAdd = {},
                    onEdit = {},
                    onDelete = {},
                    onSelectActive = {},
                    onVerifyConnection = {},
                    isCertificatePinned = { false },
                    onUnpinCertificate = {},
                    onOpenSettings = {},
                    onDismissConnectionTest = {},
                    onConfirmPin = {},
                    onCancelPin = {},
                    onFormNameChange = {},
                    onFormUrlChange = {},
                    onFormAuthChange = {},
                    onFormApiKeyChange = {},
                    onFormUsernameChange = {},
                    onFormPasswordChange = {},
                    onSaveForm = {},
                    onCancelForm = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private companion object {
        val SERVERS =
            listOf(
                ServerRow(Server("s1", "自宅", "https://komga.example", AuthMethod.ApiKey("k")), isActive = true),
                ServerRow(Server("s2", "実家", "http://192.168.1.10", AuthMethod.Basic("u", "p")), isActive = false),
            )
    }
}
