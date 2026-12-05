package kg.umar.island.hook

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import kg.umar.island.core.Content
import kg.umar.island.core.Keys
import kg.umar.island.core.Settings
import kg.umar.island.core.resolve
import kg.umar.island.data.BatterySource
import kg.umar.island.data.MediaSource
import kg.umar.island.data.NotifSource
import kg.umar.island.data.openPkg
import kg.umar.island.data.sendPI
import kg.umar.island.ui.IslandView

@SuppressLint("StaticFieldLeak")
object IslandController {
    private val main = Handler(Looper.getMainLooper())
    lateinit var ctx: Context
    lateinit var media: MediaSource
    lateinit var battery: BatterySource
    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    var view: IslandView? = null
    var settings = Settings()
    private var dead = false
    private var screenOn = true
    private var demo: Content? = null
    private var demoUntil = 0L

    fun start(app: Application) = guard {
        ctx = app
        settings = readPrefs()
        media = MediaSource(app, ::refresh)
        battery = BatterySource(app, ::refresh)
        NotifSource.onChange = ::refresh
        val v = IslandView(app, this)
        view = v
        val w = app.getSystemService(WindowManager::class.java)
        wm = w
        val p = WindowManager.LayoutParams(
            1, 1, 2024 /* TYPE_NAVIGATION_BAR_PANEL: касания разрешены, выше статус-бара */,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            title = "HyperIsland"
        }
        lp = p
        w.addView(v, p)
        v.post { guard { v.installTouchRegion() } }
        media.start(); battery.start()
        val f = IntentFilter().apply {
            addAction(Keys.ACTION_RELOAD); addAction(Keys.ACTION_DEMO)
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
        }
        app.registerReceiver(rx, f, Context.RECEIVER_EXPORTED)
        tick.run()
        XposedBridge.log("HyperIsland started")
    }

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = guard {
            when (i.action) {
                Keys.ACTION_RELOAD -> { settings = fromIntent(i); view?.applySettings(); refresh() }
                Keys.ACTION_DEMO -> demo(i.getStringExtra("what") ?: "music")
                Intent.ACTION_SCREEN_ON -> { screenOn = true; view?.resume(); refresh() }
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; view?.pause() }
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() { if (screenOn) refresh(); main.postDelayed(this, 1000) }
    }

    fun refresh() = guard {
        val v = view ?: return@guard
        val now = SystemClock.uptimeMillis()
        val c = when {
            !settings.enabled -> Content.Idle
            demo != null && now < demoUntil -> demo!!
            else -> { demo = null; resolve(media.current(), battery.charging, NotifSource.timers.values.map { it.first }, now) }
        }
        v.setContent(c)
    }

    private fun demo(what: String) {
        val now = SystemClock.uptimeMillis()
        when (what) {
            "charge" -> { demo = null; battery.demo() }
            "full" -> { demo = null; battery.demoFull() }
            "cat" -> view?.startCat()
            "timer" -> { demo = Content.Timer(System.currentTimeMillis() + 95_000, true, false, "Таймер", "com.google.android.deskclock"); demoUntil = now + 10_000 }
            "call" -> { demo = Content.Timer(System.currentTimeMillis() - 42_000, false, false, "Мама", "com.android.dialer", isCall = true); demoUntil = now + 10_000 }
            else -> { demo = Content.Music("Демо трек — HyperIsland", "Тёма & Claude", true, 30_000, 200_000, 0xFFE0457B.toInt()); demoUntil = now + 15_000 }
        }
        refresh()
    }

    fun setWindow(w: Int, h: Int, touchable: Boolean, watchOutside: Boolean) = guard {
        val p = lp ?: return@guard
        val nt = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val newFlags = if (touchable) p.flags and nt.inv() else p.flags or nt
        if (p.width == w && p.height == h && p.flags == newFlags) return@guard
        p.width = w; p.height = h; p.flags = newFlags
        wm?.updateViewLayout(view, p)
    }

    fun openFor(c: Content) = guard {
        when (c) {
            is Content.Music -> media.openApp()
            is Content.Timer -> NotifSource.timers.values.firstOrNull { it.first == c }?.second?.let { sendPI(ctx, it) } ?: openPkg(ctx, c.pkg)
            else -> {}
        }
    }

    private fun readPrefs(): Settings = try {
        val p = XSharedPreferences("kg.umar.island", Keys.FILE)
        Settings(
            p.getBoolean(Keys.ENABLED, true), p.getBoolean(Keys.GLOW, true), p.getBoolean(Keys.JELLY, true),
            p.getBoolean(Keys.SWIPE, true), p.getBoolean(Keys.LONGPRESS, true), p.getBoolean(Keys.NIGHT, true),
            p.getBoolean(Keys.CAT, true), p.getBoolean(Keys.CONFETTI, true), p.getFloat(Keys.SCALE, 1f), p.getFloat(Keys.SPEED, 1f),
        )
    } catch (t: Throwable) { Settings() }

    private fun fromIntent(i: Intent) = Settings(
        i.getBooleanExtra(Keys.ENABLED, true), i.getBooleanExtra(Keys.GLOW, true), i.getBooleanExtra(Keys.JELLY, true),
        i.getBooleanExtra(Keys.SWIPE, true), i.getBooleanExtra(Keys.LONGPRESS, true), i.getBooleanExtra(Keys.NIGHT, true),
        i.getBooleanExtra(Keys.CAT, true), i.getBooleanExtra(Keys.CONFETTI, true),
        i.getFloatExtra(Keys.SCALE, 1f).coerceIn(0.7f, 1.4f), i.getFloatExtra(Keys.SPEED, 1f).coerceIn(0.4f, 2f),
    )

    /** Любая ошибка — убираем остров до перезапуска SystemUI, чтобы не уронить систему. */
    fun guard(block: () -> Unit) {
        if (dead) return
        try { block() } catch (t: Throwable) { die(t) }
    }

    fun die(t: Throwable) {
        XposedBridge.log("HyperIsland disabled: " + android.util.Log.getStackTraceString(t))
        dead = true
        try { view?.let { wm?.removeViewImmediate(it) } } catch (_: Throwable) {}
        view = null
    }
}
