package kg.umar.island.core

class TapCounter(private val n: Int = 5, private val windowMs: Long = 1500) {
    private val taps = ArrayDeque<Long>()
    /** @return true, когда набрано n тапов за окно (счётчик сбрасывается) */
    fun tap(nowMs: Long): Boolean {
        taps.addLast(nowMs)
        while (taps.isNotEmpty() && nowMs - taps.first() > windowMs) taps.removeFirst()
        if (taps.size >= n) { taps.clear(); return true }
        return false
    }
}
