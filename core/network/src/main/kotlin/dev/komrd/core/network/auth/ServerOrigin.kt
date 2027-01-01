package dev.komrd.core.network.auth

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/** 認証情報を送ってよい接続先。登録したoriginと、同じホストでのhttpsへの昇格だけを許す。 */
class ServerOrigin(
    private val baseUrl: HttpUrl,
) {
    fun contains(url: HttpUrl): Boolean =
        url.host == baseUrl.host &&
            (
                (url.scheme == baseUrl.scheme && url.port == baseUrl.port) ||
                    (url.isHttps && !baseUrl.isHttps)
            )
}

/** リダイレクト先が別originなら、引き継がれた認証ヘッダーを送信前に落とす。 */
internal class StripForeignAuthInterceptor(
    private val origin: ServerOrigin,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (origin.contains(request.url)) return chain.proceed(request)
        return chain.proceed(
            request
                .newBuilder()
                .removeHeader(X_API_KEY)
                .removeHeader(X_AUTH_TOKEN)
                .removeHeader(AUTHORIZATION)
                .build(),
        )
    }
}
