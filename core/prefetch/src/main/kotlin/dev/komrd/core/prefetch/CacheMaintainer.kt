package dev.komrd.core.prefetch

import android.database.SQLException
import android.util.Log
import dev.komrd.core.cache.DisplayCacheTrimmer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** 先読みの有効・無効にかかわらず、保存済みページの保持期限と容量を守る。 */
class CacheMaintainer(
    private val scope: CoroutineScope,
    private val controller: PrefetchController,
    private val evictor: PrefetchEvictor,
    private val configFlow: Flow<PrefetchEvictionConfig>,
    private val clock: () -> Long = System::currentTimeMillis,
) : DisplayCacheTrimmer {
    @Volatile private var expiredAt = 0L

    /** アプリの起動時と、上限・保持期限の設定が変わったときに整理する。 */
    fun start() {
        scope.launch {
            configFlow.distinctUntilChanged().collect {
                evict(controller.protectedWindow ?: ProtectedWindow.NONE, expireOld = true)
            }
        }
    }

    override fun onDisplayed(
        serverId: String,
        bookId: String,
        pageNumber: Int?,
    ) {
        scope.launch {
            val window =
                controller.protectedWindow ?: ProtectedWindow(serverId, bookId, pageNumber ?: 0, emptySet())
            evict(window, expireOld = clock() - expiredAt >= EXPIRE_INTERVAL_MS)
        }
    }

    private suspend fun evict(
        window: ProtectedWindow,
        expireOld: Boolean,
    ) {
        if (expireOld) expiredAt = clock()
        try {
            evictor.evict(window, expireOld)
        } catch (e: SQLException) {
            Log.w(TAG, "Failed to trim the page cache", e)
        }
    }

    private companion object {
        const val TAG = "CacheMaintainer"
        const val EXPIRE_INTERVAL_MS = 6L * 60 * 60 * 1000
    }
}
