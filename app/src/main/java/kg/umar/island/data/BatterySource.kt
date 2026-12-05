package kg.umar.island.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import kg.umar.island.core.Content

class BatterySource(private val ctx: Context, private val onChange: () -> Unit) {
    var charging: Content.Charging? = null; private set
    var level = 0; private set
    var plugged = false; private set
    private var inited = false

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pl = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val now = SystemClock.uptimeMillis()
            if (inited) {
                if (pl && !plugged) charging = Content.Charging(lvl, now + 3000)
                else if (pl && lvl >= 100 && level < 100) charging = Content.Charging(100, now + 4000, full = true)
                else if (!pl && plugged) charging = null
                else charging = charging?.copy(level = lvl)
            }
            inited = true; level = lvl; plugged = pl
            onChange()
        }
    }

    fun start() { ctx.registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
    fun demo() { charging = Content.Charging(level.coerceAtLeast(1), SystemClock.uptimeMillis() + 3000); onChange() }
    fun demoFull() { charging = Content.Charging(100, SystemClock.uptimeMillis() + 4000, full = true); onChange() }
}
