package dev.komrd.core.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun String.trimmedBaseUrl(): String = trimEnd('/')

/** Retrofit の `baseUrl` 用に末尾スラッシュを保証した形。解釈できないURLはnull。 */
internal fun String.retrofitBaseUrl(): HttpUrl? =
    "${trimmedBaseUrl()}/"
        .toHttpUrlOrNull()
        ?.takeIf { it.query == null && it.fragment == null && none(Char::isWhitespace) }

/** サーバの接続先として使えるURLか。 */
fun isValidBaseUrl(url: String): Boolean = url.retrofitBaseUrl() != null
