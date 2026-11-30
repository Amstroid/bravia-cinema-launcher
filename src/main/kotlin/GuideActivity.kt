package local.cinema.launcher

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.format.DateUtils
import android.view.KeyEvent
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * TV guide for the Flemish channels ([Channels.ALL]), from Telenet's online guide ([TvGuide]).
 * OK on any programme opens that channel's livestream in the broadcaster's app; holding OK follows
 * its series (or stops), for the Following row on the home screen ([Episodes]). Browsable from a week
 * back to a week ahead ([TvGuide.span]), loaded in pieces as it's browsed.
 */
class GuideActivity : Activity() {

    private val scope = MainScope()
    private lateinit var grid: GuideView
    private lateinit var channelText: TextView
    private lateinit var titleText: TextView
    private lateinit var whenText: TextView
    private lateinit var hintText: TextView
    private lateinit var headingText: TextView
    private var loading: Job? = null
    private var pending: Pair<Long, Long>? = null
    private lateinit var span: LongRange
    private var loaded = false
    private lateinit var channels: List<GuideChannel>
    private lateinit var prefs: Prefs

    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val day = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault())
    private val heading = SimpleDateFormat("EEEE d MMMM", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guide)
        prefs = Prefs(this)
        val font = ResourcesCompat.getFont(this, R.font.space_grotesk)
        channelText = findViewById(R.id.guideChannel)
        titleText = findViewById<TextView>(R.id.guideTitle).apply { typeface = font }
        whenText = findViewById(R.id.guideWhen)
        hintText = findViewById(R.id.guideHint)
        headingText = findViewById<TextView>(R.id.guideHeading).apply { typeface = font }

        grid = findViewById(R.id.guideGrid)
        grid.onFocus = ::showInfo
        grid.onPick = { channel ->
            if (!Channels.open(this, channel)) {
                Toast.makeText(this, getString(R.string.cant_open, channel.name), Toast.LENGTH_SHORT).show()
            }
        }
        grid.onHold = { _, programme -> followMenu(programme) }
        grid.onNeed = ::loadMore
        grid.onDay = ::showDay
        grid.followed = { Episodes.isFollowed(prefs, it) }
        grid.emptyLabel = getString(R.string.guide_loading)
        grid.loadingLabel = getString(R.string.guide_loading)
        channels = Channels.shown(this)
        span = TvGuide.span(System.currentTimeMillis())
        grid.show(channels, emptyMap(), span.first, span.last + 1, TvGuide.loaded())
        grid.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        // Every time the guide comes back on screen: reuses what's loaded unless it's half an hour old.
        scope.launch {
            val now = System.currentTimeMillis()
            val guide = TvGuide.load(now)
            val empty = guide.values.all { it.isEmpty() }
            grid.emptyLabel = getString(if (empty) R.string.guide_failed else R.string.guide_no_programmes)
            if (!empty || !loaded) grid.show(channels, guide, span.first, span.last + 1, TvGuide.loaded())
            loaded = true
        }
    }

    /** The guide was browsed to a part that isn't loaded: load it (one load at a time, the latest wish next). */
    private fun loadMore(from: Long, until: Long) {
        if (loading?.isActive == true) {
            pending = from to until
            return
        }
        loading = scope.launch {
            val guide = TvGuide.load(from, until)
            val loadedNow = TvGuide.loaded()
            val failed = loadedNow.none { from >= it.first && until <= it.last + 1 }
            grid.loadingLabel = getString(if (failed) R.string.guide_failed else R.string.guide_loading)
            grid.show(channels, guide, span.first, span.last + 1, loadedNow)
            // This load is done: the latest wish (if any) is next.
            val next = pending
            pending = null
            loading = null
            if (next != null && !failed) loadMore(next.first, next.second)
        }
    }

    /** The heading says which day the guide shows: "TV guide · Tuesday 1 December", or just "TV guide" today. */
    private fun showDay(time: Long) {
        headingText.text = if (DateUtils.isToday(time)) getString(R.string.guide) else getString(R.string.guide_on_day, heading.format(time))
    }

    private fun showInfo(channel: GuideChannel, programme: Programme?) {
        channelText.text = channel.name
        channelText.setTextColor(channel.color)
        hintText.text = getString(R.string.guide_watch, channel.name) + programme?.let {
            "  ·  " + getString(if (Episodes.isFollowed(prefs, it.title)) R.string.guide_hold_unfollow else R.string.guide_hold_follow)
        }.orEmpty()
        if (programme == null) {
            titleText.text = grid.labelHere()
            whenText.text = ""
            return
        }
        titleText.text = programme.title
        val now = System.currentTimeMillis()
        val format = if (DateUtils.isToday(programme.start)) clock else day
        // Times and "on now" first: a long episode description is cut off at the end of the line.
        val times = "${format.format(programme.start)} – ${clock.format(programme.end)}"
        val onNow = programme.start <= now && now < programme.end
        whenText.text = (if (onNow) getString(R.string.guide_on_now, times, ((programme.end - now) / 60_000L).coerceAtLeast(1)) else times) +
            programme.subtitle?.let { " · $it" }.orEmpty()
    }

    /** Hold OK on a programme: follow its series for the Following row, or stop following it. */
    private fun followMenu(programme: Programme) {
        val title = programme.title
        val following = Episodes.isFollowed(prefs, title)
        val choice = getString(if (following) R.string.unfollow_series else R.string.follow_series)
        AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(title)
            .setItems(arrayOf(choice)) { _, _ -> if (following) unfollow(title) else follow(title) }
            .show()
    }

    private fun follow(title: String) {
        Episodes.follow(prefs, title)
        // The first series followed: the Following row comes on the home screen, if there's room.
        val rows = prefs.cwSources
        val message = when {
            Episodes.SOURCE in rows -> getString(R.string.following, title)
            rows.size < 2 -> {
                prefs.cwSources = rows + Episodes.SOURCE
                getString(R.string.following_row_added, title)
            }
            else -> getString(R.string.following_no_room, title)
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        grid.refocus()
    }

    private fun unfollow(title: String) {
        Episodes.unfollow(prefs, title)
        Toast.makeText(this, getString(R.string.unfollowed, title), Toast.LENGTH_SHORT).show()
        grid.refocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_GUIDE) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        shown = this
        // Back in the guide: Program +/− page through it again (unless an app it just opened is settling).
        if (Channels.cinemaShown()) android.util.Log.i("CinemaGuide", "guide shown: no longer switching channels")
    }

    // Resumed rather than started: after fast app switches Android can leave the guide paused, unstopped.
    override fun onPause() {
        if (shown === this) shown = null
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** The guide while it's the screen in front, between onResume and onPause (main thread only). */
        private var shown: GuideActivity? = null

        val isShown: Boolean get() = shown != null

        /** Closes the guide if it's on screen (the guide's remote button, pressed again); false if it isn't. */
        fun closeIfShown(): Boolean = shown?.let {
            it.finish()
            true
        } ?: false
    }
}
