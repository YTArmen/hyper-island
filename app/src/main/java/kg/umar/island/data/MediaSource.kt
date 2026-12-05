package kg.umar.island.data

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kg.umar.island.core.Content
import kg.umar.island.core.glowColor

class MediaSource(private val ctx: Context, private val onChange: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private var ctrl: MediaController? = null
    var art: Bitmap? = null; private set
    private var color = 0
    private var artKey: Any? = null
    private var pausedAt = 0L

    private val cb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { onChange() }
        override fun onMetadataChanged(metadata: MediaMetadata?) { onChange() }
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
            best?.registerCallback(cb, main)
        }
        onChange()
    }

    /** null, если играть нечего или пауза дольше минуты. */
    fun current(): Content.Music? {
        val c = ctrl ?: return null
        val md = c.metadata ?: return null
        val st = c.playbackState
        val playing = st?.state == PlaybackState.STATE_PLAYING || st?.state == PlaybackState.STATE_BUFFERING
        val now = SystemClock.elapsedRealtime()
        if (playing) pausedAt = 0 else { if (pausedAt == 0L) pausedAt = now; if (now - pausedAt > 60_000) return null }
        val bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (bmp !== artKey) {
            artKey = bmp; art = bmp
            color = try {
                bmp?.let { val s = Bitmap.createScaledBitmap(it.copy(Bitmap.Config.ARGB_8888, false), 24, 24, true); IntArray(576).also { px -> s.getPixels(px, 0, 24, 0, 0, 24, 24) } }
                    .let(::glowColor)
            } catch (t: Throwable) { glowColor(null) }
        }
        var pos = st?.position ?: 0L
        if (playing && st != null && st.lastPositionUpdateTime > 0) pos += ((now - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        return Content.Music(
            md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "", md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
            playing, pos.coerceIn(0, if (dur > 0) dur else Long.MAX_VALUE), dur, color, c.packageName,
        )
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
        o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        pi.send(ctx, 0, null, null, null, null, o.toBundle())
    } catch (t: Throwable) { }
}

fun openPkg(ctx: Context, pkg: String) {
    try { ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK); ctx.startActivity(it) } } catch (t: Throwable) { }
}
