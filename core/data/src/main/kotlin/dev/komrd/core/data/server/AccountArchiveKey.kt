package dev.komrd.core.data.server

import dev.komrd.core.model.AuthMethod
import dev.komrd.core.model.Server
import java.security.MessageDigest

/** 切り替え前の利用者のデータを残すときのキー。Komgaの利用者IDは全サーバで一意。 */
internal fun userArchiveKey(userId: String): String = "user:$userId"

/** 利用者IDが分からないときのキー。同じ接続先・同じ認証情報に戻したときに見つけられる。 */
internal fun loginArchiveKey(server: Server): String {
    val identity =
        when (val auth = server.auth) {
            is AuthMethod.ApiKey -> listOf("api-key", auth.key)
            is AuthMethod.Basic -> listOf("basic", auth.username)
        }
    val login = (identity + server.baseUrl).joinToString("\n")
    val digest = MessageDigest.getInstance("SHA-256").digest(login.encodeToByteArray())
    return "login:" + digest.joinToString("") { "%02x".format(it) }
}
