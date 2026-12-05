package kg.umar.island.core

import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    private val music = Content.Music("Song", "Art", true, 0, 1000, 0, "p")
    private val timer = Content.Timer(10_000, true, false, "Таймер", "clock")

    @Test fun timerBeatsMusic() = assertEquals(timer, resolve(music, Content.Charging(50, 99_999), listOf(timer), 0))
    @Test fun callBeatsTimer() {
        val call = timer.copy(isCall = true, countDown = false)
        assertEquals(call, resolve(music, null, listOf(timer, call), 0))
    }
    @Test fun chargingExpiresAfter3s() {
        val ch = Content.Charging(50, 3000)
        assertEquals(ch, resolve(music, ch, emptyList(), 2999))
        assertEquals(music, resolve(music, ch, emptyList(), 3000))
    }
    @Test fun nothingIsIdle() = assertEquals(Content.Idle, resolve(null, null, emptyList(), 0))

    @Test fun noChronoIsNull() = assertNull(toTimer(NotifInfo("p", "k", false, true, 5, "t", null)))
    @Test fun whenZeroIsNull() = assertNull(toTimer(NotifInfo("p", "k", true, true, 0, "t", null)))
    @Test fun countdownRemaining() {
        val t = toTimer(NotifInfo("p", "k", true, true, 65_000, "t", null))!!
        assertEquals(60_000, timerShownMs(t, 5_000))
        assertEquals(0, timerShownMs(t, 70_000))
    }
    @Test fun mediaNotifIsNotTimer() = assertNull(toTimer(NotifInfo("ru.yandex.music", "k", true, false, 5, "дом", null, isMedia = true)))
    @Test fun callCategory() = assertTrue(toTimer(NotifInfo("p", "k", true, false, 5, "t", "call"))!!.isCall)
    @Test fun progressPercent() {
        val p = toProgress(NotifInfo("dl", "k", false, false, 0, "file.zip", null, progress = 45, progressMax = 90))!!
        assertEquals(50, p.percent)
        assertNull(toProgress(NotifInfo("dl", "k", false, false, 0, "t", null, progress = 1, progressMax = 10, indeterminate = true)))
        assertNull(toProgress(NotifInfo("dl", "k", false, false, 0, "t", null)))
    }
    @Test fun navigationIsLive() {
        assertNotNull(toLive(NotifInfo("gis", "k", false, false, 0, "200 м", "navigation", ongoing = true)))
        assertNull(toLive(NotifInfo("gis", "k", false, false, 0, "200 м", "navigation")))
        assertTrue(toLive(NotifInfo("tel", "k", false, false, 0, "Мама", "call", ongoing = true))!!.isCall)
    }
    @Test fun messageNotice() {
        val m = toMessage(NotifInfo("tg", "k", false, false, 0, "Бекназар", "msg", text = "привет", isMessage = true), 1000)!!
        assertEquals(5000, m.untilMs); assertTrue(m.big)
        assertNull(toMessage(NotifInfo("tg", "k", false, false, 0, "Чаты", "msg", isMessage = true, isGroupSummary = true), 0))
        assertNull(toMessage(NotifInfo("tg", "k", false, false, 0, "x", null), 0))
    }
    @Test fun musicAndTimerBothListed() {
        val t = timer.copy(key = "a")
        assertEquals(listOf(t, music), resolveAll(music, null, listOf(t), null, 0))
        assertEquals(listOf(music, t), resolveAll(music, null, listOf(t), null, 0, pinned = "music"))
    }
    @Test fun noticeGoesFirstThenExpires() {
        val n = Content.Notice(Content.Notice.Kind.RINGER, "", "Без звука", "", 500)
        assertEquals(listOf(n, music), resolveAll(music, null, emptyList(), n, 0))
        assertEquals(listOf(music), resolveAll(music, null, emptyList(), n, 500))
    }
    @Test fun callBeatsPinnedMusic() {
        val call = timer.copy(isCall = true, key = "c")
        assertEquals(call, resolveAll(music, null, listOf(call), null, 0, pinned = "music").first())
    }
    @Test fun sameSlotWhenOnlyDataChanges() {
        assertEquals(slotKey(music), slotKey(music.copy(positionMs = 999, title = "Other")))
        assertNotEquals(slotKey(timer.copy(key = "a")), slotKey(timer.copy(key = "b")))
    }
    @Test fun yandexLike() {
        assertEquals(1 to false, findLike(listOf("Не нравится Не выбрано", "Нравится Не выбрано")))
        assertEquals(1 to true, findLike(listOf("Не нравится Не выбрано", "Нравится Выбрано")))
        assertEquals(0 to null, findLike(listOf("Like", "Shuffle")))
        assertNull(findLike(listOf("Dislike", "Repeat")))
    }
    @Test fun easings() {
        assertEquals(0f, easeOut(0f), 1e-4f); assertEquals(1f, easeOut(1f), 1e-4f)
        assertEquals(1f, easeOutBack(1f), 1e-4f); assertTrue((1..9).any { easeOutBack(it / 10f) > 1f })
        assertEquals(0f, stagger(0.3f, 0), 1e-4f); assertTrue(stagger(0.6f, 0) > stagger(0.6f, 2))
        assertEquals(1f, stagger(1f, 3), 1e-4f)
    }
    @Test fun fmtWorks() {
        assertEquals("4:05", fmt(245_000)); assertEquals("1:02:03", fmt(3_723_000)); assertEquals("0:00", fmt(-5))
    }

    @Test fun springSettlesWithOvershoot() {
        val s = Spring(); s.target = 1f
        var max = 0f; var t = 0f
        while (t < 2f) { s.step(1f / 60f); max = maxOf(max, s.value); t += 1f / 60f }
        assertTrue("перелёт для желе", max > 1f)
        assertEquals(1f, s.value, 0.01f)
    }

    @Test fun blackArtGivesGrey() = assertEquals(GLOW_FALLBACK, glowColor(IntArray(100) { 0xFF000000.toInt() }))
    @Test fun nullArtGivesGrey() = assertEquals(GLOW_FALLBACK, glowColor(null))
    @Test fun redArtGivesRedish() {
        val c = glowColor(IntArray(100) { 0xFFE01010.toInt() })
        assertTrue(((c shr 16) and 0xFF) > 200 && (c and 0xFF) < 40)
    }

    @Test fun night() {
        assertTrue(isNight(0)); assertTrue(isNight(6)); assertFalse(isNight(7)); assertFalse(isNight(23))
        assertTrue(isNight(23, 22, 7))
    }
    @Test fun fiveTapsFire() {
        val c = TapCounter(); assertFalse((0..3).map { c.tap(it * 100L) }.any { it }); assertTrue(c.tap(400))
    }
    @Test fun slowTapsDont() {
        val c = TapCounter(); assertFalse((0..9).map { c.tap(it * 1000L) }.any { it })
    }
}
