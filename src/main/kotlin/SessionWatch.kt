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
 * Follows what the broadcaster apps play, for the Following row ([Episodes.recordPlayback]): VTM GO
 * reports the title ("Series name - Episode name") and position of what it plays in
 * its media session, the way the remote's play/pause and Google Assistant see it. Play reports
 * nothing; VRT MAX is followed too, in case it does.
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
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) = save()

        override fun onSessionDestroyed() = stop()

        private fun read(metadata: MediaMetadata?) {
            title = metadata?.description?.title?.toString()?.takeIf { it.isNotBlank() }
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        }

        /** Where playback is now: the last reported position, moved on by the time since while playing. */
        private fun position(): Long? {
            val state = controller.playbackState ?: return null
            var position = state.position
            if (state.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0) {
                position += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
            }
            return position.takeIf { it >= 0 }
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
    }
}
