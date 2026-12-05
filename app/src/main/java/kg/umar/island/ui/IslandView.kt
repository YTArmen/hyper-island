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
import kg.umar.island.hook.IslandController
import java.util.Calendar
import kotlin.math.*
import kotlin.random.Random

@SuppressLint("ViewConstructor")
class IslandView(ctx: Context, private val ctl: IslandController) : View(ctx) {
    private enum class Mode { HIDDEN, NIGHT, COMPACT, EXPANDED }

    private var d = resources.displayMetrics.density
    private var content: Content = Content.Idle
    private var mode = Mode.HIDDEN
    private val w = Spring(); private val h = Spring(); private val nx = Spring(); private val fade = Spring(initial = 1f)
    private var running = false
    private var paused = false
    private var lastFrame = 0L
    private val t0 = SystemClock.uptimeMillis()
    private var expandedAt = 0L
    private val taps = TapCounter()
    private var catStart = 0L
    private var confettiStart = 0L
    private var lastFull = false
    private val confetti = ArrayList<FloatArray>() // x, y, vx, vy, color, rot

    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif", Typeface.BOLD); fontFeatureSettings = "tnum" }
    private val rect = RectF()
    private val path = Path()
    private val buttons = HashMap<String, RectF>()

    init { setLayerType(LAYER_TYPE_HARDWARE, null); applySettings(); w.snap(dp(32f)); h.snap(dp(32f)) }

    private fun dp(v: Float) = v * d
    private val s get() = ctl.settings

    fun applySettings() {
        d = resources.displayMetrics.density * s.scale
        val stiff = 380f * s.speed * s.speed
        val damp = if (s.jelly) 0.6f else 1f
        listOf(w, h, nx).forEach { it.stiffness = stiff; it.damping = damp }
        fade.stiffness = 300f; fade.damping = 1f
        retarget(); kick()
    }

    fun setContent(c: Content) {
        val typeChanged = c::class != content::class
        if (c is Content.Charging && c.full && !lastFull && s.confetti) startConfetti()
        lastFull = (c as? Content.Charging)?.full == true
        content = c
        if (typeChanged) { fade.value = 0f; fade.target = 1f; if (mode == Mode.EXPANDED) mode = Mode.COMPACT }
        if (mode == Mode.EXPANDED && SystemClock.uptimeMillis() - expandedAt > 8000) mode = Mode.COMPACT
        retarget(); kick()
    }

    fun pause() { paused = true }
    fun resume() { paused = false; kick() }

    private fun night() = s.night && isNight(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    private val pillH get() = dp(27f)
    private val topOff get() = dp(3f)
    private val pad get() = dp(18f)

    private fun retarget() {
        if (content is Content.Idle) {
            if (mode != Mode.NIGHT && mode != Mode.HIDDEN || true) mode = if (night()) Mode.NIGHT else Mode.HIDDEN
        } else if (mode == Mode.HIDDEN || mode == Mode.NIGHT) mode = Mode.COMPACT
        val screenW = resources.displayMetrics.widthPixels.toFloat()
        val (tw, th) = when (mode) {
            Mode.HIDDEN -> pillH to pillH
            Mode.NIGHT -> pillH * 1.9f to pillH
            Mode.COMPACT -> (if (content is Content.Charging) dp(130f) else dp(150f)) to pillH
            Mode.EXPANDED -> min(screenW - dp(24f), dp(380f)) to when (content) { is Content.Music -> dp(178f); else -> dp(96f) }
        }
        w.target = tw; h.target = th
        updateWindow()
    }

    private fun boxFor(pw: Float, ph: Float): Pair<Int, Int> {
        val screenW = resources.displayMetrics.widthPixels
        var bw = (pw * 1.08f + pad * 2 + dp(30f)).toInt()
        var bh = (ph * 1.08f + topOff + pad).toInt()
        if (confettiActive()) { bw = screenW; bh = max(bh, dp(260f).toInt()) }
        return min(bw, screenW) to bh
    }

    /** Окно постоянного размера (без мерцания), касания — только в области пилюли. */
    val touchRect = Rect()
    var regionMode = false

    private fun updateWindow() {
        val touchable = (mode == Mode.COMPACT || mode == Mode.EXPANDED || (mode == Mode.NIGHT && s.cat)) && !confettiActive()
        if (regionMode) {
            if (touchable) {
                val cx = width / 2f
                touchRect.set((cx - w.target / 2 - dp(6f)).toInt(), 0, (cx + w.target / 2 + dp(6f)).toInt(), (topOff + h.target + dp(6f)).toInt())
            } else touchRect.setEmpty()
            ctl.setWindow(fixedW(), fixedH(), true, true)
            invalidate()
            return
        }
        val settled = !w.moving() && !h.moving()
        val pw = if (settled) w.target else max(w.value, w.target)
        val ph = if (settled) h.target else max(h.value, h.target)
        val (bw, bh) = boxFor(pw, ph)
        ctl.setWindow(bw, bh, touchable, mode == Mode.EXPANDED)
    }

    fun fixedW() = resources.displayMetrics.widthPixels
    fun fixedH() = dp(270f).toInt()

    /** Скрытый API: ViewTreeObserver.OnComputeInternalInsetsListener через Proxy. */
    fun installTouchRegion(): Boolean = try {
        val lc = Class.forName("android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
        val proxy = java.lang.reflect.Proxy.newProxyInstance(lc.classLoader, arrayOf(lc)) { self, m, args ->
            when (m.name) {
                "onComputeInternalInsets" -> {
                    val info = args!![0]
                    info.javaClass.getMethod("setTouchableInsets", Int::class.javaPrimitiveType).invoke(info, 3)
                    (info.javaClass.getField("touchableRegion").get(info) as Region).set(touchRect)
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
        updateWindow()
        true
    } catch (t: Throwable) { de.robv.android.xposed.XposedBridge.log("HyperIsland: touch region failed, fallback: $t"); false }

    private fun Spring.moving() = abs(value - target) > 0.5f || abs(velocity) > 1f

    // ---------- анимационный цикл ----------
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(nanos: Long) {
            running = false
            ctl.guard {
                val now = SystemClock.uptimeMillis()
                val dt = ((now - lastFrame).coerceIn(1, 50)) / 1000f
                lastFrame = now
                val wasMoving = w.moving() || h.moving()
                w.step(dt); h.step(dt); nx.step(dt); fade.step(dt)
                stepConfetti(dt)
                if (!regionMode && wasMoving && !w.moving() && !h.moving()) updateWindow()
                if (catStart > 0 && now - catStart > 2600) catStart = 0
                invalidate()
                if (!paused && needsFrames()) kick()
            }
        }
    }

    private fun needsFrames() = w.moving() || h.moving() || nx.moving() || fade.moving() || mode != Mode.HIDDEN || confettiActive() || catStart > 0

    private fun kick() {
        if (running || paused || (frame as Any?) == null) return
        running = true; lastFrame = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(frame)
    }

    // ---------- рисование ----------
    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val t = (now - t0) / 1000f
        val cx = width / 2f + nx.value
        val pw = w.value; val ph = h.value
        if (mode == Mode.HIDDEN && pw <= pillH + 1 && confetti.isEmpty() && catStart == 0L) return
        rect.set(cx - pw / 2, topOff, cx + pw / 2, topOff + ph)
        val r = min(ph / 2, dp(34f))

        val accent = accentColor()
        if (s.glow && mode != Mode.HIDDEN && accent != 0) {
            val pulse = 0.55f + 0.25f * sin(t * 2.2f)
            glow.setShadowLayer(dp(14f), 0f, dp(2f), withAlpha(accent, (pulse * (if (mode == Mode.NIGHT) 0.5f else 1f) * 255).toInt()))
            c.drawRoundRect(rect, r, r, glow)
        }
        c.drawRoundRect(rect, r, r, black)

        val a = (fade.value.coerceIn(0f, 1f) * 255).toInt()
        c.save()
        path.reset(); path.addRoundRect(rect, r, r, Path.Direction.CW); c.clipPath(path)
        when (mode) {
            Mode.NIGHT -> drawNight(c, t)
            Mode.COMPACT -> drawCompact(c, t, a)
            Mode.EXPANDED -> drawExpanded(c, t, a)
            else -> {}
        }
        if (catStart > 0) drawCat(c, now)
        c.restore()
        drawConfetti(c)
    }

    private fun accentColor(): Int = when (val k = content) {
        is Content.Music -> k.color.takeIf { it != 0 } ?: GLOW_FALLBACK
        is Content.Charging -> 0xFF34C759.toInt()
        is Content.Timer -> if (k.isCall) 0xFF34C759.toInt() else 0xFFFF9F0A.toInt()
        else -> if (mode == Mode.NIGHT) 0xFF5E7CE2.toInt() else 0
    }

    private fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    private fun drawNight(c: Canvas, t: Float) {
        val breath = 0.5f + 0.5f * sin(t * 1.3f)
        text.textSize = dp(9f) + breath * dp(2f)
        text.color = withAlpha(0xFF8FA6FF.toInt(), (90 + breath * 140).toInt())
        val x = rect.right - dp(16f); val y = rect.centerY() + dp(3f) - breath * dp(3f)
        c.drawText("z", x, y, text)
        text.textSize = dp(7f); c.drawText("z", x + dp(6f), y - dp(6f), text)
        text.color = Color.WHITE
    }

    private fun drawCompact(c: Canvas, t: Float, a: Int) {
        val cy = rect.centerY(); val lx = rect.left + rect.height() / 2; val rx = rect.right - rect.height() / 2
        when (val k = content) {
            is Content.Music -> {
                val art = ctl.media.art
                val rr = rect.height() / 2 - dp(5f)
                if (art != null && k.color != 0xFFE0457B.toInt()) drawArt(c, art, RectF(lx - rr, cy - rr, lx + rr, cy + rr), rr, a)
                else { fill.color = withAlpha(accentColor(), a); c.drawCircle(lx, cy, rr, fill); text.color = withAlpha(Color.WHITE, a); text.textSize = dp(11f); text.textAlign = Paint.Align.CENTER; c.drawText("♪", lx, cy + dp(4f), text); text.textAlign = Paint.Align.LEFT }
                drawWave(c, rx + dp(4f), cy, t, k.playing, accentColor(), a)
            }
            is Content.Charging -> {
                drawBattery(c, lx + dp(4f), cy, k.level, a)
                bold.textSize = dp(13f); bold.color = withAlpha(0xFF34C759.toInt(), a); bold.textAlign = Paint.Align.RIGHT
                c.drawText(if (k.full) "100% 🎉" else "${k.level}%", rect.right - dp(14f), cy + dp(5f), bold); bold.textAlign = Paint.Align.LEFT
            }
            is Content.Timer -> {
                val col = accentColor()
                if (k.isCall) { val ring = (t % 1.2f) / 1.2f; fill.color = withAlpha(col, ((1 - ring) * a * 0.6f).toInt()); c.drawCircle(lx, cy, dp(7f) + ring * dp(6f), fill); fill.color = withAlpha(col, a); c.drawCircle(lx, cy, dp(7f), fill) }
                else drawClock(c, lx, cy, dp(7f), col, a)
                bold.textSize = dp(13f); bold.color = withAlpha(col, a); bold.textAlign = Paint.Align.RIGHT
                c.drawText(fmt(timerShownMs(k, System.currentTimeMillis())), rect.right - dp(12f), cy + dp(4.5f), bold); bold.textAlign = Paint.Align.LEFT
            }
            else -> {}
        }
    }

    private fun drawExpanded(c: Canvas, t: Float, a: Int) {
        buttons.clear()
        val p = dp(18f)
        when (val k = content) {
            is Content.Music -> {
                val art = RectF(rect.left + p, rect.top + p, rect.left + p + dp(60f), rect.top + p + dp(60f))
                val bmp = ctl.media.art
                if (bmp != null && k.color != 0xFFE0457B.toInt()) drawArt(c, bmp, art, dp(14f), a) else { fill.color = withAlpha(accentColor(), a); c.drawRoundRect(art, dp(14f), dp(14f), fill) }
                val tx = art.right + dp(14f); val tw = rect.right - p - tx - dp(30f)
                bold.textSize = dp(16f); bold.color = withAlpha(Color.WHITE, a)
                c.drawText(TextUtils.ellipsize(k.title, bold, tw, TextUtils.TruncateAt.END).toString(), tx, art.top + dp(26f), bold)
                text.textSize = dp(13f); text.color = withAlpha(0xFFAAAAAA.toInt(), a)
                c.drawText(TextUtils.ellipsize(k.artist, text, tw, TextUtils.TruncateAt.END).toString(), tx, art.top + dp(48f), text)
                drawWave(c, rect.right - p - dp(10f), art.top + dp(20f), t, k.playing, accentColor(), a)
                // прогресс
                val py = art.bottom + dp(18f); val pl = rect.left + p; val pr = rect.right - p
                stroke.strokeWidth = dp(4f); stroke.color = withAlpha(0xFF3A3A3C.toInt(), a); c.drawLine(pl, py, pr, py, stroke)
                val frac = if (k.durationMs > 0) (k.positionMs.toFloat() / k.durationMs).coerceIn(0f, 1f) else 0f
                stroke.color = withAlpha(Color.WHITE, a); c.drawLine(pl, py, pl + (pr - pl) * frac, py, stroke)
                buttons["seek"] = RectF(pl, py - dp(12f), pr, py + dp(12f))
                text.textSize = dp(10f); text.color = withAlpha(0xFF8E8E93.toInt(), a)
                c.drawText(fmt(k.positionMs), pl, py + dp(16f), text)
                text.textAlign = Paint.Align.RIGHT; c.drawText(if (k.durationMs > 0) fmt(k.durationMs) else "", pr, py + dp(16f), text); text.textAlign = Paint.Align.LEFT
                // кнопки
                val by = rect.bottom - p - dp(12f); val cx = rect.centerX()
                drawPrevNext(c, cx - dp(72f), by, false, a); buttons["prev"] = RectF(cx - dp(96f), by - dp(22f), cx - dp(48f), by + dp(22f))
                drawPlay(c, cx, by, k.playing, a); buttons["play"] = RectF(cx - dp(24f), by - dp(22f), cx + dp(24f), by + dp(22f))
                drawPrevNext(c, cx + dp(72f), by, true, a); buttons["next"] = RectF(cx + dp(48f), by - dp(22f), cx + dp(96f), by + dp(22f))
            }
            is Content.Charging -> {
                drawBattery(c, rect.left + p + dp(10f), rect.centerY(), k.level, a, big = true)
                bold.textSize = dp(28f); bold.color = withAlpha(0xFF34C759.toInt(), a)
                c.drawText("${k.level}%", rect.left + p + dp(54f), rect.centerY() + dp(4f), bold)
                text.textSize = dp(13f); text.color = withAlpha(0xFFAAAAAA.toInt(), a)
                c.drawText(if (k.full) "Заряжено полностью 🎉" else "Заряжается", rect.left + p + dp(54f), rect.centerY() + dp(24f), text)
            }
            is Content.Timer -> {
                val col = accentColor()
                if (k.isCall) { fill.color = withAlpha(col, a); c.drawCircle(rect.left + p + dp(18f), rect.centerY(), dp(18f), fill) }
                else drawClock(c, rect.left + p + dp(18f), rect.centerY(), dp(18f), col, a)
                text.textSize = dp(13f); text.color = withAlpha(0xFFAAAAAA.toInt(), a)
                c.drawText(TextUtils.ellipsize(k.label.ifBlank { if (k.isCall) "Звонок" else "Таймер" }, text, rect.width() / 2, TextUtils.TruncateAt.END).toString(), rect.left + p + dp(48f), rect.centerY() - dp(10f), text)
                bold.textSize = dp(30f); bold.color = withAlpha(col, a)
                c.drawText(fmt(timerShownMs(k, System.currentTimeMillis())), rect.left + p + dp(48f), rect.centerY() + dp(22f), bold)
            }
            else -> {}
        }
    }

    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private fun drawArt(c: Canvas, b: Bitmap, dst: RectF, r: Float, a: Int) {
        c.save(); val p = Path(); p.addRoundRect(dst, r, r, Path.Direction.CW); c.clipPath(p)
        artPaint.alpha = a; c.drawBitmap(b, null, dst, artPaint); c.restore()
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

    private fun drawBattery(c: Canvas, x: Float, cy: Float, level: Int, a: Int, big: Boolean = false) {
        val k = if (big) 1.8f else 1f
        val bw = dp(20f) * k; val bh = dp(10f) * k
        val b = RectF(x - bw / 2, cy - bh / 2, x + bw / 2, cy + bh / 2)
        stroke.strokeWidth = dp(1.5f); stroke.color = withAlpha(0xFF34C759.toInt(), a); c.drawRoundRect(b, dp(3f), dp(3f), stroke)
        fill.color = withAlpha(0xFF34C759.toInt(), a)
        c.drawRect(b.right, cy - bh / 5, b.right + dp(2f) * k, cy + bh / 5, fill)
        val shimmer = 0.85f + 0.15f * sin((SystemClock.uptimeMillis() - t0) / 300f)
        val fw = (b.width() - dp(3f)) * (level / 100f) * shimmer
        c.drawRoundRect(b.left + dp(1.5f), b.top + dp(1.5f), b.left + dp(1.5f) + fw, b.bottom - dp(1.5f), dp(2f), dp(2f), fill)
    }

    private fun drawClock(c: Canvas, x: Float, y: Float, r: Float, col: Int, a: Int) {
        stroke.strokeWidth = r / 4f; stroke.color = withAlpha(col, a); c.drawCircle(x, y, r, stroke)
        val ang = (System.currentTimeMillis() % 60_000) / 60_000f * 2 * PI.toFloat() - PI.toFloat() / 2
        c.drawLine(x, y, x + cos(ang) * r * 0.65f, y + sin(ang) * r * 0.65f, stroke)
    }

    private fun drawPlay(c: Canvas, x: Float, y: Float, playing: Boolean, a: Int) {
        fill.color = withAlpha(Color.WHITE, a)
        if (playing) { c.drawRoundRect(x - dp(9f), y - dp(11f), x - dp(3f), y + dp(11f), dp(2f), dp(2f), fill); c.drawRoundRect(x + dp(3f), y - dp(11f), x + dp(9f), y + dp(11f), dp(2f), dp(2f), fill) }
        else { val p = Path(); p.moveTo(x - dp(8f), y - dp(12f)); p.lineTo(x + dp(12f), y); p.lineTo(x - dp(8f), y + dp(12f)); p.close(); c.drawPath(p, fill) }
    }

    private fun drawPrevNext(c: Canvas, x: Float, y: Float, next: Boolean, a: Int) {
        fill.color = withAlpha(Color.WHITE, a)
        val dir = if (next) 1 else -1
        for (o in 0..1) {
            val p = Path(); val ox = x + dir * (o * dp(10f) - dp(5f))
            p.moveTo(ox - dir * dp(8f), y - dp(9f)); p.lineTo(ox + dir * dp(6f), y); p.lineTo(ox - dir * dp(8f), y + dp(9f)); p.close(); c.drawPath(p, fill)
        }
    }

    // ---------- котик-пасхалка ----------
    private val catSprite = arrayOf(
        "X.....X.", "XX...XX.", "XXXXXXX.", "XOXXXOX.", "XXXPXXX.", ".XXXXXXX", ".XXXXXXX", ".X.X.X.X",
    )
    private val catSprite2 = arrayOf(
        "X.....X.", "XX...XX.", "XXXXXXX.", "XOXXXOX.", "XXXPXXX.", ".XXXXXXX", ".XXXXXXX", "X.X.X.X.",
    )
    fun startCat() { if (!s.cat) return; catStart = SystemClock.uptimeMillis(); if (mode == Mode.HIDDEN) { mode = Mode.NIGHT; retarget() }; kick() }
    private fun drawCat(c: Canvas, now: Long) {
        val p = ((now - catStart) / 2600f).coerceIn(0f, 1f)
        val px = dp(2.4f); val size = px * 8
        val x = rect.left - size + (rect.width() + size) * p
        val y = rect.centerY() - size / 2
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
        val cols = intArrayOf(0xFF34C759.toInt(), 0xFFFFD60A.toInt(), 0xFFFF375F.toInt(), 0xFF0A84FF.toInt(), 0xFFBF5AF2.toInt())
        repeat(70) {
            val ang = Random.nextFloat() * PI.toFloat() * 2f
            val sp = dp(50f) + Random.nextFloat() * dp(150f)
            confetti.add(floatArrayOf(0f, -h.value / 2, cos(ang) * sp * 1.4f, sin(ang) * sp - dp(60f), cols[it % cols.size].toFloat(), Random.nextFloat() * 360f))
        }
        updateWindow(); kick()
    }
    private fun stepConfetti(dt: Float) {
        if (confetti.isEmpty()) return
        if (!confettiActive()) { confetti.clear(); confettiStart = 0; updateWindow(); return }
        for (p in confetti) { p[0] += p[2] * dt; p[1] += p[3] * dt; p[3] += dp(110f) * dt; p[2] *= 0.99f; p[5] += 360f * dt }
    }
    private fun drawConfetti(c: Canvas) {
        if (confetti.isEmpty()) return
        val fadeA = (1f - (SystemClock.uptimeMillis() - confettiStart) / 4000f).coerceIn(0f, 1f)
        val ox = width / 2f; val oy = topOff + h.value
        for (p in confetti) {
            fill.color = withAlpha(p[4].toInt(), (fadeA * 255).toInt())
            c.save(); c.translate(ox + p[0], oy + p[1]); c.rotate(p[5]); c.drawRect(-dp(3f), -dp(1.5f), dp(3f), dp(1.5f), fill); c.restore()
        }
    }

    // ---------- касания ----------
    private var downX = 0f; private var downY = 0f; private var downT = 0L; private var longDone = false
    private val longPress = Runnable { ctl.guard { if (s.longPress && content !is Content.Idle) { longDone = true; performHapticFeedback(0); ctl.openFor(content); collapse() } } }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        ctl.guard {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> if (mode == Mode.EXPANDED) collapse()
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; downT = SystemClock.uptimeMillis(); longDone = false; postDelayed(longPress, 450) }
                MotionEvent.ACTION_MOVE -> if (abs(e.x - downX) > dp(12f)) { removeCallbacks(longPress); nx.target = ((e.x - downX) * 0.25f).coerceIn(-dp(24f), dp(24f)); kick() }
                MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); nx.target = 0f; kick() }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPress); nx.target = 0f; kick()
                    if (longDone) return@guard
                    val dx = e.x - downX
                    if (abs(dx) > dp(40f) && s.swipe && content is Content.Music) {
                        if (dx < 0) ctl.media.next() else ctl.media.prev()
                        nx.velocity = if (dx < 0) -dp(900f) else dp(900f); performHapticFeedback(1)
                    } else onTap(e.x, e.y)
                }
            }
        }
        return true
    }

    private fun onTap(x: Float, y: Float) {
        if (s.cat && taps.tap(SystemClock.uptimeMillis())) { startCat(); return }
        when (mode) {
            Mode.COMPACT -> { mode = Mode.EXPANDED; expandedAt = SystemClock.uptimeMillis(); retarget(); kick() }
            Mode.EXPANDED -> {
                val hit = buttons.entries.firstOrNull { it.value.contains(x, y) }?.key
                when (hit) {
                    "play" -> ctl.media.playPause(); "next" -> ctl.media.next(); "prev" -> ctl.media.prev()
                    "seek" -> { val r = buttons["seek"]!!; (content as? Content.Music)?.let { m -> ctl.media.seekTo(((x - r.left) / r.width() * m.durationMs).toLong()) } }
                    null -> collapse()
                }
                expandedAt = SystemClock.uptimeMillis()
                if (hit != null) performHapticFeedback(1)
            }
            else -> {}
        }
    }

    private fun collapse() { if (mode == Mode.EXPANDED) { mode = Mode.COMPACT; retarget(); kick() } }
}
