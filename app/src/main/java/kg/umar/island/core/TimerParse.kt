package kg.umar.island.core

data class NotifInfo(
    val pkg: String, val key: String, val showChrono: Boolean, val countDown: Boolean,
    val whenMs: Long, val title: String, val category: String?,
    val isMedia: Boolean = false,
)

/** Уведомление с хронометром → таймер. Звонок — category "call". */
fun toTimer(n: NotifInfo): Content.Timer? {
    if (!n.showChrono || n.whenMs <= 0L || n.isMedia || n.category == "transport") return null
    return Content.Timer(n.whenMs, n.countDown, false, n.title, n.pkg, isCall = n.category == "call")
}

/** Сколько показать: для обратного отсчёта — осталось, иначе прошло. Не меньше 0. */
fun timerShownMs(t: Content.Timer, nowMs: Long): Long =
    (if (t.countDown) t.baseMs - nowMs else nowMs - t.baseMs).coerceAtLeast(0L)

fun fmt(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
