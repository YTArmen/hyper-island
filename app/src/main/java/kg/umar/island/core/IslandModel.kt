package kg.umar.island.core

sealed class Content {
    open val pkg: String get() = ""

    object Idle : Content()
    data class Music(
        val title: String, val artist: String, val playing: Boolean,
        val positionMs: Long, val durationMs: Long, val color: Int, override val pkg: String = "",
        /** null — приложение не умеет (кнопку не показываем). */
        val liked: Boolean? = null, val shuffle: Boolean? = null,
    ) : Content()
    data class Charging(val level: Int, val untilMs: Long, val full: Boolean = false) : Content()
    data class Timer(
        val baseMs: Long, val countDown: Boolean, val paused: Boolean,
        val label: String, override val pkg: String, val isCall: Boolean = false, val key: String = "",
    ) : Content()
    /** Загрузка/копирование: уведомление с полоской прогресса. */
    data class Progress(override val pkg: String, val title: String, val text: String, val percent: Int, val key: String) : Content()
    /** Живое уведомление без таймера: навигатор, входящий звонок. */
    data class Live(override val pkg: String, val title: String, val text: String, val key: String, val isCall: Boolean = false) : Content()
    /** Короткая всплывашка: сообщение, наушники, режим звука, «готово». */
    data class Notice(val kind: Kind, override val pkg: String, val title: String, val text: String, val untilMs: Long) : Content() {
        enum class Kind { MSG, BT, RINGER, DONE }
        val big get() = kind == Kind.MSG || kind == Kind.BT
    }
}

/** Ключ «места»: одно и то же содержимое при обновлении данных не считается новым. */
fun slotKey(c: Content): String = when (c) {
    is Content.Idle -> "idle"
    is Content.Music -> "music"
    is Content.Charging -> "charge"
    is Content.Timer -> "n:" + c.key
    is Content.Progress -> "n:" + c.key
    is Content.Live -> "n:" + c.key
    is Content.Notice -> "notice:" + c.kind + c.pkg + c.title
}

/**
 * Всё, что сейчас есть, по важности: первое — в острове, второе — в пузырьке рядом.
 * всплывашка > звонок > таймер > зарядка (пока не истекла) > загрузка > навигатор > музыка.
 * pinned — то, что пользователь сам вытащил вперёд (тап по пузырьку).
 */
fun resolveAll(
    music: Content.Music?, charging: Content.Charging?, lives: List<Content>,
    notice: Content.Notice?, nowMs: Long, pinned: String? = null,
): List<Content> {
    fun rank(c: Content) = when (c) { is Content.Timer -> 0; is Content.Progress -> 1; is Content.Live -> 2; else -> 3 }
    val calls = lives.filter { (it is Content.Timer && it.isCall) || (it is Content.Live && it.isCall) }
    var steady = (lives - calls.toSet()).sortedBy(::rank) + listOfNotNull(music)
    if (pinned != null) steady.firstOrNull { slotKey(it) == pinned }?.let { p -> steady = listOf(p) + (steady - p) }
    val ch = charging?.takeIf { it.untilMs > nowMs }
    val out = ArrayList<Content>()
    notice?.takeIf { it.untilMs > nowMs }?.let(out::add)
    out += calls
    if (steady.firstOrNull() is Content.Timer) { out += steady.first(); ch?.let(out::add); out += steady.drop(1) }
    else { ch?.let(out::add); out += steady }
    return out
}

fun resolve(music: Content.Music?, charging: Content.Charging?, timers: List<Content.Timer>, nowMs: Long): Content =
    resolveAll(music, charging, timers, null, nowMs).firstOrNull() ?: Content.Idle
