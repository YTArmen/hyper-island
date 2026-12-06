package kg.umar.island.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import kg.umar.island.core.*
import kg.umar.island.data.Act
import kg.umar.island.hook.IslandController
import java.util.Calendar
import kotlin.math.*
import kotlin.random.Random

/**
 * Движение острова. Характер — «упругая капля»:
 *  • форма (ширина/высота) — пружина с лёгким перелётом; сворачивание быстрее и суше, чем раскрытие;
 *  • содержимое не подменяется, а переезжает: обложка, часы, цифры растут и едут на новое место (e = 0..1);
 *  • подписи и кнопки появляются по очереди (stagger), исчезают раньше формы;
 *  • смена содержимого — старое сжимается и гаснет, новое «выпрыгивает» (easeOutBack);
 *  • открыл/закрыл приложение — логотип каплей улетает из острова / прилетает по дуге.
 */
@SuppressLint("ViewConstructor")
class IslandView(ctx: Context, private val ctl: IslandController) : View(ctx) {
    private enum class Mode { HIDDEN, NIGHT, COMPACT, EXPANDED }

    private var d = resources.displayMetrics.density
    private var cur: Content = Content.Idle
    private var sec: Content? = null
    private var secShown: Content? = null
    private var prev: Content? = null
    private var acts: List<Act> = emptyList()
    private var mode = Mode.HIDDEN
    private var lastFg: String? = null

    // пружины
    private val w = Spring(); private val h = Spring(); private val ex = Spring()   // форма и прогресс раскрытия
    private val nx = Spring(); private val sh = Spring(); private val bub = Spring() // сдвиг пальцем, сдвиг под пузырёк, пузырёк
    private val sw = Spring(initial = 1f)   // смена содержимого
    private val tr = Spring(initial = 1f)   // смена трека
    private val vis = Spring()              // видимость капли
    private val prs = Spring(); private val lk = Spring(initial = 1f); private val seekS = Spring(); private val pct = Spring()
    private val pl = Spring()               // остров тянется вниз за пальцем
    private var armed = false
    private val springs = listOf(w, h, ex, nx, sh, bub, sw, tr, vis, prs, lk, seekS, pct, pl)
    private var moving = false

    private var running = false
    private var paused = false
    private var lastNanos = 0L
    private val t0 = SystemClock.uptimeMillis()
    private var expandedAt = 0L
    private var contentAt = 0L
    private val taps = TapCounter()
    private var catStart = 0L
    private var confettiStart = 0L
    private var lastFull = false
    private val confetti = ArrayList<FloatArray>() // x, y, vx, vy, color, rot
    private val hearts = ArrayList<FloatArray>()   // x, y, vx, vy, born, size

    // музыка: плавная позиция и смена трека
    private var posBase = 0L; private var posAt = 0L
    private var shownArt: Bitmap? = null; private var prevArt: Bitmap? = null
    private var prevTitle = ""; private var prevArtist = ""; private var trText = false; private var trDir = 1
    private var skipAt = 0L; private var skipDir = 1

    // перелёт логотипа
    // программа ↔ остров: 1 — программа сворачивается наверх и становится островом, 2 — остров раскрывается в программу
    private var ghMode = 0; private var ghC: Content? = null; private var ghStart = 0L; private var ghDur = 1L
    private val ghFrom = RectF(); private var ghFromBig = false
    private var suppressKey: String? = null; private var suppressUntil = 0L
    // исчезновение: остров собирается в шарик и улетает (вверх; а если открыли приложение — вниз, в него)
    private var exitC: Content? = null; private var exitStart = 0L; private var exitDown = false
    private val gatherMs get() = (190f / s.speed).toLong()
    private val leaveMs get() = (300f / s.speed).toLong()

    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif", Typeface.BOLD); fontFeatureSettings = "tnum" }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF(); private val tmp = RectF(); private val tmpI = Rect()
    private val path = Path(); private val clip = Path(); private val mtx = Matrix()
    private val shaders = HashMap<Bitmap, BitmapShader>()
    private val buttons = HashMap<String, RectF>()

    private val touch = Region()
    var regionMode = false
    private var pressed: String? = null
    private var downX = 0f; private var downY = 0f; private var longDone = false
    private var touching = false; private var seeking = false; private var seekFrac = 0f; private var moved = false

    private fun dp(v: Float) = v * d
    private val s get() = ctl.settings
    private val pillH get() = max(dp(27f) + s.addH, dp(14f))
    private val topOff get() = dp(3f) + s.offY
    private val midX get() = width / 2f + s.offX
    private val pad get() = dp(18f)
    private val rr get() = pillH / 2 - dp(5f)

    fun applySettings() {
        d = resources.displayMetrics.density * s.scale
        val k = s.speed * s.speed
        nx.stiffness = 380f * k; nx.damping = if (s.jelly) 0.55f else 1f
        for (x in listOf(sh, bub)) { x.stiffness = 320f * k; x.damping = if (s.jelly) 0.72f else 1f }
        sw.stiffness = 230f * k; sw.damping = 1f
        tr.stiffness = 170f * k; tr.damping = 1f
        vis.stiffness = 300f * k; vis.damping = 1f
        prs.stiffness = 900f; prs.damping = 1f
        lk.stiffness = 520f; lk.damping = 0.42f
        seekS.stiffness = 500f; seekS.damping = 1f
        pct.stiffness = 60f; pct.damping = 1f
        pl.stiffness = 420f * k; pl.damping = if (s.jelly) 0.6f else 1f
        retarget(); kick()
    }

    /** Раскрытие — мягче и с перелётом; сворачивание — быстрее и почти без него (выход короче входа). */
    private fun shape(expanding: Boolean) {
        val k = s.speed * s.speed
        val stf = (if (expanding) 290f else 430f) * k
        val dm = if (!s.jelly) 1f else if (expanding) 0.68f else 0.86f
        for (x in listOf(w, h, ex)) { x.stiffness = stf; x.damping = dm }
    }

    // ---------- данные ----------
    fun setContents(list: List<Content>, fg: String?) {
        val now = SystemClock.uptimeMillis()
        val nc = list.firstOrNull() ?: Content.Idle
        val ns = if (s.bubble) list.getOrNull(1)?.takeIf { it !is Content.Notice && it !is Content.Charging } else null
        val old = cur
        val changed = slotKey(nc) != slotKey(old)
        if (nc is Content.Charging && nc.full && !lastFull && s.confetti) startConfetti()
        lastFull = (nc as? Content.Charging)?.full == true

        if (changed) {
            exitC = null
            if (s.fly && ghMode == 0 && nc.pkg.isNotEmpty() && nc.pkg == lastFg && nc.pkg != fg) {
                // лаунчер сам сворачивает окно в остров — тогда просто ждём, пока оно долетит (режим 3), и «принимаем» его
                val wait = ctl.launcherHooked && nc.pkg != DEMO
                ghMode = if (wait) 3 else 1; ghC = nc; ghStart = now; ghDur = ((if (wait) 260f else 540f) / s.speed).toLong().coerceAtLeast(150)
                if (nc is Content.Music) shownArt = if (nc.pkg == DEMO) null else ctl.media.art
            }
            if (nc is Content.Idle && old !is Content.Idle) {
                val opened = ghMode == 2 || suppressKey == slotKey(old)   // сами раскрыли в программу — шарик не нужен
                if (opened) vis.snap(0f)
                else if (!night() && vis.value > 0.5f) { exitC = old; exitStart = now }
            }
            if (ghMode != 2) suppressKey = null
            prev = old; sw.snap(0f); sw.target = 1f
            contentAt = now
            if (mode == Mode.EXPANDED) mode = Mode.COMPACT
            if (nc is Content.Live && nc.isCall) { mode = Mode.EXPANDED; expandedAt = now }   // входящий звонок сразу с кнопками
            tr.snap(1f); trText = false; prevArt = null
            (nc as? Content.Progress)?.let { pct.snap(it.percent.toFloat()) }
        } else if (nc is Content.Music && old is Content.Music && (nc.title != old.title || nc.artist != old.artist)) {
            prevTitle = old.title; prevArtist = old.artist; trText = true
            trDir = if (now - skipAt < 2500) skipDir else 1
            prevArt = shownArt; tr.snap(0f); tr.target = 1f
        }
        if (nc !is Content.Music && ns is Content.Music) shownArt = if (ns.pkg == DEMO) null else ctl.media.art   // обложка в пузырьке
        if (nc is Content.Music) {
            val art = if (nc.pkg == DEMO) null else ctl.media.art
            if (art !== shownArt) {
                if (!changed && tr.value >= 1f) { prevArt = shownArt; trText = false; tr.snap(0f); tr.target = 1f }
                shownArt = art
                if (shaders.size > 4) shaders.clear()
            }
            posBase = nc.positionMs; posAt = now
            if ((old as? Content.Music)?.liked == false && nc.liked == true) likeBurst()
        }
        (nc as? Content.Progress)?.let { pct.target = it.percent.toFloat() }
        cur = nc; sec = ns; if (ns != null) secShown = ns
        acts = ctl.actsFor(nc)
        lastFg = fg
        if (mode == Mode.EXPANDED && now - expandedAt > 8000 && !touching && !(nc is Content.Live && nc.isCall)) mode = Mode.COMPACT
        retarget(); kick()
    }

    fun pause() { paused = true }
    fun resume() { paused = false; kick() }

    private fun night() = s.night && isNight(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    private fun expandable(c: Content) = c !is Content.Notice && c !is Content.Idle
    private fun pairable(c: Content) = c is Content.Music || c is Content.Timer || c is Content.Progress || c is Content.Live
    private fun cardW() = min(resources.displayMetrics.widthPixels - dp(24f), dp(380f))

    private fun compactW(c: Content): Float = max(compactW0(c) + (if (c is Content.Notice && c.big) 0f else s.addW), pillH * 2)
    private fun compactW0(c: Content): Float = when (c) {
        is Content.Charging -> dp(130f)
        is Content.Timer -> if (timerShownMs(c, System.currentTimeMillis()) >= 3_600_000) dp(172f) else dp(150f)
        is Content.Notice -> if (c.big) cardW() else dp(150f)   // всплывашки и навигатор — той же ширины, что и всё остальное: не лезут на значки
        else -> dp(150f)
    }

    private fun retarget() {
        if (cur is Content.Idle) mode = if (night() || catStart > 0) Mode.NIGHT else Mode.HIDDEN
        else if (mode == Mode.HIDDEN || mode == Mode.NIGHT) mode = Mode.COMPACT
        if (mode == Mode.EXPANDED && !expandable(cur)) mode = Mode.COMPACT
        val paired = sec != null && mode == Mode.COMPACT && pairable(cur)
        val actsH = if (acts.isNotEmpty()) dp(46f) else 0f
        var tw: Float; val th: Float
        when (mode) {
            Mode.HIDDEN -> { tw = pillH; th = pillH }
            Mode.NIGHT -> { tw = pillH * 1.9f; th = pillH }
            Mode.COMPACT -> { tw = compactW(cur); th = if ((cur as? Content.Notice)?.big == true) dp(82f) else pillH }
            Mode.EXPANDED -> {
                tw = cardW()
                th = when (cur) { is Content.Music -> dp(178f); is Content.Progress -> dp(104f) + actsH; is Content.Charging -> dp(96f); else -> dp(96f) + actsH }
            }
        }
        if (paired) tw -= dp(32f)
        shape(mode == Mode.EXPANDED || th > h.target + 1f || tw > w.target + 1f)
        if (mode == Mode.HIDDEN) for (x in listOf(w, h)) { x.stiffness = 620f * s.speed * s.speed; x.damping = 1f }   // быстро собраться в шарик
        w.target = tw; h.target = th
        ex.target = if (mode == Mode.EXPANDED) 1f else 0f
        bub.target = if (paired) 1f else 0f
        sh.target = if (paired) dp(16f) else 0f
        vis.target = if (mode == Mode.HIDDEN && exitC == null) 0f else 1f
        updateTouch()
    }

    // ---------- окно и область касаний ----------
    /** Где остров на экране: центр и размер «точки» у камеры (для лаунчера). */
    fun anchor() = floatArrayOf(resources.displayMetrics.widthPixels / 2f + s.offX, topOff + pillH / 2, pillH)
    fun fixedW() = resources.displayMetrics.widthPixels
    fun fixedH() = resources.displayMetrics.heightPixels   // во весь экран: программа «втягивается» в остров и раскрывается обратно

    private fun updateTouch() {
        if (!regionMode) return
        touch.setEmpty()
        val on = (mode == Mode.COMPACT || mode == Mode.EXPANDED || (mode == Mode.NIGHT && s.cat)) && !confettiActive() && suppressKey == null && ghMode != 2
        if (on && width > 0) {
            val cx = midX + sh.target
            val l = cx - w.target / 2
            tmpI.set((l - dp(6f)).toInt(), 0, (cx + w.target / 2 + dp(6f)).toInt(), (topOff + h.target + dp(6f)).toInt())
            touch.set(tmpI)
            if (bub.target > 0f) { tmpI.set((l - dp(8f) - pillH - dp(4f)).toInt(), 0, l.toInt(), (topOff + pillH + dp(6f)).toInt()); touch.op(tmpI, Region.Op.UNION) }
        }
        ctl.setWindow(fixedW(), fixedH(), true)
        requestLayout(); invalidate()
    }

    override fun onSizeChanged(nw: Int, nh: Int, ow: Int, oh: Int) { super.onSizeChanged(nw, nh, ow, oh); updateTouch() }

    /** Скрытый API: ViewTreeObserver.OnComputeInternalInsetsListener через Proxy. */
    fun installTouchRegion(): Boolean = try {
        val lc = Class.forName("android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
        val proxy = java.lang.reflect.Proxy.newProxyInstance(lc.classLoader, arrayOf(lc)) { self, m, args ->
            when (m.name) {
                "onComputeInternalInsets" -> {
                    val info = args!![0]
                    info.javaClass.getMethod("setTouchableInsets", Int::class.javaPrimitiveType).invoke(info, 3)
                    (info.javaClass.getField("touchableRegion").get(info) as Region).set(touch)
                    null
                }
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.get(0)
                "toString" -> "HyperIslandInsets"
                else -> null
            }
        }
        ViewTreeObserver::class.java.getMethod("addOnComputeInternalInsetsListener", lc).invoke(viewTreeObserver, proxy)
        regionMode = true
        updateTouch()
        true
    } catch (t: Throwable) { de.robv.android.xposed.XposedBridge.log("HyperIsland: touch region failed: " + t); false }

    // ---------- анимационный цикл (время кадра — от Choreographer, без дрожания) ----------
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(nanos: Long) {
            running = false
            ctl.guard {
                val dt = if (lastNanos == 0L) 1f / 120f else ((nanos - lastNanos) / 1e9f).coerceIn(0.001f, 0.05f)
                lastNanos = nanos
                val now = SystemClock.uptimeMillis()
                var mv = false
                for (x in springs) if (x.step(dt)) mv = true
                moving = mv
                stepConfetti(dt); stepHearts(dt, now)
                if (ghMode != 0 && now - ghStart >= ghDur) endGhost(now)
                if (suppressKey != null && now >= suppressUntil) { suppressKey = null; vis.snap(0f); retarget() }
                val xc = exitC
                if (xc != null) {
                    val el = now - exitStart
                    if (el >= gatherMs + leaveMs) { exitC = null; vis.snap(0f) }
                }
                if (sw.value >= 1f) prev = null
                if (bub.value <= 0.01f && bub.target == 0f) secShown = sec
                if (catStart > 0 && now - catStart > 2600) { catStart = 0; retarget() }
                invalidate()
                if (!paused && needsFrames()) kick() else lastNanos = 0L
            }
        }
    }

    private fun needsFrames() = moving || mode != Mode.HIDDEN || ghMode != 0 || exitC != null || confettiActive() || catStart > 0 || hearts.isNotEmpty()

    private fun kick() {
        if (running || paused) return
        running = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    // ---------- рисование ----------
    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val t = (now - t0) / 1000f
        if (ghMode != 0) { drawGhost(c, now, t); drawConfetti(c); return }
        if (suppressKey != null && slotKey(cur) == suppressKey) return
        if (mode == Mode.HIDDEN && vis.value <= 0.004f && exitC == null && confetti.isEmpty() && catStart == 0L) return
        val cx = midX + nx.value + sh.value
        val pw = max(w.value, dp(8f)); val ph = max(h.value, dp(8f)) + max(pl.value, 0f)
        rect.set(cx - pw / 2, topOff, cx + pw / 2, topOff + ph)
        val r = min(ph / 2, dp(34f))
        val v = clamp01(vis.value)
        val swp = clamp01(sw.value)
        val e1 = clamp01(ex.value)

        // улёт шарика: чуть присел (замах) — и вверх, вытягиваясь по ходу
        val xc = exitC
        val leaving = xc != null && !exitDown
        if (leaving) {
            val q = clamp01((now - exitStart - gatherMs).toFloat() / leaveMs)
            val back = q * q * (2.9f * q - 1.9f)
            c.save(); c.translate(0f, -(topOff + pillH + dp(30f)) * back)
            c.scale(1f - 0.12f * easeIn(q), 1f + 0.3f * easeIn(q), cx, rect.centerY())
        }
        val accent = if (xc != null) accentOf(xc) else mix(accentOf(prev ?: cur), accentOf(cur), swp)
        if (s.glow && accent != 0 && v > 0f) {
            val pulse = 0.55f + 0.25f * sin(t * 2.2f)
            val k = if (mode == Mode.NIGHT) 0.5f else 1f
            glow.setShadowLayer(dp(14f) + dp(8f) * e1, 0f, dp(2f), withAlpha(accent, (pulse * k * v * 255).toInt()))
            glow.alpha = (v * 255).toInt()
            c.drawRoundRect(rect, r, r, glow)
        }
        black.alpha = (v * 255).toInt()
        c.drawRoundRect(rect, r, r, black)

        c.save()
        clip.reset(); clip.addRoundRect(rect, r, r, Path.Direction.CW); c.clipPath(clip)
        val p = prev
        if (p != null && swp < 0.62f && p !is Content.Idle) {
            c.save(); val sc = lerp(1f, 0.8f, easeIn(swp * 1.6f)); c.scale(sc, sc, rect.centerX(), rect.top + pillH / 2)
            drawContent(c, p, ((1f - swp * 1.6f).coerceIn(0f, 1f) * v * 255).toInt(), t, now)
            c.restore()
        }
        if (cur !is Content.Idle) {
            val inA = smooth((swp - 0.2f) / 0.6f)
            if (inA > 0f) {
                c.save(); val sc = lerp(0.8f, 1f, easeOutBack(swp)); c.scale(sc, sc, rect.centerX(), rect.top + min(ph, pillH * 2) / 2)
                drawContent(c, cur, (inA * v * 255).toInt(), t, now)
                c.restore()
            }
        } else if (mode == Mode.NIGHT) drawNight(c, t, v)
        if (catStart > 0) drawCat(c, now)
        drawHearts(c, now)
        if (xc != null) drawLogo(c, xc, rect.left + pillH / 2, rect.top + pillH / 2, if (xc is Content.Timer && !xc.isCall) dp(7.5f) else rr, (v * 255).toInt(), t)
        c.restore()
        if (leaving) c.restore()

        drawBubble(c, t)
        drawConfetti(c)
    }

    private fun accentOf(k: Content): Int = when (k) {
        is Content.Music -> k.color.takeIf { it != 0 } ?: GLOW_FALLBACK
        is Content.Charging -> GREEN
        is Content.Timer -> if (k.isCall) GREEN else if (k.countDown && timerShownMs(k, System.currentTimeMillis()) < 10_000) RED else ORANGE
        is Content.Progress -> BLUE
        is Content.Live -> if (k.isCall) GREEN else BLUE
        is Content.Notice -> when (k.kind) { Content.Notice.Kind.DONE -> GREEN; Content.Notice.Kind.RINGER -> if (k.title == "Тихо") RED else GREY; else -> BLUE }
        else -> if (mode == Mode.NIGHT) 0xFF5E7CE2.toInt() else 0
    }

    private fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)
    private fun mix(a: Int, b: Int, t: Float): Int {
        if (a == 0) return b
        if (b == 0) return withAlpha(a, ((1 - t) * 255).toInt())
        fun ch(sft: Int) = (lerp(((a shr sft) and 0xFF).toFloat(), ((b shr sft) and 0xFF).toFloat(), t)).toInt() and 0xFF
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private fun ell(str: String, p: TextPaint, maxW: Float) = TextUtils.ellipsize(str, p, max(maxW, 0f), TextUtils.TruncateAt.END).toString()

    private fun drawContent(c: Canvas, k: Content, a: Int, t: Float, now: Long) {
        if (a <= 0) return
        val hideLogo = exitC != null && k === prev
        val isCur = k === cur
        val e = if (isCur) ex.value else 0f
        when (k) {
            is Content.Music -> drawMusic(c, k, a, t, now, e, hideLogo, isCur)
            is Content.Timer -> drawTimer(c, k, a, t, e, hideLogo, isCur)
            is Content.Charging -> drawCharging(c, k, a, e)
            is Content.Progress -> drawProgress(c, k, a, t, e, hideLogo, isCur)
            is Content.Live -> drawLive(c, k, a, t, e, hideLogo, isCur)
            is Content.Notice -> drawNotice(c, k, a, t, now)
            else -> {}
        }
    }

    private fun stg(e1: Float, i: Int) = stagger(e1, i, 0.3f, 0.06f, 0.4f)

    // ----- музыка -----
    private fun drawMusic(c: Canvas, k: Content.Music, a: Int, t: Float, now: Long, e: Float, hideLogo: Boolean, live: Boolean) {
        val e1 = clamp01(e)
        if (live) buttons.clear()
        val acc = accentOf(k)
        val size = lerp(rr * 2, dp(60f), e)
        val al = lerp(rect.left + pillH / 2 - rr, rect.left + pad, e)
        val at = lerp(rect.top + pillH / 2 - rr, rect.top + pad, e)
        val rad = lerp(rr, dp(14f), e1)
        if (!hideLogo) drawCover(c, k, al + size / 2, at + size / 2, size, rad, a)
        drawWave(c, lerp(rect.right - pillH / 2 + dp(4f), rect.right - pad, e), lerp(rect.top + pillH / 2, rect.top + pad + dp(12f), e), t, k.playing, acc, a)
        if (e1 < 0.02f) return

        // значок приложения на углу обложки
        val sb = stg(e1, 1)
        val ic = ctl.icon(k.pkg)
        if (ic != null && sb > 0f) {
            val bs = dp(11f) * easeOutBack(sb); val bx = al + size - dp(3f); val by = at + size - dp(3f)
            fill.color = withAlpha(Color.BLACK, (a * sb).toInt()); c.drawCircle(bx, by, bs + dp(2f), fill)
            tmp.set(bx - bs, by - bs, bx + bs, by + bs); artPaint.alpha = (a * sb).toInt(); c.drawBitmap(ic, null, tmp, artPaint)
        }

        // название и артист: при смене трека старые уезжают, новые приезжают
        val tx = rect.left + pad + dp(60f) + dp(14f); val tw = rect.right - pad - tx - dp(34f)
        val s0 = stg(e1, 0); val s1 = stg(e1, 1)
        val trv = clamp01(tr.value)
        c.save(); c.clipRect(tx, rect.top, tx + tw, rect.bottom)
        val y1 = rect.top + pad + dp(26f) + (1 - s0) * dp(8f); val y2 = rect.top + pad + dp(48f) + (1 - s1) * dp(8f)
        bold.textSize = dp(16f); text.textSize = dp(13f)
        if (trText && trv < 1f) {
            val out = easeIn(trv * 1.8f); val inn = easeOut((trv - 0.25f) / 0.75f)
            bold.color = withAlpha(Color.WHITE, (a * s0 * (1 - out)).toInt()); c.drawText(ell(prevTitle, bold, tw), tx - trDir * out * dp(26f), y1, bold)
            text.color = withAlpha(LIGHT, (a * s1 * (1 - out)).toInt()); c.drawText(ell(prevArtist, text, tw), tx - trDir * out * dp(18f), y2, text)
            bold.color = withAlpha(Color.WHITE, (a * s0 * inn).toInt()); c.drawText(ell(k.title, bold, tw), tx + trDir * (1 - inn) * dp(26f), y1, bold)
            text.color = withAlpha(LIGHT, (a * s1 * inn).toInt()); c.drawText(ell(k.artist, text, tw), tx + trDir * (1 - inn) * dp(18f), y2, text)
        } else {
            bold.color = withAlpha(Color.WHITE, (a * s0).toInt()); drawRun(c, k.title, bold, tx, y1, tw, now)
            text.color = withAlpha(LIGHT, (a * s1).toInt()); c.drawText(ell(k.artist, text, tw), tx, y2, text)
        }
        c.restore()

        // прогресс: идёт плавно между обновлениями, за палец — утолщается
        val s2 = stg(e1, 2)
        val py = rect.top + dp(96f) + (1 - s2) * dp(8f); val pl = rect.left + pad; val pr = rect.right - pad
        var pos = if (k.playing) posBase + (now - posAt) else posBase
        if (k.durationMs > 0) pos = pos.coerceIn(0L, k.durationMs)
        val frac = if (seeking) seekFrac else if (k.durationMs > 0) (pos.toFloat() / k.durationMs).coerceIn(0f, 1f) else 0f
        val sk = seekS.value
        stroke.strokeWidth = dp(4f) + dp(3f) * sk; stroke.color = withAlpha(0xFF3A3A3C.toInt(), (a * s2).toInt()); c.drawLine(pl, py, pr, py, stroke)
        stroke.color = withAlpha(Color.WHITE, (a * s2).toInt()); c.drawLine(pl, py, pl + (pr - pl) * frac, py, stroke)
        if (sk > 0.01f) { fill.color = withAlpha(Color.WHITE, (a * s2).toInt()); c.drawCircle(pl + (pr - pl) * frac, py, dp(7f) * sk, fill) }
        if (live && e1 > 0.9f) { buttons["seek"] = RectF(pl - dp(8f), py - dp(14f), pr + dp(8f), py + dp(14f)); buttons["open"] = RectF(al, at, al + size, at + size) }
        text.textSize = dp(10f); text.color = withAlpha(0xFF8E8E93.toInt(), (a * s2).toInt())
        c.drawText(fmt(if (seeking) (frac * k.durationMs).toLong() else pos), pl, py + dp(17f), text)
        text.textAlign = Paint.Align.RIGHT; c.drawText(if (k.durationMs > 0) fmt(k.durationMs) else "", pr, py + dp(17f), text); text.textAlign = Paint.Align.LEFT

        // кнопки: от центра к краям
        val by = rect.bottom - pad - dp(13f); val cx = rect.centerX()
        var av = btn(c, "play", cx, by, stg(e1, 3), a, live, e1)
        if (av > 0) { drawPlay(c, cx, by, k.playing, av); c.restore() }
        av = btn(c, "prev", cx - dp(62f), by, stg(e1, 4), a, live, e1)
        if (av > 0) { drawPrevNext(c, cx - dp(62f), by, false, av); c.restore() }
        av = btn(c, "next", cx + dp(62f), by, stg(e1, 4), a, live, e1)
        if (av > 0) { drawPrevNext(c, cx + dp(62f), by, true, av); c.restore() }
        val shf = k.shuffle
        if (shf != null) {
            av = btn(c, "shuffle", cx - dp(124f), by, stg(e1, 5), a, live, e1)
            if (av > 0) { drawShuffle(c, cx - dp(124f), by, shf, acc, av); c.restore() }
        }
        val liked = k.liked
        if (liked != null) {
            av = btn(c, "like", cx + dp(124f), by, stg(e1, 5), a, live, e1)
            if (av > 0) {
                heart(cx + dp(124f), by, dp(9.5f) * lk.value.coerceIn(0.4f, 1.6f))
                if (liked) { fill.color = withAlpha(PINK, av); c.drawPath(path, fill) }
                else { stroke.strokeWidth = dp(2f); stroke.color = withAlpha(Color.WHITE, av); c.drawPath(path, stroke) }
                c.restore()
            }
        }
    }

    /** Готовит кнопку: масштаб появления и нажатия. Возвращает прозрачность (0 — не рисовать); после рисования нужен c.restore(). */
    private fun btn(c: Canvas, key: String, x: Float, y: Float, sv: Float, a: Int, live: Boolean, e1: Float): Int {
        val av = (a * sv).toInt()
        if (av <= 0) return 0
        var sc = lerp(0.5f, 1f, easeOutBack(sv))
        if (pressed == key) sc *= 1f - 0.16f * prs.value
        c.save(); c.scale(sc, sc, x, y)
        if (live && e1 > 0.9f) buttons[key] = RectF(x - dp(28f), y - dp(24f), x + dp(28f), y + dp(24f))
        return av
    }

    private fun shaderFor(b: Bitmap) = shaders.getOrPut(b) { BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    private fun drawBmp(c: Canvas, b: Bitmap, cx: Float, cy: Float, size: Float, rad: Float, a: Int) {
        if (b.isRecycled || a <= 0) return
        val shd = shaderFor(b)
        val k = size / min(b.width, b.height)
        mtx.setScale(k, k); mtx.postTranslate(cx - b.width * k / 2, cy - b.height * k / 2); shd.setLocalMatrix(mtx)
        artPaint.shader = shd; artPaint.alpha = a
        c.drawRoundRect(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2, rad, rad, artPaint)
        artPaint.shader = null
    }

    /** Обложка. При смене трека старая гаснет, новая «выпрыгивает». */
    private fun drawCover(c: Canvas, k: Content.Music, cx: Float, cy: Float, size0: Float, rad0: Float, a: Int) {
        val trv = clamp01(tr.value)
        val pop = if (trv < 1f) lerp(0.78f, 1f, easeOutBack(trv)) else 1f
        val size = size0 * pop; val rad = rad0 * pop
        val pa = prevArt
        if (pa != null && trv < 0.6f) drawBmp(c, pa, cx, cy, size0 * lerp(1f, 0.85f, trv), rad0, (a * (1 - trv / 0.6f)).toInt())
        val art = shownArt
        val na = if (trv < 1f) (a * smooth(trv * 1.4f)).toInt() else a
        if (art != null) drawBmp(c, art, cx, cy, size, rad, na)
        else {
            fill.color = withAlpha(accentOf(k), na); c.drawRoundRect(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2, rad, rad, fill)
            text.color = withAlpha(Color.WHITE, na); text.textSize = size * 0.62f; text.textAlign = Paint.Align.CENTER
            c.drawText("♪", cx, cy + size * 0.22f, text); text.textAlign = Paint.Align.LEFT
        }
    }

    /** Длинное название медленно едет бегущей строкой. */
    private fun drawRun(c: Canvas, str: String, p: TextPaint, x: Float, base: Float, maxW: Float, now: Long) {
        val tw = p.measureText(str)
        if (tw <= maxW || mode != Mode.EXPANDED) { c.drawText(ell(str, p, maxW), x, base, p); return }
        val period = tw + dp(44f)
        val off = ((now - expandedAt - 1600).coerceAtLeast(0) / 1000f * dp(26f)) % period
        c.drawText(str, x - off, base, p); c.drawText(str, x - off + period, base, p)
    }

    // ----- таймер / звонок -----
    private fun drawTimer(c: Canvas, k: Content.Timer, a: Int, t: Float, e: Float, hideLogo: Boolean, live: Boolean) {
        val e1 = clamp01(e); val col = accentOf(k)
        if (live) buttons.clear()
        if (!hideLogo) drawLogo(c, k, lerp(rect.left + pillH / 2, rect.left + pad + dp(18f), e), lerp(rect.top + pillH / 2, rect.top + dp(48f), e), lerp(dp(7.5f), dp(18f), e), a, t)
        val left = timerShownMs(k, System.currentTimeMillis())
        val str = fmt(left)
        // последние 10 секунд цифры «дышат»
        val beat = if (k.countDown && left < 10_000 && left > 0) 1f + 0.06f * max(sin(t * 12.56f), 0f) else 1f
        bold.textSize = lerp(dp(13f), dp(30f), e) * beat; bold.color = withAlpha(col, a)
        val tw = bold.measureText(str)
        c.drawText(str, lerp(rect.right - dp(12f) - tw, rect.left + pad + dp(48f), e), lerp(rect.top + pillH / 2 + dp(4.5f), rect.top + dp(72f), e), bold)
        if (e1 < 0.02f) return
        val s0 = stg(e1, 0)
        text.textSize = dp(13f); text.color = withAlpha(LIGHT, (a * s0).toInt())
        c.drawText(ell(k.label.ifBlank { if (k.isCall) "Звонок" else "Таймер" }, text, rect.width() - pad * 2 - dp(48f)), rect.left + pad + dp(48f), rect.top + dp(36f) + (1 - s0) * dp(8f), text)
        drawActs(c, a, e1, rect.top + dp(96f), live)
    }

    private fun drawActs(c: Canvas, a: Int, e1: Float, top: Float, live: Boolean) {
        val n = min(acts.size, 2); if (n == 0) return
        val gap = dp(10f); val bw = (rect.width() - pad * 2 - gap * (n - 1)) / n
        for (i in 0 until n) {
            val sv = stg(e1, 2 + i); if (sv <= 0f) continue
            val act = acts[i]; val key = "act" + i
            val l = rect.left + pad + i * (bw + gap); val y = top + (1 - sv) * dp(10f)
            tmp.set(l, y, l + bw, y + dp(34f))
            c.save(); if (pressed == key) { val sc = 1f - 0.06f * prs.value; c.scale(sc, sc, tmp.centerX(), tmp.centerY()) }
            val lit = act.tone == 3 && ctl.speakerOn()   // динамик включён — кнопка белая
            fill.color = withAlpha(when { act.tone == 1 -> RED; act.tone == 2 -> GREEN; lit -> Color.WHITE; else -> 0xFF2C2C2E.toInt() }, (a * sv).toInt())
            c.drawRoundRect(tmp, dp(17f), dp(17f), fill)
            text.textSize = dp(14f); text.color = withAlpha(if (lit) Color.BLACK else Color.WHITE, (a * sv).toInt()); text.textAlign = Paint.Align.CENTER
            c.drawText(ell(act.label, text, bw - dp(16f)), tmp.centerX(), tmp.centerY() + dp(5f), text); text.textAlign = Paint.Align.LEFT
            c.restore()
            if (live && e1 > 0.9f) buttons[key] = RectF(tmp)
        }
    }

    // ----- зарядка -----
    private fun drawCharging(c: Canvas, k: Content.Charging, a: Int, e: Float) {
        val e1 = clamp01(e)
        drawBattery(c, lerp(rect.left + pillH / 2 + dp(4f), rect.left + pad + dp(20f), e), lerp(rect.top + pillH / 2, rect.top + dp(48f), e), k.level, a, lerp(1f, 1.8f, e))
        val str = k.level.toString() + "%"
        bold.textSize = lerp(dp(13f), dp(28f), e); bold.color = withAlpha(GREEN, a)
        val tw = bold.measureText(str)
        c.drawText(str, lerp(rect.right - dp(14f) - tw, rect.left + pad + dp(54f), e), lerp(rect.top + pillH / 2 + dp(5f), rect.top + dp(50f), e), bold)
        val s0 = stg(e1, 0); if (s0 <= 0f) return
        text.textSize = dp(13f); text.color = withAlpha(LIGHT, (a * s0).toInt())
        c.drawText(if (k.full) "Заряжено полностью 🎉" else "Заряжается", rect.left + pad + dp(54f), rect.top + dp(72f) + (1 - s0) * dp(8f), text)
    }

    // ----- загрузка -----
    private fun drawProgress(c: Canvas, k: Content.Progress, a: Int, t: Float, e: Float, hideLogo: Boolean, live: Boolean) {
        val e1 = clamp01(e)
        if (live) buttons.clear()
        val pv = (if (live) pct.value else k.percent.toFloat()).coerceIn(0f, 100f)
        val ix = lerp(rect.left + pillH / 2, rect.left + pad + dp(18f), e); val iy = lerp(rect.top + pillH / 2, rect.top + dp(44f), e); val ir = lerp(rr - dp(1.5f), dp(18f), e)
        if (!hideLogo) drawLogo(c, k, ix, iy, ir, a, t)
        if (e1 < 1f) {   // в свёрнутом виде прогресс — кольцо вокруг значка
            val ra = (a * (1 - e1)).toInt(); val rad = ir + dp(3f)
            stroke.strokeWidth = dp(2f); stroke.color = withAlpha(0xFF3A3A3C.toInt(), ra); c.drawCircle(ix, iy, rad, stroke)
            stroke.color = withAlpha(BLUE, ra); c.drawArc(ix - rad, iy - rad, ix + rad, iy + rad, -90f, 3.6f * pv, false, stroke)
        }
        val str = pv.roundToInt().toString() + "%"
        bold.textSize = lerp(dp(13f), dp(20f), e); bold.color = withAlpha(BLUE, a)
        val tw = bold.measureText(str)
        val px = lerp(rect.right - dp(12f) - tw, rect.right - pad - tw, e)
        c.drawText(str, px, lerp(rect.top + pillH / 2 + dp(4.5f), rect.top + dp(40f), e), bold)
        if (e1 < 0.02f) return
        val x = rect.left + pad + dp(48f)
        val s0 = stg(e1, 0); val s1 = stg(e1, 1); val s2 = stg(e1, 2)
        bold.textSize = dp(15f); bold.color = withAlpha(Color.WHITE, (a * s0).toInt())
        c.drawText(ell(k.title, bold, px - x - dp(10f)), x, rect.top + dp(40f) + (1 - s0) * dp(8f), bold)
        val by = rect.top + dp(60f) + (1 - s1) * dp(8f)
        stroke.strokeWidth = dp(5f); stroke.color = withAlpha(0xFF3A3A3C.toInt(), (a * s1).toInt()); c.drawLine(x, by, rect.right - pad, by, stroke)
        stroke.color = withAlpha(BLUE, (a * s1).toInt()); c.drawLine(x, by, x + (rect.right - pad - x) * pv / 100f, by, stroke)
        text.textSize = dp(12f); text.color = withAlpha(0xFF8E8E93.toInt(), (a * s2).toInt())
        c.drawText(ell(k.text, text, rect.right - pad - x), x, rect.top + dp(84f) + (1 - s2) * dp(8f), text)
        drawActs(c, a, e1, rect.top + dp(104f), live)
    }

    // ----- навигатор / входящий звонок -----
    private fun drawLive(c: Canvas, k: Content.Live, a: Int, t: Float, e: Float, hideLogo: Boolean, live: Boolean) {
        val e1 = clamp01(e)
        if (live) buttons.clear()
        if (!hideLogo) drawLogo(c, k, lerp(rect.left + pillH / 2, rect.left + pad + dp(18f), e), lerp(rect.top + pillH / 2, rect.top + dp(48f), e), lerp(rr, dp(18f), e), a, t)
        bold.textSize = lerp(dp(13f), dp(16f), e); bold.color = withAlpha(Color.WHITE, a)
        val str = ell(k.title, bold, lerp(rect.width() / 2 - dp(24f), rect.width() - pad * 2 - dp(48f), e1))
        val tw = bold.measureText(str)
        c.drawText(str, lerp(rect.right - dp(11f) - tw, rect.left + pad + dp(48f), e), lerp(rect.top + pillH / 2 + dp(4.5f), rect.top + dp(44f), e), bold)
        if (e1 < 0.02f) return
        val s0 = stg(e1, 0)
        text.textSize = dp(13f); text.color = withAlpha(LIGHT, (a * s0).toInt())
        c.drawText(ell(k.text.ifBlank { if (k.isCall) "Входящий звонок" else "" }, text, rect.width() - pad * 2 - dp(48f)), rect.left + pad + dp(48f), rect.top + dp(66f) + (1 - s0) * dp(8f), text)
        drawActs(c, a, e1, rect.top + dp(96f), live)
    }

    // ----- всплывашки -----
    private fun drawNotice(c: Canvas, k: Content.Notice, a: Int, t: Float, now: Long) {
        val age = (now - contentAt) / 1000f
        if (k.big) {
            drawLogo(c, k, rect.left + pad + dp(20f), rect.top + dp(46f), dp(20f) * easeOutBack(age / 0.35f), a, t)
            val x = rect.left + pad + dp(54f); val wMax = rect.right - pad - x
            val s0 = easeOut((age - 0.08f) / 0.3f); val s1 = easeOut((age - 0.16f) / 0.3f)
            bold.textSize = dp(15f); bold.color = withAlpha(Color.WHITE, (a * s0).toInt())
            c.drawText(ell(k.title, bold, wMax), x + (1 - s0) * dp(14f), rect.top + dp(44f), bold)
            text.textSize = dp(13f); text.color = withAlpha(LIGHT, (a * s1).toInt())
            c.drawText(ell(k.text, text, wMax), x + (1 - s1) * dp(14f), rect.top + dp(64f), text)
            // подсказка «тяни вниз»: стрелка появляется, а когда дотянул — загорается
            val pv = clamp01(pl.value / dp(22f))
            if (pv > 0f) {
                val cxh = rect.centerX(); val cyh = rect.bottom - dp(13f); val q = dp(7f)
                stroke.strokeWidth = dp(2.5f); stroke.color = withAlpha(if (armed) accentOf(k) else 0xFF8E8E93.toInt(), (a * pv).toInt())
                path.reset(); path.moveTo(cxh - q, cyh - q * 0.45f); path.lineTo(cxh, cyh + q * 0.45f); path.lineTo(cxh + q, cyh - q * 0.45f); c.drawPath(path, stroke)
            }
        } else {
            c.save()
            // колокольчик качается и затухает
            if (k.kind == Content.Notice.Kind.RINGER) c.rotate(sin(age * 22f) * 20f * exp(-age * 3.5f), rect.left + pillH / 2, rect.top + dp(6f))
            drawLogo(c, k, rect.left + pillH / 2, rect.top + pillH / 2, rr * easeOutBack(age / 0.3f), a, t)
            c.restore()
            val s0 = easeOut((age - 0.06f) / 0.28f)
            bold.textSize = dp(12.5f); bold.color = withAlpha(Color.WHITE, (a * s0).toInt()); bold.textAlign = Paint.Align.RIGHT
            c.drawText(ell(k.title, bold, rect.width() / 2 - dp(24f)), rect.right - dp(11f) + (1 - s0) * dp(10f), rect.top + pillH / 2 + dp(4.5f), bold)
            bold.textAlign = Paint.Align.LEFT
        }
    }

    // ----- логотип любого содержимого (в острове, в пузырьке, в полёте) -----
    private fun drawLogo(c: Canvas, k: Content, x: Float, y: Float, r: Float, a: Int, t: Float) {
        if (r <= 0.5f || a <= 0) return
        when (k) {
            is Content.Music -> drawCover(c, k, x, y, r * 2, r, a)
            is Content.Timer -> if (k.isCall) callGlyph(c, x, y, r, a, t) else drawClock(c, x, y, r, accentOf(k), a)
            is Content.Charging -> drawBattery(c, x, y, k.level, a, r / dp(9f))
            is Content.Live -> if (k.isCall) callGlyph(c, x, y, r, a, t) else appIcon(c, k.pkg, x, y, r, a)
            is Content.Progress -> appIcon(c, k.pkg, x, y, r, a)
            is Content.Notice -> when (k.kind) {
                Content.Notice.Kind.MSG -> appIcon(c, k.pkg, x, y, r, a)
                Content.Notice.Kind.BT -> { disc(c, x, y, r, BLUE, a); headphones(c, x, y, r, a) }
                Content.Notice.Kind.RINGER -> { val off = k.title == "Тихо"; disc(c, x, y, r, if (off) RED else 0xFF3A3A3C.toInt(), a); bell(c, x, y, r, a, off) }
                Content.Notice.Kind.DONE -> { disc(c, x, y, r, GREEN, a); check(c, x, y, r, a) }
            }
            else -> {}
        }
    }

    private fun disc(c: Canvas, x: Float, y: Float, r: Float, col: Int, a: Int) { fill.color = withAlpha(col, a); c.drawCircle(x, y, r, fill) }

    private fun appIcon(c: Canvas, pkg: String, x: Float, y: Float, r: Float, a: Int) {
        val b = ctl.icon(pkg)
        if (b == null) { disc(c, x, y, r, 0xFF3A3A3C.toInt(), a); return }
        tmp.set(x - r, y - r, x + r, y + r); artPaint.alpha = a; c.drawBitmap(b, null, tmp, artPaint)
    }

    private fun check(c: Canvas, x: Float, y: Float, r: Float, a: Int) {
        path.reset(); path.moveTo(x - r * 0.45f, y + r * 0.02f); path.lineTo(x - r * 0.1f, y + r * 0.36f); path.lineTo(x + r * 0.48f, y - r * 0.32f)
        stroke.strokeWidth = r * 0.24f; stroke.color = withAlpha(Color.WHITE, a); c.drawPath(path, stroke)
    }

    private fun bell(c: Canvas, x: Float, y: Float, r: Float, a: Int, off: Boolean) {
        path.reset()
        path.moveTo(x - r * 0.56f, y + r * 0.3f); path.lineTo(x - r * 0.38f, y + r * 0.1f); path.lineTo(x - r * 0.38f, y - r * 0.1f)
        path.cubicTo(x - r * 0.38f, y - r * 0.64f, x + r * 0.38f, y - r * 0.64f, x + r * 0.38f, y - r * 0.1f)
        path.lineTo(x + r * 0.38f, y + r * 0.1f); path.lineTo(x + r * 0.56f, y + r * 0.3f); path.close()
        fill.color = withAlpha(Color.WHITE, a); c.drawPath(path, fill); c.drawCircle(x, y + r * 0.47f, r * 0.11f, fill)
        if (off) {
            stroke.strokeWidth = r * 0.3f; stroke.color = withAlpha(RED, a); c.drawLine(x - r * 0.5f, y - r * 0.5f, x + r * 0.5f, y + r * 0.5f, stroke)
            stroke.strokeWidth = r * 0.14f; stroke.color = withAlpha(Color.WHITE, a); c.drawLine(x - r * 0.5f, y - r * 0.5f, x + r * 0.5f, y + r * 0.5f, stroke)
        }
    }

    private fun headphones(c: Canvas, x: Float, y: Float, r: Float, a: Int) {
        stroke.strokeWidth = r * 0.16f; stroke.color = withAlpha(Color.WHITE, a)
        c.drawArc(x - r * 0.46f, y - r * 0.5f, x + r * 0.46f, y + r * 0.42f, 180f, 180f, false, stroke)
        fill.color = withAlpha(Color.WHITE, a)
        c.drawRoundRect(x - r * 0.58f, y - r * 0.06f, x - r * 0.3f, y + r * 0.46f, r * 0.1f, r * 0.1f, fill)
        c.drawRoundRect(x + r * 0.3f, y - r * 0.06f, x + r * 0.58f, y + r * 0.46f, r * 0.1f, r * 0.1f, fill)
    }

    private fun callGlyph(c: Canvas, x: Float, y: Float, r: Float, a: Int, t: Float) {
        val ring = (t % 1.2f) / 1.2f
        fill.color = withAlpha(GREEN, ((1 - ring) * a * 0.5f).toInt()); c.drawCircle(x, y, r * (1f + ring * 0.7f), fill)
        disc(c, x, y, r, GREEN, a)
        c.save(); c.rotate(-135f, x, y)
        stroke.strokeWidth = r * 0.26f; stroke.color = withAlpha(Color.WHITE, a)
        c.drawArc(x - r * 0.5f, y - r * 0.28f, x + r * 0.5f, y + r * 0.72f, 205f, 130f, false, stroke)
        c.restore()
    }

    private fun drawWave(c: Canvas, right: Float, cy: Float, t: Float, playing: Boolean, col: Int, a: Int) {
        stroke.strokeWidth = dp(3f); stroke.color = withAlpha(col, a)
        val maxH = dp(13f)
        for (i in 0 until 4) {
            val x = right - dp(4f) - i * dp(5.5f)
            val hh = if (playing) maxH * (0.3f + 0.7f * abs(sin(t * (3.1f + i * 1.3f) + i * 1.7f))) else dp(3f)
            c.drawLine(x, cy - hh / 2, x, cy + hh / 2, stroke)
        }
    }

    private fun drawBattery(c: Canvas, x: Float, cy: Float, level: Int, a: Int, k: Float) {
        val bw = dp(20f) * k; val bh = dp(10f) * k
        tmp.set(x - bw / 2, cy - bh / 2, x + bw / 2, cy + bh / 2)
        stroke.strokeWidth = dp(1.5f); stroke.color = withAlpha(GREEN, a); c.drawRoundRect(tmp, dp(3f), dp(3f), stroke)
        fill.color = withAlpha(GREEN, a)
        c.drawRect(tmp.right, cy - bh / 5, tmp.right + dp(2f) * k, cy + bh / 5, fill)
        val shimmer = 0.85f + 0.15f * sin((SystemClock.uptimeMillis() - t0) / 300f)
        val fw = (tmp.width() - dp(3f)) * (level / 100f) * shimmer
        c.drawRoundRect(tmp.left + dp(1.5f), tmp.top + dp(1.5f), tmp.left + dp(1.5f) + fw, tmp.bottom - dp(1.5f), dp(2f), dp(2f), fill)
    }

    private fun drawClock(c: Canvas, x: Float, y: Float, r: Float, col: Int, a: Int) {
        stroke.strokeWidth = r / 4f; stroke.color = withAlpha(col, a); c.drawCircle(x, y, r, stroke)
        val ang = (System.currentTimeMillis() % 60_000) / 60_000f * 2 * PI.toFloat() - PI.toFloat() / 2
        c.drawLine(x, y, x + cos(ang) * r * 0.65f, y + sin(ang) * r * 0.65f, stroke)
    }

    private fun drawPlay(c: Canvas, x: Float, y: Float, playing: Boolean, a: Int) {
        fill.color = withAlpha(Color.WHITE, a)
        if (playing) { c.drawRoundRect(x - dp(9f), y - dp(11f), x - dp(3f), y + dp(11f), dp(2f), dp(2f), fill); c.drawRoundRect(x + dp(3f), y - dp(11f), x + dp(9f), y + dp(11f), dp(2f), dp(2f), fill) }
        else { path.reset(); path.moveTo(x - dp(8f), y - dp(12f)); path.lineTo(x + dp(12f), y); path.lineTo(x - dp(8f), y + dp(12f)); path.close(); c.drawPath(path, fill) }
    }

    private fun drawPrevNext(c: Canvas, x: Float, y: Float, next: Boolean, a: Int) {
        fill.color = withAlpha(Color.WHITE, a)
        val dir = if (next) 1 else -1
        for (o in 0..1) {
            path.reset(); val ox = x + dir * (o * dp(10f) - dp(5f))
            path.moveTo(ox - dir * dp(8f), y - dp(9f)); path.lineTo(ox + dir * dp(6f), y); path.lineTo(ox - dir * dp(8f), y + dp(9f)); path.close(); c.drawPath(path, fill)
        }
    }

    private fun drawShuffle(c: Canvas, x: Float, y: Float, on: Boolean, acc: Int, a: Int) {
        val q = dp(9f); val col = if (on) brighten(acc) else 0xFF8E8E93.toInt()
        stroke.strokeWidth = dp(2f); stroke.color = withAlpha(col, a)
        for (sgn in intArrayOf(1, -1)) {
            path.reset(); path.moveTo(x - q, y - sgn * q * 0.55f)
            path.cubicTo(x - q * 0.1f, y - sgn * q * 0.55f, x + q * 0.1f, y + sgn * q * 0.55f, x + q, y + sgn * q * 0.55f)
            c.drawPath(path, stroke)
            path.reset(); path.moveTo(x + q * 0.6f, y + sgn * q * 0.55f - q * 0.38f); path.lineTo(x + q, y + sgn * q * 0.55f); path.lineTo(x + q * 0.6f, y + sgn * q * 0.55f + q * 0.38f)
            c.drawPath(path, stroke)
        }
        if (on) { fill.color = withAlpha(col, a); c.drawCircle(x, y + dp(15f), dp(1.8f), fill) }
    }

    private val hsv = FloatArray(3)
    private fun brighten(col: Int): Int {
        Color.colorToHSV(col, hsv); if (hsv[1] < 0.15f) return Color.WHITE
        hsv[2] = max(hsv[2], 0.9f)
        return Color.HSVToColor(hsv)
    }

    private fun heart(x: Float, y: Float, q: Float) {
        path.reset(); path.moveTo(x, y + q * 0.95f)
        path.cubicTo(x - q * 1.75f, y - q * 0.15f, x - q * 0.75f, y - q * 1.35f, x, y - q * 0.42f)
        path.cubicTo(x + q * 0.75f, y - q * 1.35f, x + q * 1.75f, y - q * 0.15f, x, y + q * 0.95f)
        path.close()
    }

    // ----- сердечки после лайка -----
    private fun likeBurst() {
        lk.snap(0.55f); lk.target = 1f
        val r = buttons["like"] ?: return
        val now = SystemClock.uptimeMillis().toFloat()
        repeat(7) { hearts.add(floatArrayOf(r.centerX(), r.centerY(), (Random.nextFloat() - 0.5f) * dp(90f), -dp(60f) - Random.nextFloat() * dp(80f), now + it * 25f, dp(3f) + Random.nextFloat() * dp(3f))) }
        kick()
    }
    private fun stepHearts(dt: Float, now: Long) {
        if (hearts.isEmpty()) return
        val nf = now.toFloat()
        val it = hearts.iterator()
        while (it.hasNext()) {
            val p = it.next()
            if (nf - p[4] > 800f) { it.remove(); continue }
            if (nf >= p[4]) { p[0] += p[2] * dt; p[1] += p[3] * dt; p[2] *= 0.97f; p[3] *= 0.97f }
        }
    }
    private fun drawHearts(c: Canvas, now: Long) {
        for (p in hearts) {
            val life = (now.toFloat() - p[4]) / 800f; if (life < 0f) continue
            heart(p[0], p[1], p[5] * easeOutBack(life * 3f)); fill.color = withAlpha(PINK, ((1 - easeIn(life)) * 255).toInt()); c.drawPath(path, fill)
        }
    }

    // ----- пузырёк со вторым делом -----
    private fun drawBubble(c: Canvas, t: Float) {
        val k = secShown ?: return
        val b = bub.value; if (b <= 0.02f) return
        val v = clamp01(b)
        val x = rect.left - dp(5f) - pillH / 2; val y = topOff + pillH / 2; val r = pillH / 2 * b
        if (s.glow) { glow.setShadowLayer(dp(10f), 0f, dp(1f), withAlpha(accentOf(k), (v * 150).toInt())); glow.alpha = (v * 255).toInt(); c.drawCircle(x, y, r, glow) }
        black.alpha = (v * 255).toInt(); c.drawCircle(x, y, r, black)
        val pk = if (pressed == "bubble") 1f - 0.14f * prs.value else 1f
        drawLogo(c, k, x, y, (pillH / 2 - dp(5.5f)) * b * pk, (v * 255).toInt(), t)
        if (k is Content.Progress) { stroke.strokeWidth = dp(2f); stroke.color = withAlpha(BLUE, (v * 255).toInt()); val q = r - dp(2.5f); c.drawArc(x - q, y - q, x + q, y + q, -90f, 3.6f * k.percent, false, stroke) }
    }

    // ----- программа ↔ остров -----
    /** Раскрыть остров «в полную»: карточка растёт до всего экрана и под ней открывается программа. */
    private fun openFull() {
        val k = cur
        if (k is Content.Idle) return
        if (!s.fly || (k is Content.Notice && k.pkg.isEmpty())) { ctl.openFor(k); collapse(); return }
        ghFrom.set(rect); ghFromBig = ex.value > 0.5f
        ghMode = 2; ghC = k; ghStart = SystemClock.uptimeMillis(); ghDur = (440f / s.speed).toLong().coerceAtLeast(150)
        ctl.openFor(k)
        updateTouch(); kick()
    }

    private fun endGhost(now: Long) {
        val m = ghMode; val k = ghC
        ghMode = 0; ghC = null
        if (m == 3) {   // окно долетело до камеры: из точки вырастает остров
            val tw = w.target; w.snap(pillH); w.target = tw; h.snap(h.target); vis.snap(1f)
            sw.snap(0.3f); sw.target = 1f
        } else if (m == 1) {   // программа стала островом: остров упруго «принимает» её
            w.snap(w.target); h.snap(h.target); vis.snap(1f)
            w.velocity = dp(380f); h.velocity = dp(70f)
            sw.snap(0.45f); sw.target = 1f
        } else if (k != null) {
            if (mode == Mode.EXPANDED) mode = Mode.COMPACT
            if (slotKey(cur) == slotKey(k)) { suppressKey = slotKey(k); suppressUntil = now + 1800 }   // ждём, пока программа реально откроется
            retarget(); w.snap(w.target); h.snap(h.target); ex.snap(ex.target)
            vis.snap(if (mode == Mode.HIDDEN) 0f else 1f)
        }
        updateTouch()
    }

    private fun logoR(k: Content) = if (k is Content.Timer && !k.isCall) dp(7.5f) else rr

    private fun drawGhost(c: Canvas, now: Long, t: Float) {
        val k = ghC ?: return
        if (ghMode == 3) return
        val p = ((now - ghStart).toFloat() / ghDur).coerceIn(0f, 1f)
        val sw0 = width.toFloat(); val sh0 = height.toFloat()
        val l: Float; val tp: Float; val rt: Float; val bt: Float; val rad: Float; val a: Float
        val lx: Float; val ly: Float; val lr: Float
        if (ghMode == 1) {
            // от «окна программы» посреди экрана — вверх, в пилюлю; высота схлопывается чуть раньше ширины
            val tw = w.target; val th = h.target; val tcx = midX + sh.target
            val sW = sw0 * 0.56f; val sH = sW * 1.7f; val sT = sh0 * 0.2f
            val q = easeOut(p); val qh = easeOut(p * 1.25f)
            val ww = lerp(sW, tw, q); val cxx = lerp(sw0 / 2, tcx, q)
            l = cxx - ww / 2; rt = cxx + ww / 2; tp = lerp(sT, topOff, q); bt = tp + lerp(sH, th, qh)
            rad = lerp(dp(30f), th / 2, q); a = clamp01(p * 7f)
            lx = lerp(sw0 / 2, tcx - tw / 2 + pillH / 2, q); ly = lerp(sT + sH * 0.42f, topOff + pillH / 2, q); lr = lerp(sW * 0.26f, logoR(k), q)
        } else {
            // из острова — во весь экран; в конце карточка тает, под ней уже программа
            val q = easeOut(p)
            l = lerp(ghFrom.left, 0f, q); rt = lerp(ghFrom.right, sw0, q); tp = lerp(ghFrom.top, 0f, q); bt = lerp(ghFrom.bottom, sh0, q)
            rad = lerp(min(ghFrom.height() / 2, dp(34f)), dp(26f), q); a = 1f - smooth((p - 0.5f) / 0.5f)
            val fx = if (ghFromBig) ghFrom.left + pad + dp(30f) else ghFrom.left + pillH / 2
            val fy = if (ghFromBig) ghFrom.top + pad + dp(30f) else ghFrom.top + pillH / 2
            val nb = k is Content.Notice && k.big
            lx = lerp(if (nb) ghFrom.left + pad + dp(20f) else fx, sw0 / 2, q); ly = lerp(if (nb) ghFrom.top + dp(46f) else fy, sh0 * 0.4f, q)
            lr = lerp(if (nb) dp(20f) else if (ghFromBig) dp(30f) else logoR(k), sw0 * 0.24f, q)
        }
        val al = (a * 255).toInt()
        if (s.glow) { glow.setShadowLayer(dp(18f), 0f, dp(2f), withAlpha(accentOf(k), (a * 190).toInt())); glow.alpha = al; c.drawRoundRect(l, tp, rt, bt, rad, rad, glow) }
        black.alpha = al; c.drawRoundRect(l, tp, rt, bt, rad, rad, black)
        drawLogo(c, k, lx, ly, lr, al, t)
    }

    private fun drawNight(c: Canvas, t: Float, v: Float) {
        val breath = 0.5f + 0.5f * sin(t * 1.3f)
        text.textSize = dp(9f) + breath * dp(2f)
        text.color = withAlpha(0xFF8FA6FF.toInt(), ((90 + breath * 140) * v).toInt())
        val x = rect.right - dp(16f); val y = rect.centerY() + dp(3f) - breath * dp(3f)
        c.drawText("z", x, y, text)
        text.textSize = dp(7f); c.drawText("z", x + dp(6f), y - dp(6f), text)
        text.color = Color.WHITE
    }

    // ---------- котик-пасхалка ----------
    private val catSprite = arrayOf("X.....X.", "XX...XX.", "XXXXXXX.", "XOXXXOX.", "XXXPXXX.", ".XXXXXXX", ".XXXXXXX", ".X.X.X.X")
    private val catSprite2 = arrayOf("X.....X.", "XX...XX.", "XXXXXXX.", "XOXXXOX.", "XXXPXXX.", ".XXXXXXX", ".XXXXXXX", "X.X.X.X.")
    fun startCat() { if (!s.cat) return; catStart = SystemClock.uptimeMillis(); retarget(); kick() }
    private fun drawCat(c: Canvas, now: Long) {
        val p = ((now - catStart) / 2600f).coerceIn(0f, 1f)
        val px = dp(2.4f); val size = px * 8
        val x = rect.left - size + (rect.width() + size) * p
        val y = rect.top + pillH / 2 - size / 2 - abs(sin(p * 40f)) * dp(1.5f)
        val spr = if ((now / 120) % 2 == 0L) catSprite else catSprite2
        for (row in spr.indices) for (col in spr[row].indices) {
            fill.color = when (spr[row][col]) { 'X' -> 0xFFFFA94D.toInt(); 'O' -> 0xFF1C1C1E.toInt(); 'P' -> 0xFFFF6B9A.toInt(); else -> continue }
            c.drawRect(x + col * px, y + row * px, x + (col + 1) * px, y + (row + 1) * px, fill)
        }
    }

    // ---------- салют ----------
    private fun confettiActive() = confettiStart > 0 && SystemClock.uptimeMillis() - confettiStart < 4000
    private fun startConfetti() {
        confettiStart = SystemClock.uptimeMillis(); confetti.clear()
        val cols = intArrayOf(GREEN, 0xFFFFD60A.toInt(), PINK, BLUE, 0xFFBF5AF2.toInt())
        repeat(70) {
            val ang = Random.nextFloat() * PI.toFloat() * 2f
            val sp = dp(50f) + Random.nextFloat() * dp(150f)
            confetti.add(floatArrayOf(0f, -h.value / 2, cos(ang) * sp * 1.4f, sin(ang) * sp - dp(60f), cols[it % cols.size].toFloat(), Random.nextFloat() * 360f))
        }
        updateTouch(); kick()
    }
    private fun stepConfetti(dt: Float) {
        if (confetti.isEmpty()) return
        if (!confettiActive()) { confetti.clear(); confettiStart = 0; updateTouch(); return }
        for (p in confetti) { p[0] += p[2] * dt; p[1] += p[3] * dt; p[3] += dp(110f) * dt; p[2] *= 0.99f; p[5] += 360f * dt }
    }
    private fun drawConfetti(c: Canvas) {
        if (confetti.isEmpty()) return
        val fadeA = (1f - (SystemClock.uptimeMillis() - confettiStart) / 4000f).coerceIn(0f, 1f)
        val ox = midX; val oy = topOff + h.value
        for (p in confetti) {
            fill.color = withAlpha(p[4].toInt(), (fadeA * 255).toInt())
            c.save(); c.translate(ox + p[0], oy + p[1]); c.rotate(p[5]); c.drawRect(-dp(3f), -dp(1.5f), dp(3f), dp(1.5f), fill); c.restore()
        }
    }

    // ---------- касания ----------
    private val longPress = Runnable { ctl.guard { if (s.longPress && cur !is Content.Idle && !seeking) { longDone = true; performHapticFeedback(0); release(); openFull() } } }

    private fun hit(x: Float, y: Float): String? {
        if (bub.target > 0f && x < rect.left - dp(1f)) return "bubble"
        if (mode != Mode.EXPANDED) return null
        return buttons.entries.firstOrNull { it.value.contains(x, y) }?.key
    }
    private fun press(key: String?) { pressed = key; if (key != null) { prs.stiffness = 900f; prs.damping = 1f; prs.target = 1f; kick() } }
    private fun release() { prs.stiffness = 420f; prs.damping = 0.45f; prs.target = 0f; kick() }   // отпустил — кнопка упруго возвращается
    private fun seekAt(x: Float) { val r = buttons["seek"] ?: return; seekFrac = ((x - r.left - dp(8f)) / (r.width() - dp(16f))).coerceIn(0f, 1f) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        ctl.guard {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> if (mode == Mode.EXPANDED) collapse()
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y; longDone = false; touching = true; moved = false
                    val k = hit(e.x, e.y); press(k); armed = false
                    if (cur is Content.Notice) ctl.holdNotice()   // пока держишь — уведомление не убегает
                    if (k == "seek") { seeking = true; seekAt(e.x); seekS.target = 1f; kick() } else postDelayed(longPress, 450)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (seeking) { seekAt(e.x); invalidate() }
                    else if (abs(e.x - downX) > dp(12f) || abs(e.y - downY) > dp(12f)) {
                        removeCallbacks(longPress); moved = true; pressed = null
                        // остров тянется за пальцем с сопротивлением
                        nx.target = ((e.x - downX) * 0.25f).coerceIn(-dp(24f), dp(24f))
                        // тянешь вниз — остров растягивается следом (с сопротивлением)
                        val dy = e.y - downY
                        val pull = if (dy > 0 && abs(dy) > abs(e.x - downX)) min(dy * 0.45f, dp(56f)) else 0f
                        pl.value = pull; pl.target = pull; pl.velocity = 0f
                        val nowArmed = dy > dp(40f)
                        if (nowArmed != armed) { armed = nowArmed; if (cur is Content.Notice) performHapticFeedback(4) }
                        kick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); nx.target = 0f; pl.target = 0f; touching = false; seeking = false; seekS.target = 0f; release() }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPress); nx.target = 0f; pl.target = 0f; touching = false; release()
                    expandedAt = SystemClock.uptimeMillis()
                    if (seeking) {
                        seeking = false; seekS.target = 0f
                        val m = cur as? Content.Music
                        if (m != null) { val to = (seekFrac * m.durationMs).toLong(); ctl.media.seekTo(to); posBase = to; posAt = SystemClock.uptimeMillis() }
                        performHapticFeedback(1)
                    } else if (!longDone) {
                        val dx = e.x - downX; val dy = e.y - downY
                        if (abs(dx) > dp(40f) && abs(dx) > abs(dy) && s.swipe && cur is Content.Music) {
                            skip(if (dx < 0) 1 else -1)
                            nx.velocity = if (dx < 0) -dp(900f) else dp(900f); performHapticFeedback(1)
                        } else if (dy > dp(40f) && cur is Content.Notice) openFull()   // потянул уведомление вниз — открыл его
                        else if (dy > dp(30f) && mode == Mode.COMPACT && expandable(cur)) expand()
                        else if (dy > dp(30f) && mode == Mode.EXPANDED) openFull()   // ещё раз вниз — раскрыть в саму программу
                        else if (dy < -dp(30f) && mode == Mode.EXPANDED) collapse()
                        else if (!moved) onTap(e.x, e.y)
                    }
                }
            }
        }
        return true
    }

    private fun skip(dir: Int) { skipDir = dir; skipAt = SystemClock.uptimeMillis(); if (dir > 0) ctl.media.next() else ctl.media.prev() }
    private fun expand() { mode = Mode.EXPANDED; expandedAt = SystemClock.uptimeMillis(); retarget(); kick() }
    private fun collapse() { if (mode == Mode.EXPANDED) { mode = Mode.COMPACT; retarget(); kick() } }

    private fun onTap(x: Float, y: Float) {
        val k = hit(x, y)
        if (k == "bubble") { val sc = sec; if (sc != null) { performHapticFeedback(1); ctl.pin(slotKey(sc)) }; return }
        if (s.cat && taps.tap(SystemClock.uptimeMillis())) { startCat(); return }
        if (mode == Mode.COMPACT) {
            val n = cur as? Content.Notice
            if (n != null) { if (n.big) ctl.openNotice() else ctl.dismissNotice() } else expand()
        } else if (mode == Mode.EXPANDED) {
            if (k == null) { collapse(); return }
            when (k) {
                "open" -> { openFull(); return }
                "play" -> ctl.media.playPause()
                "next" -> skip(1)
                "prev" -> skip(-1)
                "like" -> { ctl.toggleLike(); if (lk.value >= 0.99f) { lk.snap(0.7f); lk.target = 1f } }
                "shuffle" -> ctl.toggleShuffle()
                "act0" -> acts.getOrNull(0)?.let { ctl.runAct(it) }
                "act1" -> acts.getOrNull(1)?.let { ctl.runAct(it) }
            }
            performHapticFeedback(if (k == "like") 16 else 1)
        }
    }

    init { applySettings(); w.snap(dp(27f)); h.snap(dp(27f)) }

    companion object {
        const val DEMO = "demo.app"
        val GREEN = 0xFF34C759.toInt(); val ORANGE = 0xFFFF9F0A.toInt(); val RED = 0xFFFF453A.toInt(); val BLUE = 0xFF0A84FF.toInt()
        val PINK = 0xFFFF375F.toInt(); val GREY = 0xFF9E9E9E.toInt(); val LIGHT = 0xFFAAAAAA.toInt()
    }
}
