package kg.umar.island.core

fun isNight(hour: Int, from: Int = 0, to: Int = 7): Boolean =
    if (from <= to) hour in from until to else hour >= from || hour < to
