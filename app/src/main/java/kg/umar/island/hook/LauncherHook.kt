package kg.umar.island.hook

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.RectF
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import kg.umar.island.core.Keys
import java.util.Collections
import java.util.WeakHashMap

/**
 * Живёт в процессе лаунчера. Когда закрывается программа, у которой есть содержимое в острове,
 * подменяет цель анимации закрытия: окно сворачивается не в значок на рабочем столе, а вверх — в остров.
 * Любая ошибка здесь только отключает подмену; лаунчер работает как обычно.
 */
object LauncherHook {
    @Volatile private var pkgs: Set<String> = emptySet()
    @Volatile private var cx = 0f
    @Volatile private var cy = 0f
    @Volatile private var size = 0f
    private var active = false
    private val flagged: MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())
    private var hooks = 0

    private fun target() = RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
    private fun island(pkg: String?) = pkg != null && size > 0f && pkg in pkgs

    private fun pkgOf(t: Any?): String? = try {
        val info = t?.javaClass?.getField("taskInfo")?.get(t) as? android.app.TaskInfo
        (info?.topActivity ?: info?.baseActivity)?.packageName
    } catch (e: Throwable) { null }

    fun install(app: Application) {
        val cl = app.classLoader
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                pkgs = i.getStringArrayExtra("pkgs")?.toSet() ?: emptySet()
                cx = i.getFloatExtra("cx", 0f); cy = i.getFloatExtra("cy", 0f); size = i.getFloatExtra("size", 0f)
                if (hooks > 0) hello(c, false)
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, IntentFilter(Keys.ACTION_STATE), Context.RECEIVER_EXPORTED)
        else app.registerReceiver(rx, IntentFilter(Keys.ACTION_STATE))

        // 1) жест «домой»
        guard("swipe") {
            val h = XposedHelpers.findClassIfExists("com.android.quickstep.LauncherSwipeHandlerV2", cl) ?: return@guard
            XposedBridge.hookAllMethods(h, "createHomeAnimationFactory", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    active = try { island(pkgOf(param.args.firstOrNull { it != null && it.javaClass.name == "android.view.RemoteAnimationTarget" })) } catch (e: Throwable) { false }
                }
                override fun afterHookedMethod(param: MethodHookParam) {
                    try { if (active) param.result?.let { flagged.add(it) } } catch (e: Throwable) { }
                    active = false
                }
            })
            val rectHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    try { if (param.thisObject in flagged) param.result = target() } catch (e: Throwable) { }
                }
            }
            for (n in listOf("com.android.quickstep.SwipeUpAnimationLogic\$HomeAnimationFactory", "com.android.quickstep.LauncherSwipeHandlerV2\$3", "com.android.quickstep.LauncherSwipeHandlerV2\$4")) {
                val c = XposedHelpers.findClassIfExists(n, cl) ?: continue
                XposedBridge.hookAllMethods(c, "getWindowTargetRect", rectHook)
            }
            hooks++
        }
        // 2) кнопка/жест «назад»
        guard("back") {
            val q = XposedHelpers.findClassIfExists("com.android.launcher3.QuickstepTransitionManager", cl) ?: return@guard
            XposedBridge.hookAllMethods(q, "getClosingWindowAnimators", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    active = try {
                        val ts = param.args.firstOrNull { it is Array<*> } as? Array<*>
                        island(pkgOf(ts?.firstOrNull { t -> t != null && t.javaClass.getField("mode").getInt(t) == 1 /* закрывается */ }))
                    } catch (e: Throwable) { false }
                }
                override fun afterHookedMethod(param: MethodHookParam) { active = false }
            })
            hooks++
        }
        // общее: «где значок» → «где остров»
        guard("icon") {
            val f = XposedHelpers.findClassIfExists("com.android.launcher3.views.FloatingIconView", cl) ?: return@guard
            XposedBridge.hookAllMethods(f, "getLocationBoundsForView", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    try {
                        if (!active || param.args.getOrNull(2) == true) return   // только закрытие, не открытие
                        val t = target()
                        (param.args.firstOrNull { it is RectF } as? RectF)?.set(t)
                        (param.args.firstOrNull { it is Rect } as? Rect)?.set(0, 0, t.width().toInt(), t.height().toInt())
                    } catch (e: Throwable) { }
                }
            })
        }
        XposedBridge.log("HyperIsland launcher: hooks=$hooks")
        if (hooks > 0) hello(app, true)
    }

    private fun hello(c: Context, first: Boolean) {
        try { c.sendBroadcast(Intent(Keys.ACTION_LAUNCHER).setPackage("com.android.systemui").putExtra("first", first)) } catch (e: Throwable) { }
    }

    private fun guard(name: String, f: () -> Unit) { try { f() } catch (t: Throwable) { XposedBridge.log("HyperIsland launcher $name: $t") } }
}
