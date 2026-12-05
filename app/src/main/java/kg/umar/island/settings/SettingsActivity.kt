package kg.umar.island.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import kg.umar.island.core.Keys

class SettingsActivity : Activity() {
    private lateinit var prefs: SharedPreferences

    @Suppress("DEPRECATION")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = try { getSharedPreferences(Keys.FILE, Context.MODE_WORLD_READABLE) } catch (t: Throwable) { getSharedPreferences(Keys.FILE, MODE_PRIVATE) }
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (48 * d).toInt(), (20 * d).toInt(), (24 * d).toInt()) }
        root.addView(TextView(this).apply { text = "🏝 HyperIsland"; textSize = 26f; setTextColor(Color.WHITE) })
        root.addView(TextView(this).apply { text = "Свой динамический остров. Включи модуль в Vector (область: Системный интерфейс) и перезапусти SystemUI."; textSize = 13f; setTextColor(0xFFAAAAAA.toInt()); setPadding(0, (6 * d).toInt(), 0, (16 * d).toInt()) })

        fun sw(key: String, title: String) = root.addView(Switch(this).apply {
            text = title; textSize = 16f; setTextColor(Color.WHITE); isChecked = prefs.getBoolean(key, true)
            setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean(key, v).apply(); push() }
        })
        sw(Keys.ENABLED, "Остров включён")
        sw(Keys.GLOW, "Свечение цветом обложки")
        sw(Keys.JELLY, "Желейная пружина")
        sw(Keys.SWIPE, "Свайп по острову — сменить трек")
        sw(Keys.LONGPRESS, "Долгое нажатие — открыть приложение")
        sw(Keys.NIGHT, "Ночью остров спит (00–07)")
        sw(Keys.CAT, "Пасхалка: 5 тапов — котик")
        sw(Keys.CONFETTI, "Салют на 100% зарядки")
        sw(Keys.FLY, "Логотип перелетает в остров и обратно")
        sw(Keys.HIDE_FG, "Прятать, пока само приложение открыто")
        sw(Keys.BUBBLE, "Второе дело — пузырьком рядом")
        sw(Keys.NOTICES, "Всплывашки: сообщения, наушники, звук")

        fun seek(key: String, title: String, min: Float, max: Float) {
            root.addView(TextView(this).apply { text = title; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, (14 * d).toInt(), 0, 0) })
            root.addView(SeekBar(this).apply {
                this.max = 100; progress = ((prefs.getFloat(key, 1f) - min) / (max - min) * 100).toInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { if (u) { prefs.edit().putFloat(key, min + (max - min) * p / 100f).apply(); push() } }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            })
        }
        seek(Keys.SCALE, "Размер", 0.8f, 1.3f)
        seek(Keys.SPEED, "Скорость анимации", 0.6f, 1.6f)

        // ---- тонкая подгонка: шаг 1 пиксель ----
        root.addView(TextView(this).apply { text = "Тонкая подгонка (в пикселях)"; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, (22 * d).toInt(), 0, (2 * d).toInt()) })
        root.addView(TextView(this).apply { text = "Если остров не попадает на камеру или задевает значки. Держи кнопку — меняется быстрее."; textSize = 12f; setTextColor(0xFFAAAAAA.toInt()) })
        val tuneViews = ArrayList<() -> Unit>()
        fun tune(key: String, title: String, lo: Float, hi: Float) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, (6 * d).toInt(), 0, 0) }
            val label = TextView(this).apply { textSize = 15f; setTextColor(Color.WHITE) }
            fun show() { val v = prefs.getFloat(key, 0f).toInt(); label.text = title + ":  " + (if (v > 0) "+" else "") + v }
            fun step(by: Int) { prefs.edit().putFloat(key, (prefs.getFloat(key, 0f) + by).coerceIn(lo, hi)).apply(); show(); push() }
            fun btn(t: String, by: Int) = Button(this).apply {
                text = t; textSize = 18f; minWidth = (56 * d).toInt(); minimumWidth = (56 * d).toInt()
                setOnClickListener { step(by) }
                val rep = object : Runnable { override fun run() { step(by * 2); postDelayed(this, 60) } }
                setOnLongClickListener { post(rep); true }
                setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_UP || e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) removeCallbacks(rep); false }
            }
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btn("−", -1)); row.addView(btn("+", 1))
            root.addView(row); show(); tuneViews.add(::show)
        }
        tune(Keys.OFF_X, "Влево / вправо", -300f, 300f)
        tune(Keys.OFF_Y, "Вверх / вниз", -40f, 200f)
        tune(Keys.ADD_W, "Ширина", -150f, 200f)
        tune(Keys.ADD_H, "Высота", -30f, 60f)
        root.addView(Button(this).apply {
            text = "Сбросить подгонку"; isAllCaps = false
            setOnClickListener { val e = prefs.edit(); Keys.TUNE.forEach { e.putFloat(it, 0f) }; e.apply(); tuneViews.forEach { it() }; push() }
        })

        root.addView(TextView(this).apply { text = "Показать для проверки:"; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, (18 * d).toInt(), 0, (6 * d).toInt()) })
        val grid = GridLayout(this).apply { columnCount = 3 }
        listOf("music" to "🎵 Музыка", "charge" to "🔋 Зарядка", "full" to "🎉 Салют", "timer" to "⏱ Таймер", "call" to "📞 Звонок", "incoming" to "📲 Входящий", "cat" to "🐱 Котик",
            "fly" to "🚀 Перелёт", "two" to "🫧 Два дела", "msg" to "💬 Сообщение", "bt" to "🎧 Наушники", "silent" to "🔕 Тихо",
            "progress" to "⬇️ Загрузка", "done" to "✅ Готово", "nav" to "🧭 Навигатор").forEach { (w, t) ->
            grid.addView(Button(this).apply { text = t; isAllCaps = false; setOnClickListener { sendBroadcast(Intent(Keys.ACTION_DEMO).setPackage("com.android.systemui").putExtra("what", w)) } })
        }
        root.addView(grid)
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF000000.toInt()); addView(root) })
        window.statusBarColor = Color.BLACK
    }

    private fun push() {
        val i = Intent(Keys.ACTION_RELOAD).setPackage("com.android.systemui")
        for (k in Keys.BOOLS) i.putExtra(k, prefs.getBoolean(k, true))
        i.putExtra(Keys.SCALE, prefs.getFloat(Keys.SCALE, 1f)); i.putExtra(Keys.SPEED, prefs.getFloat(Keys.SPEED, 1f))
        for (k in Keys.TUNE) i.putExtra(k, prefs.getFloat(k, 0f))
        sendBroadcast(i)
    }
}