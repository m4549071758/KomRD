package dev.komrd.core.cache

import dev.komrd.core.model.BookMediaProfile
import okio.Source

@Suppress("TooManyFunctions") // 保存・検索・破棄の責務集約。
interface PrefetchStore {
    /**
     * リソース実体を保存し索引へ登録/更新。同キー再取得は上書き(ファイル実体+索引)。
     * [source]は少しずつ読み出して保存する。閉じるのは呼出側の責任。
     *
     * [resourcePath]はリソース一意パス(画像系=`pageNumber.toString()`・EPUB=章href)。
     * [resourceKind]は[RESOURCE_KIND_PAGE]/[RESOURCE_KIND_HTML]/[RESOURCE_KIND_CSS]等。
     */
    @Suppress("LongParameterList")
    suspend fun put(
        serverId: String,
        bookId: String,
        resourcePath: String,
        resourceKind: String,
        variant: String,
        source: Source,
        etag: String?,
    ): PrefetchEntry

    /** 命中時はエントリを返す。`lastAccessedAt`は一定間隔でだけ更新する。未命中はnull。 */
    suspend fun get(
        serverId: String,
        bookId: String,
        resourcePath: String,
        variant: String,
    ): PrefetchEntry?

    /** 指定Bookの保存済みエントリ。最後に使ったのが古い順。 */
    suspend fun listByBook(
        serverId: String,
        bookId: String,
    ): List<PrefetchEntry>

    suspend fun listAll(): List<PrefetchEntry>

    /** [serverId]のエントリのうち、種別が[resourceKind]のもの。 */
    suspend fun listByKind(
        serverId: String,
        resourceKind: String,
    ): List<PrefetchEntry>

    /** [fetchedBefore]より前に取得したエントリを最大[limit]件。 */
    suspend fun listExpired(
        fetchedBefore: Long,
        limit: Int,
    ): List<PrefetchEntry>

    /**
     * [serverId]の[bookIds]以外のエントリを、最後に使ったのが古い順に最大[limit]件。
     * [RESOURCE_KIND_INFO]は含めない。小さく、先に消すと残ったページも圏外で開けなくなる。
     */
    suspend fun listOutside(
        serverId: String,
        bookIds: Set<String>,
        limit: Int,
    ): List<PrefetchEntry>

    /** 全サーバ合算の保持バイト数。 */
    suspend fun sumBytes(): Long

    /** エントリをファイル実体ごと削除。存在した場合true。 */
    suspend fun delete(
        serverId: String,
        bookId: String,
        resourcePath: String,
        variant: String,
    ): Boolean

    /** Book単位でファイル実体+索引を一括削除。削除件数を返す。 */
    suspend fun deleteByBook(
        serverId: String,
        bookId: String,
    ): Int

    /** Server単位でファイル実体+索引を一括削除。索引が先に消えていても実体は残さない。 */
    suspend fun deleteByServer(serverId: String): Int

    companion object {
        /** 既定のページ画像バリアント(フル解像度)。零スケール等は別variantで格納。EPUBも本variant。 */
        const val VARIANT_FULL: String = "full"
        const val VARIANT_JPEG: String = "jpeg"
        const val RESOURCE_KIND_PAGE: String = "PAGE"
        const val RESOURCE_KIND_HTML: String = "HTML"
        const val RESOURCE_KIND_CSS: String = "CSS"
        const val RESOURCE_KIND_IMAGE: String = "IMAGE"
        const val RESOURCE_KIND_FONT: String = "FONT"

        /** 圏外で本を開くための情報。 */
        const val RESOURCE_KIND_INFO: String = "INFO"
    }
}

/** ページ画像の保存キーに使うvariant。PDFはサーバ側でJPEGへ変換した画像を保存する。 */
fun pageVariantFor(mediaProfile: BookMediaProfile): String =
    when (mediaProfile) {
        BookMediaProfile.PDF -> PrefetchStore.VARIANT_JPEG
        else -> PrefetchStore.VARIANT_FULL
    }
