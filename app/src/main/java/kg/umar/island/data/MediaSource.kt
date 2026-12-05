package kg.umar.island.data

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import android.os.SystemClock
import de.robv.android.xposed.XposedBridge
import kg.umar.island.core.Content
import kg.umar.island.core.findLike
import kg.umar.island.core.glowColor

class MediaSource(private val ctx: Context, private val onChange: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private var ctrl: MediaController? = null
    var art: Bitmap? = null; private set
    private var color = 0
    private var artKey: Any? = null
    private var artSig = 0
    private var meta: MediaMetadata? = null   // держим сами: каждый вызов c.metadata отдаёт ту же обложку новым объектом
    private var pausedAt = 0L

    // лайк и перемешка
    private var trackId = ""
    private var likeGuess: Boolean? = null
    private var likeGuessUntil = 0L
    private var extra: IBinder? = null
    private var shuffleMode: Int? = null       // из сессии (0 — выкл)
    private var shuffleGuess: Boolean? = null  // если сессия не говорит, помним сами
    private var shuffleAsked = 0L

    private val cb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { onChange() }
        override fun onMetadataChanged(metadata: MediaMetadata?) { meta = metadata; askShuffle(); onChange() }
        override fun onSessionDestroyed() { pick() }
    }
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick() }

    fun start() {
        msm.addOnActiveSessionsChangedListener(sessionsListener, null as ComponentName?, main)
        pick()
    }

    private fun pick() {
        val list = try { msm.getActiveSessions(null) } catch (t: Throwable) { emptyList() }
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull { it.metadata != null }
        if (best?.sessionToken != ctrl?.sessionToken) {
            ctrl?.unregisterCallback(cb)
            ctrl = best
            meta = best?.metadata
            extra = null; shuffleMode = null; shuffleGuess = null
            best?.registerCallback(cb, main)
            best?.let(::fetchExtraBinder)
        }
        onChange()
    }

    /** null, если играть нечего или пауза дольше минуты. */
    fun current(): Content.Music? {
        val c = ctrl ?: return null
        val md = meta ?: c.metadata?.also { meta = it } ?: return null
        val st = c.playbackState
        val playing = st?.state == PlaybackState.STATE_PLAYING || st?.state == PlaybackState.STATE_BUFFERING
        val now = SystemClock.elapsedRealtime()
        if (playing) pausedAt = 0 else { if (pausedAt == 0L) pausedAt = now; if (now - pausedAt > 60_000) return null }
        val bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (bmp !== artKey) {
            artKey = bmp
            val px = try {
                bmp?.let { val s = Bitmap.createScaledBitmap(it.copy(Bitmap.Config.ARGB_8888, false), 24, 24, true); IntArray(576).also { p -> s.getPixels(p, 0, 24, 0, 0, 24, 24) } }
            } catch (t: Throwable) { null }
            val sig = px?.contentHashCode() ?: 0
            // та же картинка, присланная заново, — не новая обложка (иначе она «пульсирует»)
            if (sig != artSig || art == null || bmp == null) { artSig = sig; art = bmp; color = glowColor(px) }
        }
        var pos = st?.position ?: 0L
        if (playing && st != null && st.lastPositionUpdateTime > 0) pos += ((now - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val id = "$title|$artist"
        if (id != trackId) { trackId = id; likeGuess = null; likeGuessUntil = 0 }
        return Content.Music(
            title, artist, playing, pos.coerceIn(0, if (dur > 0) dur else Long.MAX_VALUE), dur, color, c.packageName,
            liked = likedNow(c, md), shuffle = shuffleNow(st),
        )
    }

    // ---------- лайк ----------
    private fun likeAction(c: MediaController): Pair<PlaybackState.CustomAction, Boolean?>? {
        val acts = c.playbackState?.customActions ?: return null
        val r = findLike(acts.map { it.name?.toString() ?: "" }) ?: return null
        return acts[r.first] to r.second
    }

    private fun likedNow(c: MediaController, md: MediaMetadata): Boolean? {
        val la = likeAction(c)
        val heart = c.ratingType == Rating.RATING_HEART
        if (la == null && !heart) return null
        if (likeGuess != null && SystemClock.uptimeMillis() < likeGuessUntil) return likeGuess
        val known = la?.second ?: (if (heart) md.getRating(MediaMetadata.METADATA_KEY_USER_RATING)?.takeIf { it.isRated }?.hasHeart() else null)
        return known ?: likeGuess ?: false
    }

    fun toggleLike() {
        val c = ctrl ?: return
        val md = c.metadata ?: return
        val cur = likedNow(c, md) ?: return
        val la = likeAction(c)
        if (la != null) c.transportControls.sendCustomAction(la.first, null)
        else c.transportControls.setRating(Rating.newHeartRating(!cur))
        likeGuess = !cur; likeGuessUntil = SystemClock.uptimeMillis() + 1500
        onChange()
    }

    // ---------- перемешка ----------
    // Плееры на androidx.media отдают режим через «дополнительный binder» сессии.
    private fun fetchExtraBinder(c: MediaController) {
        try {
            c.sendCommand("android.support.v4.media.session.command.GET_EXTRA_BINDER", null, object : ResultReceiver(main) {
                override fun onReceiveResult(code: Int, data: Bundle?) {
                    extra = try { data?.getBinder("android.support.v4.media.session.EXTRA_BINDER") } catch (t: Throwable) { null }
                    askShuffle(force = true)
                    XposedBridge.log("HyperIsland shuffle: binder=${extra != null} mode=$shuffleMode")
                    onChange()
                }
            })
        } catch (t: Throwable) { }
    }

    private fun askShuffle(force: Boolean = false) {
        val b = extra ?: return
        val now = SystemClock.uptimeMillis()
        if (!force && now - shuffleAsked < 300) return
        shuffleAsked = now
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            d.writeInterfaceToken("android.support.v4.media.session.IMediaSession")
            b.transact(47 /* getShuffleMode */, d, r, 0)
            r.readException()
            shuffleMode = r.readInt().takeIf { it in 0..2 }
        } catch (t: Throwable) { shuffleMode = null } finally { d.recycle(); r.recycle() }
    }

    private fun shuffleNow(st: PlaybackState?): Boolean? {
        shuffleMode?.let { return shuffleGuess ?: (it != 0) }
        val can = st != null && (st.actions and (1L shl 21)) != 0L   // ACTION_SET_SHUFFLE_MODE
        return if (can) (shuffleGuess ?: false) else null
    }

    fun toggleShuffle() {
        val c = ctrl ?: return
        val cur = shuffleNow(c.playbackState) ?: return
        val args = Bundle().apply { putInt("android.support.v4.media.session.action.ARGUMENT_SHUFFLE_MODE", if (cur) 0 else 1) }
        c.transportControls.sendCustomAction("android.support.v4.media.session.action.SET_SHUFFLE_MODE", args)
        shuffleGuess = !cur
        main.postDelayed({ askShuffle(force = true); if (shuffleMode != null) shuffleGuess = null; onChange() }, 500)
        onChange()
    }

    fun playPause() { val c = ctrl ?: return; if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play() }
    fun next() { ctrl?.transportControls?.skipToNext() }
    fun prev() { ctrl?.transportControls?.skipToPrevious() }
    fun seekTo(ms: Long) { ctrl?.transportControls?.seekTo(ms) }
    fun openApp() { ctrl?.sessionActivity?.let { sendPI(ctx, it) } ?: ctrl?.packageName?.let { openPkg(ctx, it) } }
}

fun sendPI(ctx: Context, pi: PendingIntent) {
    try {
        val o = ActivityOptions.makeBasic()
        if (android.os.Build.VERSION.SDK_INT >= 34) o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        pi.send(ctx, 0, null, null, null, null, o.toBundle())
    } catch (t: Throwable) { }
}

fun openPkg(ctx: Context, pkg: String) {
    try { ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK); ctx.startActivity(it) } } catch (t: Throwable) { }
}