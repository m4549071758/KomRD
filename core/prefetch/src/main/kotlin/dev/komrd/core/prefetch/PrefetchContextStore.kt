package dev.komrd.core.prefetch

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.komrd.core.model.NextBook
import dev.komrd.core.model.toBookMediaProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.prefetchContextDataStore by preferencesDataStore(name = "komrd_prefetch_context")

data class PrefetchContext(
    val serverId: String,
    val bookId: String,
    val currentPage: Int,
    val nextBooks: List<NextBook>,
    /** 読んでいた利用者。[dev.komrd.core.model.Server.accountKey]。 */
    val accountKey: String = "",
)

/**
 * [PrefetchContext]の永続化抽象。実装=[DataStorePrefetchContextStore]（Preferences DataStore）。
 * DIは [di.PrefetchModule] で @Singleton 提供予定。
 */
interface PrefetchContextStore {
    /** 永続化された実行文脈。未保存時は null。 */
    val prefetchContext: Flow<PrefetchContext?>

    suspend fun save(ctx: PrefetchContext)

    suspend fun clear()
}

/** Preferences DataStoreによる実装。既存DataStoreパターン（[PrefetchSettingsStore]等）に準拠。 */
class DataStorePrefetchContextStore(
    private val context: Context,
) : PrefetchContextStore {
    override val prefetchContext: Flow<PrefetchContext?> =
        context.prefetchContextDataStore.data.map { prefs ->
            val serverId = prefs[KEY_SERVER_ID] ?: return@map null
            val bookId = prefs[KEY_BOOK_ID] ?: return@map null
            PrefetchContext(
                serverId = serverId,
                bookId = bookId,
                currentPage = prefs[KEY_CURRENT_PAGE] ?: 0,
                nextBooks = decodeNextBooks(prefs[KEY_NEXT_BOOKS].orEmpty()),
                accountKey = prefs[KEY_ACCOUNT].orEmpty(),
            )
        }

    override suspend fun save(ctx: PrefetchContext) {
        context.prefetchContextDataStore.edit { prefs ->
            prefs[KEY_SERVER_ID] = ctx.serverId
            prefs[KEY_BOOK_ID] = ctx.bookId
            prefs[KEY_CURRENT_PAGE] = ctx.currentPage
            prefs[KEY_NEXT_BOOKS] = encodeNextBooks(ctx.nextBooks)
            prefs[KEY_ACCOUNT] = ctx.accountKey
        }
    }

    override suspend fun clear() {
        context.prefetchContextDataStore.edit { it.clear() }
    }

    companion object {
        private val KEY_SERVER_ID = stringPreferencesKey("server_id")
        private val KEY_BOOK_ID = stringPreferencesKey("book_id")
        private val KEY_CURRENT_PAGE = intPreferencesKey("current_page")
        private val KEY_NEXT_BOOKS = stringPreferencesKey("next_books")
        private val KEY_ACCOUNT = stringPreferencesKey("account_key")

        /** 1行1冊の`pagesCount:mediaProfile:bookId`。 */
        private fun encodeNextBooks(books: List<NextBook>): String {
            val lines = books.map { "${it.pagesCount}:${it.mediaProfile.name}:${it.bookId}" }
            return lines.joinToString("\n")
        }

        private fun decodeNextBooks(value: String): List<NextBook> {
            val lines = value.lines().filter { it.isNotEmpty() }
            return lines.map(::decodeNextBook)
        }

        /** `mediaProfile`を持たない旧形式`pagesCount:bookId`は画像として読む。 */
        private fun decodeNextBook(line: String): NextBook {
            val fields = line.split(':', limit = 3)
            return NextBook(
                bookId = fields.last(),
                pagesCount = fields.first().toInt(),
                mediaProfile = fields.getOrNull(1).takeIf { fields.size == 3 }.toBookMediaProfile(),
            )
        }
    }
}
