package dev.komrd.feature.readerepub

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.komrd.core.model.EpubHref
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.Server
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

/** [EpubWebView]から画面側への通知と、リソースの取得元。 */
interface EpubWebViewHost {
    /** 章内のスクロール位置(0..1)。章を開いた直後の位置の復元では呼ばれない。 */
    fun onScrollProgression(progression: Float)

    /** 本文内のリンクで別の章へ移った。 */
    fun onChapterLinkFollowed(chapterIndex: Int)

    /** [href]は[EpubHref]で正規化済み。取得できなければnull。 */
    suspend fun loadResource(href: String): File?
}

/**
 * EPUBの章を表示するWebView。
 * スクロール位置は`evaluateJavascript`を使わずネイティブ経路で取得する(CSP script-src noneでも影響なし)。
 */
@SuppressLint("ViewConstructor")
internal class EpubWebView(
    context: Context,
    server: Server,
    bookId: String,
    private val manifest: EpubManifest,
    private val host: EpubWebViewHost,
) : WebView(context) {
    private val resourcePrefix = "${server.baseUrl.trimEnd('/')}/api/v1/books/$bookId/resource/"
    private val mimeTypes: Map<String, String?> =
        manifest.resources.associate { it.href to it.type } + manifest.readingOrder.associate { it.href to it.type }

    /** 表示を求められた章。本文内リンクで移った場合も更新する。 */
    private var requestedHref: String? = null

    /** 表示が整ってから復元する位置。 */
    private var pendingProgression = 0f

    /** 章の表示と位置の復元が済み、スクロールを読書位置とみなしてよいか。 */
    private var tracking = false

    init {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = false
        settings.allowFileAccess = false
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        webViewClient = Client()
    }

    /** [href]の章を開き、[progression]の位置を復元する。既に開いている章なら何もしない。 */
    fun openChapter(
        href: String,
        progression: Float,
    ) {
        if (href == requestedHref) return
        requestedHref = href
        pendingProgression = progression
        tracking = false
        loadUrl(resourcePrefix + href)
    }

    override fun onScrollChanged(
        l: Int,
        t: Int,
        oldl: Int,
        oldt: Int,
    ) {
        super.onScrollChanged(l, t, oldl, oldt)
        val range = scrollableRange()
        if (tracking && range > 0) host.onScrollProgression((t.toFloat() / range).coerceIn(0f, 1f))
    }

    private fun scrollableRange(): Int = computeVerticalScrollRange() - computeVerticalScrollExtent()

    private fun restorePosition() {
        // 読込中にユーザーが動かしていれば、その位置を優先する。
        if (pendingProgression > 0f && scrollY == 0) {
            scrollTo(0, (pendingProgression * scrollableRange()).roundToInt())
        }
        pendingProgression = 0f
        tracking = true
    }

    private fun hrefOf(url: Uri): String? =
        url
            .toString()
            .takeIf { it.startsWith(resourcePrefix) }
            ?.let { EpubHref.withoutFragment(EpubHref.normalize(it)) }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val href = hrefOf(request.url)
            if (request.isForMainFrame) href?.let(::followLink) ?: openExternally(request.url)
            return request.isForMainFrame && href == null
        }

        private fun followLink(href: String) {
            if (href != requestedHref) {
                val chapterIndex = manifest.readingOrder.indexOfFirst { it.href == href }
                tracking = false
                if (chapterIndex >= 0) {
                    requestedHref = href
                    pendingProgression = 0f
                    host.onChapterLinkFollowed(chapterIndex)
                }
            }
        }

        override fun onPageFinished(
            view: WebView,
            url: String,
        ) {
            // 読書順に含まれない脚注などのスクロールは、章の読書位置ではない。
            if (hrefOf(Uri.parse(url)) != requestedHref) return
            postVisualStateCallback(
                0L,
                object : VisualStateCallback() {
                    override fun onComplete(requestId: Long) = restorePosition()
                },
            )
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val href = hrefOf(request.url) ?: return null
            return WebResourceResponse(mimeTypeOf(href), null, open(href))
        }

        /** WebViewの読込用スレッドから呼ばれるため、取得を待ってよい。 */
        private fun open(href: String): InputStream =
            try {
                runBlocking { host.loadResource(href) }?.inputStream()
            } catch (_: IOException) {
                null
            } ?: ByteArray(0).inputStream()

        private fun mimeTypeOf(href: String): String =
            mimeTypes[href]
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(href.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"

        private fun openExternally(url: Uri) {
            if (url.scheme !in EXTERNAL_SCHEMES) return
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                // 開けるアプリが無ければ、章の表示をそのまま続ける。
            }
        }
    }

    private companion object {
        val EXTERNAL_SCHEMES = setOf("http", "https", "mailto")
    }
}
