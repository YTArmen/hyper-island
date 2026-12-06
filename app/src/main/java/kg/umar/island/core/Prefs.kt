package kg.umar.island.core

object Keys {
    const val FILE = "settings"
    const val GLOW = "glow"; const val JELLY = "jelly"; const val SWIPE = "swipe"; const val LONGPRESS = "longpress"
    const val NIGHT = "night"; const val CAT = "cat"; const val CONFETTI = "confetti"; const val ENABLED = "enabled"
    const val HIDE_FG = "hidefg"; const val NOTICES = "notices"; const val BUBBLE = "bubble"; const val FLY = "fly"
    const val SCALE = "scale"; const val SPEED = "speed"
    // тонкая подгонка, в пикселях
    const val OFF_X = "offx"; const val OFF_Y = "offy"; const val ADD_W = "addw"; const val ADD_H = "addh"
    val TUNE = listOf(OFF_X, OFF_Y, ADD_W, ADD_H)
    const val ACTION_RELOAD = "kg.umar.island.RELOAD"
    const val ACTION_DEMO = "kg.umar.island.DEMO"
    const val ACTION_STATE = "kg.umar.island.STATE"            // SystemUI → лаунчер: какие программы «живут» в острове и где он
    const val ACTION_LAUNCHER = "kg.umar.island.LAUNCHER"      // лаунчер → SystemUI: «я умею сворачивать окно в остров»
    const val LAUNCHER_PKG = "com.android.launcher3"
    val BOOLS = listOf(ENABLED, GLOW, JELLY, SWIPE, LONGPRESS, NIGHT, CAT, CONFETTI, HIDE_FG, NOTICES, BUBBLE, FLY)
}

data class Settings(
    val enabled: Boolean = true, val glow: Boolean = true, val jelly: Boolean = true, val swipe: Boolean = true,
    val longPress: Boolean = true, val night: Boolean = true, val cat: Boolean = true, val confetti: Boolean = true,
    val scale: Float = 1f, val speed: Float = 1f,
    val hideFg: Boolean = true, val notices: Boolean = true, val bubble: Boolean = true, val fly: Boolean = true,
    val offX: Float = 0f, val offY: Float = 0f, val addW: Float = 0f, val addH: Float = 0f,
)