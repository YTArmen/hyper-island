package kg.umar.island.core

import kotlin.math.abs

/** Пружина с недодемпфированием — даёт «желе» (лёгкий перелёт). */
class Spring(var stiffness: Float = 380f, var damping: Float = 0.62f, initial: Float = 0f) {
    var value = initial
    var target = initial
    var velocity = 0f

    /** @return true, пока движется */
    fun step(dtSec: Float): Boolean {
        var left = dtSec
        while (left > 0f) {
            val dt = minOf(left, 1f / 240f)
            val c = 2f * damping * kotlin.math.sqrt(stiffness)
            val a = -stiffness * (value - target) - c * velocity
            velocity += a * dt
            value += velocity * dt
            left -= dt
        }
        val moving = abs(value - target) > 0.001f || abs(velocity) > 0.01f
        if (!moving) { value = target; velocity = 0f }
        return moving
    }

    fun snap(v: Float) { value = v; target = v; velocity = 0f }
}
