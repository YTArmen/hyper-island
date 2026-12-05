package kg.umar.island.hook

import android.app.Application
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kg.umar.island.data.NotifSource

class Entry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName != "com.android.systemui") return
        try { NotifSource.hook(lp.classLoader) } catch (t: Throwable) { XposedBridge.log("HyperIsland notif hook: $t") }
        XposedHelpers.findAndHookMethod(Application::class.java, "onCreate", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val app = param.thisObject as? Application ?: return
                if (started) return
                started = true
                Handler(Looper.getMainLooper()).postDelayed({ IslandController.start(app) }, 4000)
            }
        })
    }

    companion object { @Volatile var started = false }
}
