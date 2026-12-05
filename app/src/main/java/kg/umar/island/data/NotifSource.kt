package kg.umar.island.data

import android.app.Notification
import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import kg.umar.island.core.Content
import kg.umar.island.core.NotifInfo
import kg.umar.island.core.toTimer
import java.util.concurrent.ConcurrentHashMap

object NotifSource {
    private val main = Handler(Looper.getMainLooper())
    val timers = ConcurrentHashMap<String, Pair<Content.Timer, PendingIntent?>>()
    var onChange: (() -> Unit)? = null
    var hooked = false

    fun hook(cl: ClassLoader) {
        val cls = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.NotificationListener", cl)
            ?: run { XposedBridge.log("HyperIsland: NotificationListener not found"); return }
        XposedBridge.hookAllMethods(cls, "onNotificationPosted", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try { (param.args.firstOrNull() as? StatusBarNotification)?.let(::posted) } catch (t: Throwable) { XposedBridge.log(t) }
            }
        })
        XposedBridge.hookAllMethods(cls, "onNotificationRemoved", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try { (param.args.firstOrNull() as? StatusBarNotification)?.let { if (timers.remove(it.key) != null) fire() } } catch (t: Throwable) { XposedBridge.log(t) }
            }
        })
        hooked = true
    }

    private fun posted(sbn: StatusBarNotification) {
        val n = sbn.notification
        val ex = n.extras
        val info = NotifInfo(
            pkg = sbn.packageName, key = sbn.key,
            showChrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER),
            countDown = ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
            whenMs = n.`when`, title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "",
            category = n.category,
            isMedia = ex.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                (ex.getString(Notification.EXTRA_TEMPLATE) ?: "").contains("MediaStyle"),
        )
        val t = toTimer(info)
        val changed = if (t != null) { timers[sbn.key] = t to n.contentIntent; true } else timers.remove(sbn.key) != null
        if (changed) fire()
    }

    private fun fire() { main.post { onChange?.invoke() } }
}
