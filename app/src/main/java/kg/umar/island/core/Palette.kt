package kg.umar.island.core

const val GLOW_FALLBACK = 0xFF9E9E9E.toInt()

/** Средний цвет из ярких/насыщенных пикселей. null или тёмная картинка → серый. */
fun glowColor(pixels: IntArray?): Int {
    if (pixels == null || pixels.isEmpty()) return GLOW_FALLBACK
    var r = 0L; var g = 0L; var b = 0L; var n = 0L
    for (p in pixels) {
        val pr = (p shr 16) and 0xFF; val pg = (p shr 8) and 0xFF; val pb = p and 0xFF
        val mx = maxOf(pr, pg, pb); val mn = minOf(pr, pg, pb)
        if (mx < 60 || mx - mn < 30) continue
        r += pr; g += pg; b += pb; n++
    }
    if (n * 20 < pixels.size) return GLOW_FALLBACK
    return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
}
