package dev.komrd.core.prefetch

interface PrefetchEvictor {
    /**
     * 容量の上限を超えた分を破棄する。[expireOld]なら保持期限を過ぎたものも破棄する。
     * @return [window]だけで上限を超えていて、これ以上減らせない場合true。
     */
    suspend fun evict(
        window: ProtectedWindow,
        expireOld: Boolean = false,
    ): Boolean
}

/** 何も破棄しない既定実装。Controller単体テスト等で破棄未関与を維持。 */
object NoOpPrefetchEvictor : PrefetchEvictor {
    override suspend fun evict(
        window: ProtectedWindow,
        expireOld: Boolean,
    ): Boolean = false
}
