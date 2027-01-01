import dev.komrd.buildlogic.requireLibrary
import org.gradle.api.artifacts.VersionCatalogsExtension

pluginManager.apply("io.github.takahirom.roborazzi")

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
dependencies {
    add("debugImplementation", libs.requireLibrary("androidx.compose.ui.test.manifest"))
    add("testImplementation", platform(libs.requireLibrary("androidx.compose.bom")))
    add("testImplementation", libs.requireLibrary("androidx.compose.ui.test.junit4"))
    add("testImplementation", libs.requireLibrary("robolectric"))
    add("testImplementation", libs.requireLibrary("roborazzi"))
}
