package kg.umar.island.core

data class NotifInfo(
    val pkg: String, val key: String, val showChrono: Boolean, val countDown: Boolean,
    val whenMs: Long, val title: String, val category: String?,
    val isMedia: Boolean = false,
    val ongoing: Boolean = false, val text: String = "",
    val progress: Int = 0, val progressMax: Int = 0, val indeterminate: Boolean = false,
    val isMessage: Boolean = false, val isGroupSummary: Boolean = false,
)

/** Уведомление с хронометром → таймер. Звонок — category "call". */
fun toTimer(n: NotifInfo): Content.Timer? {
    if (!n.showChrono || n.whenMs <= 0L || n.isMedia || n.category == "transport") return null
    return Content.Timer(n.whenMs, n.countDown, false, n.title, n.pkg, isCall = n.category == "call", key = n.key)
}

/** Уведомление с настоящей полоской прогресса → загрузка. */
fun toProgress(n: NotifInfo): Content.Progress? {
    if (n.isMedia || n.progressMax <= 0 || n.indeterminate) return null
    return Content.Progress(n.pkg, n.title, n.text, (n.progress * 100L / n.progressMax).toInt().coerceIn(0, 100), n.key)
}

/** Навигатор или входящий звонок (ещё без счётчика времени). */
fun toLive(n: NotifInfo): Content.Live? {
    if (n.isMedia || !n.ongoing || n.title.isBlank()) return null
    return when (n.category) {
        "navigation" -> Content.Live(n.pkg, n.title, n.text, n.key)
        "call" -> Content.Live(n.pkg, n.title, n.text, n.key, isCall = true)
        else -> null
    }
}

fun toSteady(n: NotifInfo): Content? = toTimer(n) ?: toProgress(n) ?: toLive(n)

/** Новое сообщение → всплывашка на 4 секунды. */
fun toMessage(n: NotifInfo, nowMs: Long): Content.Notice? {
    if (!n.isMessage || n.ongoing || n.isGroupSummary || n.isMedia || n.title.isBlank()) return null
    return Content.Notice(Content.Notice.Kind.MSG, n.pkg, n.title, n.text, nowMs + 4000)
}

/** Сколько показать: для обратного отсчёта — осталось, иначе прошло. Не меньше 0. */
fun timerShownMs(t: Content.Timer, nowMs: Long): Long =
    (if (t.countDown) t.baseMs - nowMs else nowMs - t.baseMs).coerceAtLeast(0L)

fun fmt(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
