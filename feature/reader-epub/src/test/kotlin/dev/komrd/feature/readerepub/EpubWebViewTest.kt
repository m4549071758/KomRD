package dev.komrd.feature.readerepub

import android.net.Uri
import android.webkit.WebResourceRequest
import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.EpubChapter
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.EpubResource
import dev.komrd.core.model.Server
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EpubWebViewTest {
    private val host = RecordingHost()
    private val webView =
        EpubWebView(
            context = RuntimeEnvironment.getApplication(),
            server = Server("s1", "Home", "https://k.example/komga", AuthMethod.ApiKey("k")),
            bookId = "b1",
            manifest =
                EpubManifest(
                    readingOrder = listOf(chapter("OEBPS/1.xhtml"), chapter("OEBPS/2.xhtml")),
                    toc = emptyList(),
                    resources = listOf(EpubResource("OEBPS/a.css", "text/css", null)),
                    title = null,
                    readingProgression = null,
                ),
            host = host,
        )

    @Test
    fun linkToAnotherChapter_isReported_andNotReloadedAfterwards() {
        webView.openChapter("OEBPS/1.xhtml", 0f)

        val handled = follow("$PREFIX/OEBPS/2.xhtml#note")
        webView.openChapter("OEBPS/2.xhtml", 0f)

        assertFalse("章への移動自体はWebViewに任せる", handled)
        assertEquals(listOf(1), host.followedChapters)
        assertEquals("$PREFIX/OEBPS/1.xhtml", shadowOf(webView).lastLoadedUrl)
    }

    @Test
    fun linkOutsideBook_opensInAnotherApp_withoutChangingChapter() {
        webView.openChapter("OEBPS/1.xhtml", 0f)

        assertTrue(follow("https://example.com/"))

        assertTrue(host.followedChapters.isEmpty())
        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Uri.parse("https://example.com/"), started.data)
    }

    @Test
    fun resources_areRequestedByNormalizedPath_withManifestType() {
        val response = webView.webViewClient.shouldInterceptRequest(webView, request("$PREFIX/OEBPS/a.css"))

        assertEquals("text/css", response?.mimeType)
        assertEquals(listOf("OEBPS/a.css"), host.requestedResources)
        assertNull(webView.webViewClient.shouldInterceptRequest(webView, request("https://example.com/a.css")))
    }

    private fun follow(url: String): Boolean = webView.webViewClient.shouldOverrideUrlLoading(webView, request(url))

    private fun chapter(href: String) = EpubChapter(href, "application/xhtml+xml", null)

    private fun request(url: String) =
        object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse(url)

            override fun isForMainFrame() = true

            override fun isRedirect() = false

            override fun hasGesture() = true

            override fun getMethod() = "GET"

            override fun getRequestHeaders(): Map<String, String> = emptyMap()
        }

    private class RecordingHost : EpubWebViewHost {
        val followedChapters = mutableListOf<Int>()
        val requestedResources = mutableListOf<String>()

        override fun onScrollProgression(progression: Float) = Unit

        override fun onChapterLinkFollowed(chapterIndex: Int) {
            followedChapters += chapterIndex
        }

        override suspend fun loadResource(href: String): File? {
            requestedResources += href
            return null
        }
    }

    private companion object {
        const val PREFIX = "https://k.example/komga/api/v1/books/b1/resource"
    }
}
