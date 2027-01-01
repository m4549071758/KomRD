package dev.komrd.core.cache

/** 通常表示で保存したページも容量制限の対象にするための通知先。 */
fun interface DisplayCacheTrimmer {
    fun onDisplayed(
        serverId: String,
        bookId: String,
        pageNumber: Int?,
    )
}

/** 指定サーバの先読みを止め、書き込みが終わるまで待つ。 */
fun interface ServerPrefetchStopper {
    suspend fun stopFor(serverId: String)
}
