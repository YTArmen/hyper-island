package kg.umar.island.core

object Keys {
    const val FILE = "settings"
    const val GLOW = "glow"; const val JELLY = "jelly"; const val SWIPE = "swipe"; const val LONGPRESS = "longpress"
    const val NIGHT = "night"; const val CAT = "cat"; const val CONFETTI = "confetti"; const val ENABLED = "enabled"
    const val HIDE_FG = "hidefg"; const val NOTICES = "notices"; const val BUBBLE = "bubble"; const val FLY = "fly"
    const val SCALE = "scale"; const val SPEED = "speed"
    const val ACTION_RELOAD = "kg.umar.island.RELOAD"
    const val ACTION_DEMO = "kg.umar.island.DEMO"
    val BOOLS = listOf(ENABLED, GLOW, JELLY, SWIPE, LONGPRESS, NIGHT, CAT, CONFETTI, HIDE_FG, NOTICES, BUBBLE, FLY)
}

data class Settings(
    val enabled: Boolean = true, val glow: Boolean = true, val jelly: Boolean = true, val swipe: Boolean = true,
    val longPress: Boolean = true, val night: Boolean = true, val cat: Boolean = true, val confetti: Boolean = true,
    val scale: Float = 1f, val speed: Float = 1f,
    val hideFg: Boolean = true, val notices: Boolean = true, val bubble: Boolean = true, val fly: Boolean = true,
)
