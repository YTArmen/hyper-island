package kg.umar.island.core

/** Кривые движения. Вход — замедление (easeOut), выход — разгон (easeIn), «прыжок» — easeOutBack. */
fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
fun clamp01(t: Float) = if (t < 0f) 0f else if (t > 1f) 1f else t
fun smooth(t: Float): Float { val x = clamp01(t); return x * x * (3f - 2f * x) }
fun easeOut(t: Float): Float { val x = 1f - clamp01(t); return 1f - x * x * x }
fun easeIn(t: Float): Float { val x = clamp01(t); return x * x * x }
fun easeOutBack(t: Float): Float { val x = clamp01(t) - 1f; return 1f + 2.70158f * x * x * x + 1.70158f * x * x }

/** Появление по очереди: i-й элемент стартует чуть позже предыдущего. e — общий прогресс 0..1. */
fun stagger(e: Float, i: Int, start: Float = 0.3f, step: Float = 0.08f, span: Float = 0.46f) = smooth((e - start - i * step) / span)

/** Точка на дуге (квадратичная кривая Безье). */
fun arc(a: Float, c: Float, b: Float, t: Float): Float { val u = 1f - t; return u * u * a + 2f * u * t * c + t * t * b }

/**
 * Ищет среди кнопок плеера «лайк». Возвращает номер и состояние (null — неизвестно).
 * Яндекс Музыка: «Нравится Не выбрано» / «Нравится Выбрано», рядом «Не нравится …».
 */
fun findLike(names: List<String>): Pair<Int, Boolean?>? {
    val neg = listOf("не нрав", "dislike", "unlike", "remove", "убрать", "удалить")
    val pos = listOf("нрав", "like", "favor", "favour", "love", "heart", "избранн", "любим")
    for ((i, raw) in names.withIndex()) {
        val n = raw.lowercase()
        val isDislike = n.startsWith("не нрав") || n.contains("dislike")
        if (isDislike) continue
        if (neg.any { n.contains(it) } && !n.contains("не выбрано")) { if (n.contains("unlike") || n.contains("remove") || n.contains("убрать") || n.contains("удалить")) return i to true }
        if (pos.any { n.contains(it) }) {
            val liked = when {
                n.contains("не выбрано") || n.contains("not selected") -> false
                n.contains("выбрано") || n.contains("selected") -> true
                else -> null
            }
            return i to liked
        }
    }
    return null
}
