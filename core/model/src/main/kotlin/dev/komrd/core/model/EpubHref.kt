package dev.komrd.core.model

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * EPUB内リソースのパス表記をそろえる。
 *
 * Komgaはmanifestでは絶対URL、positionsでは未エンコードのパスを返す。取得URL・キャッシュキー・
 * 進捗の照合で同じ文字列になるよう、`resource/`より後ろをセグメント単位でエンコードした形に統一する。
 */
object EpubHref {
    private val RESOURCE_PREFIX = Regex("""^(https?://[^/?#]+)?(/[^?#]*?)?/books/[^/?#]+/resource/""")

    /** manifest・progression・WebViewのURLなど、エンコード済みの表記から。`#`以降は保持する。 */
    fun normalize(href: String): String {
        val relative = href.replaceFirst(RESOURCE_PREFIX, "").removePrefix("/")
        val path = relative.substringBefore('#')
        val fragment = relative.removePrefix(path)
        return fromRawPath(decode(path)) + fragment
    }

    /** positionsのような、EPUB内のファイル名そのものから。 */
    fun fromRawPath(path: String): String = path.split('/').joinToString("/", transform = ::encode)

    fun withoutFragment(href: String): String = href.substringBefore('#')

    private fun encode(segment: String): String = URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    private fun decode(path: String): String =
        try {
            URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            // `%`を含む未エンコードのファイル名。
            path
        }
}
