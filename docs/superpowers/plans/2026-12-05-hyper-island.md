# HyperIsland Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Vector/LSPosed-модуль, рисующий в SystemUI остров вокруг камеры: музыка, зарядка, таймер + 8 приколюшек.
**Architecture:** Чистая логика (пружина, приоритеты, разбор уведомлений, цвет, ночь, тапы) — пакет `core`, покрыт JUnit на JVM.
Хук создаёт окно в процессе SystemUI, источники данных кормят `IslandModel`, `IslandView` рисует на Canvas.
**Tech Stack:** Kotlin 2.2, AGP 8.12, Gradle 8.14.3, JDK 21, compileSdk 36, minSdk 34, Xposed API 82 (compileOnly), JUnit 4.
**Spec:** docs/superpowers/specs/2026-12-05-hyper-island-design.md

## Global Constraints
- Пакет `kg.umar.island`; scope `com.android.systemui`; xposedminversion 82.
- Вырез: центр X = 610 px, низ = 102 px (берётся из `DisplayCutout` на лету, эти числа — запасные).
- Приоритет: CALL/TIMER > CHARGING (3000 мс) > MUSIC > IDLE.
- Ночь 00:00–07:00. Пасхалка: 5 тапов за 1500 мс.
- Любое исключение в хуке/отрисовке → окно убрать, остров выключить до перезапуска SystemUI.
- Без кода и ресурсов Xiaomi.

## Review Focus
1. Нет медиасессий / плеер закрыт посреди трека → остров сворачивается в IDLE, без падения (тест в Task 2).
2. Таймер на паузе / уведомление без `when` → не показываем отсчёт в минус (тест в Task 3).
3. Обложка null или вся чёрная → свечение мягкое серое, не чёрное (тест в Task 4).
4. Поворот экрана / смена плотности → окно пересчитывает позицию по cutout (проверка на устройстве в Task 6).
5. Касания вне пилюли проходят к статус-бару (окно размером с пилюлю; проверка в Task 6).

---

### Task 1: Каркас проекта и сборка
**Files:** Create `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/assets/xposed_init`, `app/src/main/res/values/arrays.xml`, wrapper.
- [ ] Манифест: meta-data `xposedmodule=true`, `xposeddescription`, `xposedminversion=82`, `xposedscope=@array/scope`, `xposedsharedprefs=true`.
- [ ] `xposed_init` → `kg.umar.island.hook.Entry`.
- [ ] Run: `./gradlew assembleDebug` → BUILD SUCCESSFUL. Commit.

### Task 2: core — модель и приоритеты
**Files:** `core/IslandModel.kt`, test `core/IslandModelTest.kt`
**Produces:** `sealed class Content { Idle; Music(title, artist, playing, positionMs, durationMs, color:Int); Charging(level:Int, untilMs:Long); Timer(baseMs:Long, countDown:Boolean, paused:Boolean, label:String, pkg:String) ; Call(...) as Timer label }`,
`fun resolve(music: Content.Music?, charging: Content.Charging?, timers: List<Content.Timer>, nowMs: Long): Content`.
- [ ] Тесты: `timerBeatsMusic`, `chargingExpiresAfter3s` (untilMs < now → Music), `nothingIsIdle`, `musicNullAfterPlayerClosed → Idle`.
- [ ] Реализация, тесты зелёные, commit.

### Task 3: core — разбор уведомлений и время
**Files:** `core/TimerParse.kt`, `core/Format.kt`, tests.
**Produces:** `data class NotifInfo(pkg, key, showChrono:Boolean, countDown:Boolean, whenMs:Long, title:String, category:String?)`, `fun toTimer(n: NotifInfo): Content.Timer?`, `fun fmt(ms: Long): String` ("4:05", "1:02:03").
- [ ] Тесты: `noChronoIsNull`, `countdownRemaining`, `whenZeroIsNull`, `fmtNegativeClampsToZero` ("0:00").
- [ ] Реализация, зелёные, commit.

### Task 4: core — пружина, цвет, ночь, тапы
**Files:** `core/Spring.kt`, `core/Palette.kt`, `core/Night.kt`, `core/TapCounter.kt`, tests.
**Produces:** `class Spring(stiffness=380f, damping=0.62f){ var value; var target; fun step(dtSec: Float): Boolean /*true пока движется*/ }`;
`fun glowColor(pixels: IntArray?): Int` (средний насыщенный, null/тёмный → 0xFF9E9E9E);
`fun isNight(hour: Int): Boolean`; `class TapCounter(n=5, windowMs=1500){ fun tap(nowMs): Boolean }`.
- [ ] Тесты: `springSettles` (за 2 с |value-target|<0.01, был перелёт >target — «желе»), `blackArtGivesGrey`, `redArtGivesRedish`, `night` (0..6 true, 7 false, 23 false), `fiveTapsFire`, `slowTapsDont`.
- [ ] Реализация, зелёные, commit.

### Task 5: Источники данных (SystemUI)
**Files:** `data/MediaSource.kt`, `data/BatterySource.kt`, `data/NotifSource.kt`
**Consumes:** Task 2/3. **Produces:** каждый вызывает `onChange()`; поля `music`, `charging`, `timers`; MediaSource: `playPause() next() prev() seekTo(ms) openApp()`.
- [ ] MediaSessionManager.getActiveSessions(null) + listener, MediaController.Callback; обложка → glowColor.
- [ ] Battery: ACTION_BATTERY_CHANGED; переход в заряд → Charging(level, now+3000); 100% → флаг салюта.
- [ ] Notif: хук `com.android.systemui.statusbar.NotificationListener` onNotificationPosted/Removed → NotifInfo.
- [ ] Сборка зелёная, commit.

### Task 6: Окно и вид острова
**Files:** `hook/Entry.kt`, `hook/IslandController.kt`, `ui/IslandView.kt`, `ui/Effects.kt`
- [ ] Entry: handleLoadPackage(systemui) → хук `Application.onCreate` → IslandController.start(ctx) в try/catch.
- [ ] Окно TYPE_SECURE_SYSTEM_OVERLAY (запасной NAVIGATION_BAR_PANEL), cutout ALWAYS, NOT_FOCUSABLE, gravity TOP|CENTER; размер = пилюля+свечение.
- [ ] View: компакт/раскрыт, музыка (обложка, волна, кнопки, прогресс), зарядка, таймер; пружина; свайп = трек; долгое = открыть; ночь = дыхание; 5 тапов = котик; 100% = салют.
- [ ] На телефоне: `adb install`, включить в Vector, перезапуск SystemUI; скрин в покое, с музыкой, при зарядке, с таймером; касание вне пилюли открывает шторку. Commit.

### Task 7: Настройки
**Files:** `settings/SettingsActivity.kt`, `core/Prefs.kt`
- [ ] Переключатели 8 фишек + размер + скорость; prefs MODE_WORLD_READABLE; рассылка `kg.umar.island.RELOAD`; в SystemUI XSharedPreferences.reload().
- [ ] Проверка на телефоне: выключить «свечение» → пропало без перезагрузки. Commit.
