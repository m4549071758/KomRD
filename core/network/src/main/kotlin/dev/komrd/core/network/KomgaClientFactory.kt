package dev.komrd.core.network

import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.Server
import dev.komrd.core.model.connectsLike
import dev.komrd.core.network.api.KomgaApi
import dev.komrd.core.network.auth.BasicSessionAuthenticator
import dev.komrd.core.network.auth.InMemorySessionStore
import dev.komrd.core.network.auth.KomgaAuthInterceptor
import dev.komrd.core.network.auth.ServerOrigin
import dev.komrd.core.network.auth.SessionStore
import dev.komrd.core.network.auth.StripForeignAuthInterceptor
import dev.komrd.core.network.tls.InMemoryServerTrustStore
import dev.komrd.core.network.tls.PinnedHostnameVerifier
import dev.komrd.core.network.tls.ServerTrustStore
import dev.komrd.core.network.tls.tlsTrustConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class KomgaClientFactory(
    private val sessionStore: SessionStore = InMemorySessionStore(),
    private val trustStore: ServerTrustStore = InMemoryServerTrustStore(),
    private val okHttpClientBuilder: () -> OkHttpClient.Builder = { OkHttpClient.Builder() },
) {
    private val clients = ConcurrentHashMap<String, KomgaClient>()

    /** 接続設定が前回と違えば作り直す。更新前の[Server]を持つ呼出元が先に呼んでも、古い設定は残らない。 */
    fun clientFor(server: Server): KomgaClient =
        clients.compute(server.id) { _, current ->
            if (current != null && current.server.connectsLike(server)) {
                current
            } else {
                if (current != null) sessionStore.clearToken(server.id)
                createClient(server)
            }
        }!!

    fun invalidate(serverId: String) {
        clients.remove(serverId)
        sessionStore.clearToken(serverId)
    }

    private fun createClient(server: Server): KomgaClient {
        val baseUrl = server.baseUrl.retrofitBaseUrl()
        val okHttpClient = createOkHttpClient(server, baseUrl)
        val api =
            Retrofit
                .Builder()
                .baseUrl(baseUrl ?: UNREACHABLE_URL)
                .client(okHttpClient)
                .addConverterFactory(KomgaJson.asConverterFactory(JSON_MEDIA_TYPE.toMediaType()))
                .build()
                .create(KomgaApi::class.java)

        return KomgaClient(server = server, api = api, okHttpClient = okHttpClient)
    }

    private fun createOkHttpClient(
        server: Server,
        baseUrl: HttpUrl?,
    ): OkHttpClient {
        // 不正なURLで保存されたサーバも一覧に残るため、例外ではなく通信エラーとして返す。
        if (baseUrl == null) return okHttpClientBuilder().addInterceptor(InvalidBaseUrlInterceptor).build()
        val auth = server.auth
        val origin = ServerOrigin(baseUrl)
        val tlsTrustConfig = tlsTrustConfig(server.id, trustStore)
        return okHttpClientBuilder()
            .sslSocketFactory(tlsTrustConfig.sslSocketFactory, tlsTrustConfig.trustManager)
            .hostnameVerifier(PinnedHostnameVerifier(server.id, trustStore))
            .addInterceptor(KomgaAuthInterceptor(server.id, auth, sessionStore, origin))
            .addNetworkInterceptor(StripForeignAuthInterceptor(origin))
            .apply {
                if (auth is AuthMethod.Basic) {
                    authenticator(BasicSessionAuthenticator(server.id, auth, sessionStore, origin))
                }
            }.build()
    }
}

private object InvalidBaseUrlInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain) = throw IOException("Invalid server URL.")
}

private val UNREACHABLE_URL = "http://invalid.invalid/".toHttpUrl()

private const val JSON_MEDIA_TYPE = "application/json"
