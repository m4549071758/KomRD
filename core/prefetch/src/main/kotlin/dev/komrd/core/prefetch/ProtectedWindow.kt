package dev.komrd.core.prefetch

/** 破棄してはいけない範囲。[unreadResources]はEPUBで現在の章以降のパス。 */
data class ProtectedWindow(
    val serverId: String,
    val currentBookId: String,
    val currentPageNumber: Int,
    val nextBookIds: Set<String>,
    val unreadResources: Set<String> = emptySet(),
) {
    companion object {
        /** 何も読んでいないとき。全てのエントリが破棄の候補になる。 */
        val NONE = ProtectedWindow("", "", 0, emptySet())
    }
}
