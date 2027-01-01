package dev.komrd.core.model

/**
 * 登録された1つのKomgaインスタンス。認証情報・キャッシュ・進捗を分離する単位（CONTEXT: Server）。
 * [id] はサーバ別名前空間（キャッシュ/進捗）の安定キーとして使う不変のserverId。
 */
data class Server(
    val id: String,
    val name: String,
    val baseUrl: String,
    val auth: AuthMethod,
    /** しおりと未送信の進捗を、同じサーバの別の利用者と分けるキー。保存時に決まる。 */
    val accountKey: String = "",
)

sealed interface AuthMethod {
    /** APIキー: `X-API-Key` を毎リクエスト付与（ステートレス）。 */
    data class ApiKey(
        val key: String,
    ) : AuthMethod {
        override fun toString(): String = "ApiKey(key=••••)"
    }

    /** Basic: 初回認証で `X-Auth-Token` セッションを取得し再利用。 */
    data class Basic(
        val username: String,
        val password: String,
    ) : AuthMethod {
        override fun toString(): String = "Basic(username=$username, password=••••)"
    }
}

/** 通信クライアントを共有できるか。表示名の違いは無視する。 */
fun Server.connectsLike(other: Server): Boolean = baseUrl == other.baseUrl && auth == other.auth

/** 通信せずに、同じ接続先の同じ利用者と分かるか。Basic認証のパスワード変更は同じ利用者とみなす。 */
fun Server.hasSameAccountAs(other: Server): Boolean {
    val mine = auth
    val theirs = other.auth
    val sameUser =
        if (mine is AuthMethod.Basic && theirs is AuthMethod.Basic) mine.username == theirs.username else mine == theirs
    return sameUser && baseUrl == other.baseUrl
}
