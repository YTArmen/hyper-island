package kg.umar.island.data

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import kg.umar.island.core.Content
import kg.umar.island.core.NotifInfo
import kg.umar.island.core.toMessage
import kg.umar.island.core.toSteady
import java.util.concurrent.ConcurrentHashMap

/** Кнопка из уведомления. tone: 0 обычная, 1 красная (сбросить), 2 зелёная (ответить). */
/** tone: 0 обычная, 1 красная (сбросить), 2 зелёная (ответить), 3 динамик. run — запасной способ, если кнопки в уведомлении нет. */
class Act(val label: String, val pi: PendingIntent?, val tone: Int, val run: (() -> Unit)? = null)
class Entry(val content: Content, val open: PendingIntent?, val acts: List<Act>)

object NotifSource {
    private val main = Handler(Looper.getMainLooper())
    val live = ConcurrentHashMap<String, Entry>()
    var onChange: (() -> Unit)? = null
    var onNotice: ((Content.Notice, PendingIntent?) -> Unit)? = null
    var hooked = false
    private val lastMsg = HashMap<String, Long>()

    fun hook(cl: ClassLoader) {
        val cls = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.NotificationListener", cl)
            ?: run { XposedBridge.log("HyperIsland: NotificationListener not found"); return }
        XposedBridge.hookAllMethods(cls, "onNotificationPosted", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try {
                    val sbn = param.args.firstOrNull() as? StatusBarNotification ?: return
                    posted(sbn, param.args.getOrNull(1) as? NotificationListenerService.RankingMap)
                } catch (t: Throwable) { XposedBridge.log(t) }
            }
        })
        XposedBridge.hookAllMethods(cls, "onNotificationRemoved", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try { (param.args.firstOrNull() as? StatusBarNotification)?.let { gone(live.remove(it.key)) } } catch (t: Throwable) { XposedBridge.log(t) }
            }
        })
        hooked = true
    }

    private fun posted(sbn: StatusBarNotification, ranks: NotificationListenerService.RankingMap?) {
        val n = sbn.notification
        val ex = n.extras
        val template = ex.getString(Notification.EXTRA_TEMPLATE) ?: ""
        val info = NotifInfo(
            pkg = sbn.packageName, key = sbn.key,
            showChrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER),
            countDown = ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
            whenMs = n.`when`, title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "",
            category = n.category,
            isMedia = ex.containsKey(Notification.EXTRA_MEDIA_SESSION) || template.contains("MediaStyle"),
            ongoing = sbn.isOngoing,
            text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "",
            progress = ex.getInt(Notification.EXTRA_PROGRESS), progressMax = ex.getInt(Notification.EXTRA_PROGRESS_MAX),
            indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE),
            isMessage = template.contains("MessagingStyle") || n.category == Notification.CATEGORY_MESSAGE ||
                n.category == Notification.CATEGORY_EMAIL || n.category == Notification.CATEGORY_SOCIAL,
            isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
        )
        val steady = toSteady(info)
        if (steady != null) { live[sbn.key] = Entry(steady, n.contentIntent, actions(n)); fire(); return }
        gone(live.remove(sbn.key))
        val msg = toMessage(info, SystemClock.uptimeMillis()) ?: return
        if (!loud(sbn.key, ranks)) return
        val now = SystemClock.uptimeMillis()
        if (now - (lastMsg[sbn.key] ?: 0L) < 1500) return
        lastMsg[sbn.key] = now
        if (lastMsg.size > 200) lastMsg.clear()
        val open = n.contentIntent
        main.post { onNotice?.invoke(msg, open) }
    }

    /** Только уведомления, которые и так «звучат» (не тихие и не под «Не беспокоить»). */
    private fun loud(key: String, ranks: NotificationListenerService.RankingMap?): Boolean {
        if (ranks == null) return true
        val r = NotificationListenerService.Ranking()
        if (!ranks.getRanking(key, r)) return true
        return r.importance >= NotificationManager.IMPORTANCE_DEFAULT && r.matchesInterruptionFilter() && !r.isSuspended
    }

    /** Загрузка исчезла почти на 100% → всплывашка «Готово». */
    private fun gone(e: Entry?) {
        if (e == null) return
        val p = e.content as? Content.Progress
        if (p != null && p.percent >= 90) {
            val done = Content.Notice(Content.Notice.Kind.DONE, p.pkg, "Готово", p.title, SystemClock.uptimeMillis() + 2500)
            main.post { onNotice?.invoke(done, null) }
        }
        fire()
    }

    private fun actions(n: Notification): List<Act> {
        val out = ArrayList<Act>()
        @Suppress("DEPRECATION")
        fun pi(k: String): PendingIntent? = try { n.extras.getParcelable<PendingIntent>(k) } catch (t: Throwable) { null }
        pi("android.answerIntent")?.let { out += Act("Ответить", it, 2) }
        (pi("android.hangUpIntent") ?: pi("android.declineIntent"))?.let { out += Act(if (out.isEmpty()) "Завершить" else "Отклонить", it, 1) }
        for (a in n.actions ?: emptyArray()) {
            if (out.size >= 4) break
            val label = a.title?.toString()?.trim().orEmpty()
            val p = a.actionIntent ?: continue
            if (label.isEmpty() || !a.remoteInputs.isNullOrEmpty()) continue
            val l = label.lowercase()
            val tone = when {
                listOf("динамик", "громк", "speaker").any { l.contains(it) } -> 3
                listOf("заверш", "отклон", "сброс", "hang", "decline", "end", "удал", "стоп", "stop", "cancel", "отмен").any { l.contains(it) } -> 1
                listOf("ответ", "answer", "принять").any { l.contains(it) } -> 2
                else -> 0
            }
            if (tone != 0 && out.any { it.tone == tone }) continue
            out += Act(label, p, tone)
        }
        return out
    }

    private fun fire() { main.post { onChange?.invoke() } }
}