package dev.komrd.core.prefetch

import java.util.BitSet

/**
 * 読む順に並べた先読み対象と、その中の現在位置。
 * 読み進めるときは位置だけを動かし、対象の一覧は作り直さない。スレッドセーフではない。
 */
internal class PrefetchQueue(
    private val targets: List<PrefetchTarget>,
    isDone: (PrefetchTarget) -> Boolean,
) {
    private val indexOf = HashMap<PrefetchTarget, Int>(targets.size * 2)

    /** まだ着手していない対象。 */
    private val waiting = BitSet(targets.size)
    private var start = 0

    init {
        targets.forEachIndexed { index, target ->
            indexOf[target] = index
            if (!isDone(target)) waiting.set(index)
        }
    }

    /** [target]まで読み進める。一覧に無いか、既に通り過ぎた位置ならfalse。 */
    fun advanceTo(target: PrefetchTarget): Boolean {
        val index = indexOf[target]
        if (index == null || index < start) return false
        waiting.clear(start, index)
        start = index
        return true
    }

    /** 現在位置から最も近い未着手の対象を取り出す。 */
    fun poll(): PrefetchTarget? {
        val index = waiting.nextSetBit(start)
        if (index < 0) return null
        waiting.clear(index)
        return targets[index]
    }

    /** 現在位置以降の未完了件数。[inFlight]のうち範囲外のものは数えない。 */
    fun remaining(inFlight: Collection<PrefetchTarget>): Int =
        waiting.cardinality() + inFlight.count { target -> (indexOf[target] ?: -1) >= start }
}
