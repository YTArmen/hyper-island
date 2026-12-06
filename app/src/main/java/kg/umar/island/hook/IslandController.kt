package kg.umar.island.hook

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.app.KeyguardManager
import android.app.PendingIntent
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.AudioManager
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
import kg.umar.island.core.resolveAll
import kg.umar.island.data.Act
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

    private var notice: Content.Notice? = null
    private var noticeOpen: PendingIntent? = null
    private var pinned: String? = null
    private var realFg: String? = null
    private var fgOverride: String? = null
    private var lastRinger = -1
    private var demo: List<Content>? = null
    private var demoUntil = 0L
    private val icons = HashMap<String, Bitmap?>()
    private const val DEMO_PKG = "demo.app"
    /** Лаунчер сам сворачивает окно программы в остров — свою «карточку» тогда не рисуем. */
    var launcherHooked = false; private set
    private var lastState = "-"

    fun start(app: Application) = guard {
        ctx = app
        settings = readPrefs()
        media = MediaSource(app, ::refresh)
        battery = BatterySource(app, ::refresh)
        NotifSource.onChange = ::refresh
        NotifSource.onNotice = ::postNotice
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
        try { WindowManager.LayoutParams::class.java.getMethod("setTrustedOverlay").invoke(p) } catch (_: Throwable) {}
        lp = p
        w.addView(v, p)
        v.post { guard { v.installTouchRegion() } }
        media.start(); battery.start()
        lastRinger = try { app.getSystemService(AudioManager::class.java).ringerMode } catch (t: Throwable) { -1 }
        val f = IntentFilter().apply {
            addAction(Keys.ACTION_RELOAD); addAction(Keys.ACTION_DEMO); addAction(Keys.ACTION_LAUNCHER)
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(rx, f)
        tick.run(); fgPoll.run(); watchTasks(app)
        XposedBridge.log("HyperIsland started")
    }

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = guard {
            when (i.action) {
                Keys.ACTION_RELOAD -> { settings = fromIntent(i); view?.applySettings(); refresh() }
                Keys.ACTION_DEMO -> demo(i.getStringExtra("what") ?: "music")
                Keys.ACTION_LAUNCHER -> { launcherHooked = true; if (i.getBooleanExtra("first", false)) { lastState = ""; refresh() } }
                Intent.ACTION_SCREEN_ON -> { screenOn = true; view?.resume(); refresh() }
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; view?.pause() }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> ringer(i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1))
                BluetoothDevice.ACTION_ACL_CONNECTED -> bluetooth(i, true)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> bluetooth(i, false)
            }
        }
    }

    private fun ringer(mode: Int) {
        if (mode < 0 || mode == lastRinger) return
        val first = lastRinger < 0
        lastRinger = mode
        if (first) return
        val title = when (mode) { AudioManager.RINGER_MODE_SILENT -> "Тихо"; AudioManager.RINGER_MODE_VIBRATE -> "Вибро"; else -> "Звук" }
        postNotice(Content.Notice(Content.Notice.Kind.RINGER, "", title, "", SystemClock.uptimeMillis() + 2200), null)
    }

    @SuppressLint("MissingPermission")
    private fun bluetooth(i: Intent, on: Boolean) {
        try {
            @Suppress("DEPRECATION")
            val dev = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            if (dev.bluetoothClass?.majorDeviceClass != BluetoothClass.Device.Major.AUDIO_VIDEO) return
            val name = (dev.alias ?: dev.name ?: "Наушники").toString()
            postNotice(Content.Notice(Content.Notice.Kind.BT, "", name, if (on) "Подключено" else "Отключено", SystemClock.uptimeMillis() + 3000), null)
        } catch (t: Throwable) { }
    }

    private fun postNotice(n: Content.Notice, open: PendingIntent?) = guard {
        if (!settings.notices) return@guard
        if (n.kind == Content.Notice.Kind.MSG) {
            if (n.pkg == fg()) return@guard
            // на заблокированном экране текст сообщений не показываем
            if (try { ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked } catch (t: Throwable) { false }) return@guard
        }
        notice = n; noticeOpen = open
        refresh()
        main.postDelayed({ refresh() }, (n.untilMs - SystemClock.uptimeMillis()).coerceAtLeast(0) + 30)
    }

    fun holdNotice() {
        val until = SystemClock.uptimeMillis() + 4000
        notice = notice?.copy(untilMs = until)
        demo?.let { d -> if (d.any { it is Content.Notice }) { demo = d.map { if (it is Content.Notice) it.copy(untilMs = until) else it }; demoUntil = maxOf(demoUntil, until + 500) } }
        main.postDelayed({ refresh() }, 4030)
    }
    fun dismissNotice() { notice = null; noticeOpen = null; demo = demo?.filter { it !is Content.Notice }; refresh() }
    fun openNotice() { noticeOpen?.let { sendPI(ctx, it) } ?: notice?.pkg?.takeIf { it.isNotEmpty() }?.let { openPkg(ctx, it) }; dismissNotice() }

    private val tick = object : Runnable {
        override fun run() { if (screenOn) refresh(); main.postDelayed(this, 1000) }
    }

    /** Какое приложение сейчас на экране: когда оно открыто, остров про него прячется. */
    private val fgPoll = object : Runnable {
        override fun run() { checkFg(); main.postDelayed(this, 300) }
    }

    private fun checkFg() {
        if (!screenOn || dead) return
        val top = try {
            @Suppress("DEPRECATION")
            ctx.getSystemService(ActivityManager::class.java).getRunningTasks(1).firstOrNull()?.topActivity?.packageName
        } catch (t: Throwable) { null }
        if (top != realFg) { realFg = top; refresh() }
    }

    /** Мгновенно узнаём о смене программы (не дожидаясь опроса) — системный слушатель стека задач. */
    private var taskListener: Any? = null
    private fun watchTasks(app: Application) {
        try {
            val l = object : android.app.TaskStackListener() {
                override fun onTaskStackChanged() { main.post { guard { checkFg() } }; main.postDelayed({ guard { checkFg() } }, 120) }
            }
            taskListener = l
            val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
            atm.javaClass.methods.first { it.name == "registerTaskStackListener" }.invoke(atm, l)
            XposedBridge.log("HyperIsland: task listener on")
        } catch (t: Throwable) { XposedBridge.log("HyperIsland: task listener off: $t") }
    }

    private fun fg(): String? = fgOverride ?: realFg

    private fun landscape(): Boolean = try {
        ctx.getSystemService(DisplayManager::class.java).getDisplay(0).rotation != 0
    } catch (t: Throwable) { false }

    fun refresh() = guard {
        val v = view ?: return@guard
        val now = SystemClock.uptimeMillis()
        if (notice?.let { it.untilMs <= now } == true) { notice = null; noticeOpen = null }
        val all: List<Content> = when {
            !settings.enabled || landscape() -> emptyList()
            demo != null && now < demoUntil -> demo!!.filter { it !is Content.Notice || it.untilMs > now }
            else -> {
                demo = null; fgOverride = null
                resolveAll(media.current(), battery.charging, NotifSource.live.values.map { it.content }, notice, now, pinned)
            }
        }
        tellLauncher(v, all)
        val top = fg()
        val shown = if (settings.hideFg && top != null) all.filter { it.pkg.isEmpty() || it.pkg != top } else all
        v.setContents(shown, top)
    }

    private fun tellLauncher(v: IslandView, all: List<Content>) {
        val pkgs = if (settings.fly) all.map { it.pkg }.filter { it.isNotEmpty() }.distinct().sorted() else emptyList()
        val a = v.anchor()
        val state = pkgs.joinToString(",") + "|" + a.joinToString(",")
        if (state == lastState) return
        lastState = state
        try {
            ctx.sendBroadcast(Intent(Keys.ACTION_STATE).setPackage(Keys.LAUNCHER_PKG)
                .putExtra("pkgs", pkgs.toTypedArray()).putExtra("cx", a[0]).putExtra("cy", a[1]).putExtra("size", a[2]))
        } catch (t: Throwable) { }
    }

    private fun demoMusic() = Content.Music("Демо трек — HyperIsland", "Тёма & Claude", true, 30_000, 200_000, 0xFFE0457B.toInt(), DEMO_PKG, liked = false, shuffle = false)
    private fun demoTimer() = Content.Timer(System.currentTimeMillis() + 95_000, true, false, "Таймер", "com.google.android.deskclock", key = "demo-timer")

    private fun demo(what: String) {
        val now = SystemClock.uptimeMillis()
        fgOverride = null
        fun show(ms: Long, vararg c: Content) { demo = c.toList(); demoUntil = now + ms }
        when (what) {
            "charge" -> { demo = null; battery.demo() }
            "full" -> { demo = null; battery.demoFull() }
            "cat" -> view?.startCat()
            "timer" -> show(12_000, demoTimer())
            "call" -> show(12_000, Content.Timer(System.currentTimeMillis() - 42_000, false, false, "Мама", "com.android.dialer", isCall = true, key = "demo-call"))
            "two" -> show(15_000, demoTimer(), demoMusic())
            "progress" -> show(12_000, Content.Progress("com.android.vending", "Обновление Telegram", "45 МБ из 100 МБ", 45, "demo-dl"))
            "nav" -> show(12_000, Content.Live("ru.dublgis.dgismobile", "200 м", "Поверните направо на ул. Киевская", "demo-nav"))
            "msg" -> show(5_000, Content.Notice(Content.Notice.Kind.MSG, "org.telegram.messenger", "Друг", "Привет! Как остров, работает?", now + 4000))
            "bt" -> show(4_000, Content.Notice(Content.Notice.Kind.BT, "", "CMF Buds", "Подключено", now + 3000))
            "silent" -> show(3_000, Content.Notice(Content.Notice.Kind.RINGER, "", "Тихо", "", now + 2200))
            "incoming" -> show(12_000, Content.Live("com.android.dialer", "Мама", "Входящий звонок", "demo-in", isCall = true))
            "done" -> show(3_500, Content.Notice(Content.Notice.Kind.DONE, "com.android.vending", "Готово", "Обновление Telegram", now + 2500))
            // «открыл программу → закрыл программу»: логотип улетает из острова и возвращается
            "fly" -> {
                show(12_000, demoMusic())
                main.postDelayed({ fgOverride = DEMO_PKG; refresh() }, 2500)
                main.postDelayed({ fgOverride = null; refresh() }, 5000)
            }
            else -> show(15_000, demoMusic())
        }
        refresh()
    }

    fun setWindow(w: Int, h: Int, touchable: Boolean) = guard {
        val p = lp ?: return@guard
        val nt = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val newFlags = if (touchable) p.flags and nt.inv() else p.flags or nt
        if (p.width == w && p.height == h && p.flags == newFlags) return@guard
        p.width = w; p.height = h; p.flags = newFlags
        wm?.updateViewLayout(view, p)
    }

    private fun entryOf(c: Content) = when (c) {
        is Content.Timer -> NotifSource.live[c.key]; is Content.Progress -> NotifSource.live[c.key]; is Content.Live -> NotifSource.live[c.key]
        else -> null
    }

    /**
     * Кнопки под карточкой. Для звонка всегда одни и те же: идёт разговор — «Динамик» и «Завершить»,
     * входящий — «Отклонить» и «Ответить». Берём кнопки из уведомления звонилки, а если их там нет — системный способ.
     */
    fun actsFor(c: Content): List<Act> {
        val base = entryOf(c)?.acts ?: emptyList()
        val ongoing = c is Content.Timer && c.isCall
        val incoming = c is Content.Live && c.isCall
        if (!ongoing && !incoming) return base.filter { it.tone != 3 }.take(2)
        fun pi(tone: Int) = base.firstOrNull { it.tone == tone }?.pi
        return if (incoming) listOf(
            Act("Отклонить", pi(1), 1) { telecom { it.endCall() } },
            Act("Ответить", pi(2), 2) { telecom { it.acceptRingingCall() } },
        ) else listOf(
            Act("Динамик", pi(3), 3) { toggleSpeaker() },
            Act("Завершить", pi(1), 1) { telecom { it.endCall() } },
        )
    }

    fun runAct(a: Act) = guard {
        val p = a.pi
        if (p != null) sendPI(ctx, p) else a.run?.invoke()
        main.postDelayed({ refresh() }, 350)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun telecom(f: (android.telecom.TelecomManager) -> Unit) {
        try { f(ctx.getSystemService(android.telecom.TelecomManager::class.java)) } catch (t: Throwable) { XposedBridge.log("HyperIsland telecom: $t") }
    }

    @Suppress("DEPRECATION")
    fun speakerOn(): Boolean = try { ctx.getSystemService(AudioManager::class.java).isSpeakerphoneOn } catch (t: Throwable) { false }

    @Suppress("DEPRECATION")
    private fun toggleSpeaker() {
        try { val am = ctx.getSystemService(AudioManager::class.java); am.isSpeakerphoneOn = !am.isSpeakerphoneOn } catch (t: Throwable) { XposedBridge.log("HyperIsland speaker: $t") }
    }

    fun openFor(c: Content) = guard {
        when (c) {
            is Content.Music -> media.openApp()
            is Content.Notice -> openNotice()
            else -> entryOf(c)?.open?.let { sendPI(ctx, it) } ?: c.pkg.takeIf { it.isNotEmpty() }?.let { openPkg(ctx, it) }
        }
    }

    /** Тап по пузырьку: вытащить это содержимое в остров. */
    fun pin(key: String) { pinned = key; demo?.let { d -> d.firstOrNull { kg.umar.island.core.slotKey(it) == key }?.let { p -> demo = listOf(p) + (d - p) } }; refresh() }

    fun toggleLike() = guard {
        val d = demo
        if (d != null) { demo = d.map { if (it is Content.Music) it.copy(liked = it.liked != true) else it }; refresh() } else media.toggleLike()
    }

    fun toggleShuffle() = guard {
        val d = demo
        if (d != null) { demo = d.map { if (it is Content.Music) it.copy(shuffle = it.shuffle != true) else it }; refresh() } else media.toggleShuffle()
    }

    /** Значок приложения (логотип) — для загрузок, навигатора, сообщений. */
    fun icon(pkg: String): Bitmap? {
        if (pkg.isEmpty()) return null
        if (!icons.containsKey(pkg)) icons[pkg] = try {
            val dr = ctx.packageManager.getApplicationIcon(pkg)
            val b = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
            dr.setBounds(0, 0, 144, 144); dr.draw(Canvas(b)); b
        } catch (t: Throwable) { null }
        return icons[pkg]
    }

    private fun readPrefs(): Settings = try {
        val p = XSharedPreferences("kg.umar.island", Keys.FILE)
        fun b(k: String) = p.getBoolean(k, true)
        Settings(
            b(Keys.ENABLED), b(Keys.GLOW), b(Keys.JELLY), b(Keys.SWIPE), b(Keys.LONGPRESS), b(Keys.NIGHT), b(Keys.CAT), b(Keys.CONFETTI),
            p.getFloat(Keys.SCALE, 1f), p.getFloat(Keys.SPEED, 1f),
            b(Keys.HIDE_FG), b(Keys.NOTICES), b(Keys.BUBBLE), b(Keys.FLY),
            p.getFloat(Keys.OFF_X, 0f), p.getFloat(Keys.OFF_Y, 0f), p.getFloat(Keys.ADD_W, 0f), p.getFloat(Keys.ADD_H, 0f),
        )
    } catch (t: Throwable) { Settings() }

    private fun fromIntent(i: Intent): Settings {
        fun b(k: String) = i.getBooleanExtra(k, true)
        return Settings(
            b(Keys.ENABLED), b(Keys.GLOW), b(Keys.JELLY), b(Keys.SWIPE), b(Keys.LONGPRESS), b(Keys.NIGHT), b(Keys.CAT), b(Keys.CONFETTI),
            i.getFloatExtra(Keys.SCALE, 1f).coerceIn(0.7f, 1.4f), i.getFloatExtra(Keys.SPEED, 1f).coerceIn(0.4f, 2f),
            b(Keys.HIDE_FG), b(Keys.NOTICES), b(Keys.BUBBLE), b(Keys.FLY),
            i.getFloatExtra(Keys.OFF_X, 0f).coerceIn(-300f, 300f), i.getFloatExtra(Keys.OFF_Y, 0f).coerceIn(-40f, 200f),
            i.getFloatExtra(Keys.ADD_W, 0f).coerceIn(-150f, 200f), i.getFloatExtra(Keys.ADD_H, 0f).coerceIn(-30f, 60f),
        )
    }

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