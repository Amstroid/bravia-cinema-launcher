package local.cinema.launcher

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.util.Log

/**
 * Follows what the broadcaster apps play, for the Following row ([Episodes.recordPlayback]), from
 * their media sessions, the way the remote's play/pause and Google Assistant see them: VTM GO gives
 * "Series name - Episode name" as the title, VRT MAX the episode as the title and the series as the
 * subtitle (and plays its ads in the same session), both with the position. Play reports nothing.
 * A stopped session can drop to position 0: the last position while playing or paused is kept.
 *
 * Android only shows other apps' media sessions to a notification listener, so this is one; it
 * reads no notifications. Switched on over adb (README):
 * `cmd notification allow_listener local.cinema.launcher/local.cinema.launcher.SessionWatch`.
 */
class SessionWatch : NotificationListenerService() {

    private val main = Handler(Looper.getMainLooper())
    private var manager: MediaSessionManager? = null
    private val watching = HashMap<String, Watched>() // by session token

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    /** Saves where each playing session is, every half minute, in case it ends without a word (TV off). */
    private val tick = object : Runnable {
        override fun run() {
            watching.values.filter { it.playing }.forEach { it.save() }
            main.postDelayed(this, TICK_MS)
        }
    }

    override fun onListenerConnected() {
        val sessions = getSystemService(MediaSessionManager::class.java) ?: return
        manager = sessions
        val me = ComponentName(this, SessionWatch::class.java)
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, me, main)
            follow(sessions.getActiveSessions(me))
        } catch (e: SecurityException) {
            Log.w(TAG, "no access to media sessions: $e")
        }
        main.postDelayed(tick, TICK_MS)
        Log.i(TAG, "following media sessions")
    }

    override fun onListenerDisconnected() {
        main.removeCallbacks(tick)
        manager?.removeOnActiveSessionsChangedListener(sessionsChanged)
        watching.values.toList().forEach { it.stop() }
    }

    /** Starts following new sessions of the broadcaster apps, and stops for those that went away. */
    private fun follow(controllers: List<MediaController>) {
        val ours = controllers.filter { it.packageName in APPS }
        val tokens = ours.map { it.sessionToken.toString() }.toSet()
        watching.values.filter { it.key !in tokens }.forEach { it.stop() }
        for (controller in ours) {
            val key = controller.sessionToken.toString()
            if (key !in watching) watching[key] = Watched(key, controller).also { it.start() }
        }
    }

    private inner class Watched(val key: String, val controller: MediaController) : MediaController.Callback() {
        private var title: String? = null
        private var duration = 0L
        private var lastPosition: Long? = null // while playing, paused or buffering

        val playing: Boolean get() = controller.playbackState?.state == PlaybackState.STATE_PLAYING

        fun start() {
            read(controller.metadata)
            controller.registerCallback(this, main)
        }

        fun stop() {
            save()
            controller.unregisterCallback(this)
            watching.remove(key)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            save() // where the previous item ended
            read(metadata)
            lastPosition = null
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (state != null && state.state in LIVE) lastPosition = live(state)
            save()
        }

        override fun onSessionDestroyed() = stop()

        /** The title as "Series - Episode": as VTM GO gives it, or put together from VRT MAX's title and subtitle. */
        private fun read(metadata: MediaMetadata?) {
            val main = metadata?.description?.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
            val series = metadata?.description?.subtitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim()?.takeIf { it.isNotEmpty() }
            title = when {
                main == null -> series
                series == null || main.lowercase().startsWith(series.lowercase()) -> main
                else -> "$series - $main"
            }
            duration = (metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0) // -1: not known yet
            // Which fields the app fills in (names and numbers only, no titles).
            if (metadata != null) {
                Log.i(TAG, "${controller.packageName}: " + metadata.keySet().sorted().joinToString { key ->
                    val name = key.substringAfterLast('.')
                    if (metadata.getText(key) != null) name else "$name=${metadata.getLong(key)}"
                })
            }
        }

        /** Where playback is now: while playing, paused or buffering the reported position (moved on by
         *  the time since, while playing); otherwise (stopped, which may say 0) the last such position. */
        private fun position(): Long? {
            val state = controller.playbackState
            return if (state != null && state.state in LIVE) live(state) else lastPosition
        }

        private fun live(state: PlaybackState): Long {
            var position = state.position
            if (state.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0) {
                position += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
            }
            return position.coerceAtLeast(0)
        }

        fun save() {
            val title = title ?: return
            val position = position() ?: return
            Episodes.recordPlayback(Prefs(this@SessionWatch), controller.packageName, title, position, duration)
        }
    }

    private companion object {
        const val TAG = "CinemaSessions"
        const val TICK_MS = 30_000L
        val APPS = setOf("be.vmma.vtm.zenderapp", "be.vrt.vrtnu", "be.goplay.app")
        val LIVE = setOf(
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_PAUSED, PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
        )
    }
}
