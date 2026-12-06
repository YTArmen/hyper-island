package kg.umar.island.hook

import android.app.Application
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kg.umar.island.data.NotifSource

class Entry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName == kg.umar.island.core.Keys.LAUNCHER_PKG) { launcher(); return }
        if (lp.packageName != "com.android.systemui" || started) return
        started = true
        XposedBridge.log("HyperIsland: loaded into SystemUI")
        val main = Handler(Looper.getMainLooper())
        var tries = 0
        // Ждём, пока появится Application SystemUI (classLoader в этот момент уже настоящий).
        val poll = object : Runnable {
            override fun run() {
                val app = currentApp()
                if (app == null) { if (++tries < 120) main.postDelayed(this, 500); return }
                try { NotifSource.hook(app.classLoader) } catch (t: Throwable) { XposedBridge.log("HyperIsland notif hook: $t") }
                main.postDelayed({ IslandController.start(app) }, 3000)
            }
        }
        main.postDelayed(poll, 500)
    }

    private fun launcher() {
        if (launcherStarted) return
        launcherStarted = true
        val main = Handler(Looper.getMainLooper())
        var tries = 0
        val poll = object : Runnable {
            override fun run() {
                val app = currentApp()
                if (app == null) { if (++tries < 120) main.postDelayed(this, 500); return }
                try { LauncherHook.install(app) } catch (t: Throwable) { XposedBridge.log("HyperIsland launcher: $t") }
            }
        }
        main.postDelayed(poll, 500)
    }

    private fun currentApp(): Application? = try {
        Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as? Application
    } catch (t: Throwable) { null }

    companion object { @Volatile var started = false; @Volatile var launcherStarted = false }
}