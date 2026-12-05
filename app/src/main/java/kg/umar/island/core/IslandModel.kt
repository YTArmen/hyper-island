package kg.umar.island.core

sealed class Content {
    object Idle : Content()
    data class Music(
        val title: String, val artist: String, val playing: Boolean,
        val positionMs: Long, val durationMs: Long, val color: Int, val pkg: String = "",
    ) : Content()
    data class Charging(val level: Int, val untilMs: Long, val full: Boolean = false) : Content()
    data class Timer(
        val baseMs: Long, val countDown: Boolean, val paused: Boolean,
        val label: String, val pkg: String, val isCall: Boolean = false,
    ) : Content()
}

/** Приоритет: звонок/таймер > зарядка (пока не истекла) > музыка > пусто. */
fun resolve(music: Content.Music?, charging: Content.Charging?, timers: List<Content.Timer>, nowMs: Long): Content {
    timers.firstOrNull { it.isCall }?.let { return it }
    timers.firstOrNull()?.let { return it }
    if (charging != null && charging.untilMs > nowMs) return charging
    return music ?: Content.Idle
}
