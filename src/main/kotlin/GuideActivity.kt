package local.cinema.launcher

import android.app.Activity
import android.os.Bundle
import android.text.format.DateUtils
import android.view.KeyEvent
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * TV guide for the Flemish channels ([Channels.ALL]), from Telenet's online guide ([TvGuide]).
 * OK on any programme opens that channel's livestream in the broadcaster's app.
 */
class GuideActivity : Activity() {

    private val scope = MainScope()
    private lateinit var grid: GuideView
    private lateinit var channelText: TextView
    private lateinit var titleText: TextView
    private lateinit var whenText: TextView
    private lateinit var hintText: TextView
    private var loaded = false

    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val day = SimpleDateFormat("EEE HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guide)
        val font = ResourcesCompat.getFont(this, R.font.space_grotesk)
        channelText = findViewById(R.id.guideChannel)
        titleText = findViewById<TextView>(R.id.guideTitle).apply { typeface = font }
        whenText = findViewById(R.id.guideWhen)
        hintText = findViewById(R.id.guideHint)
        findViewById<TextView>(R.id.guideHeading).typeface = font

        grid = findViewById(R.id.guideGrid)
        grid.onFocus = ::showInfo
        grid.onPick = { channel ->
            if (!Channels.open(this, channel)) {
                Toast.makeText(this, getString(R.string.cant_open, channel.name), Toast.LENGTH_SHORT).show()
            }
        }
        grid.emptyLabel = getString(R.string.guide_loading)
        val range = TvGuide.range(System.currentTimeMillis())
        grid.show(Channels.ALL, emptyMap(), range.first, range.last + 1)
        grid.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        // Every time the guide comes back on screen: reuses what's loaded unless it's half an hour old.
        scope.launch {
            val now = System.currentTimeMillis()
            val guide = TvGuide.load(now)
            val range = TvGuide.range(now)
            val empty = guide.values.all { it.isEmpty() }
            grid.emptyLabel = getString(if (empty) R.string.guide_failed else R.string.guide_no_programmes)
            if (!empty || !loaded) grid.show(Channels.ALL, guide, range.first, range.last + 1)
            loaded = true
        }
    }

    private fun showInfo(channel: GuideChannel, programme: Programme?) {
        channelText.text = channel.name
        channelText.setTextColor(channel.color)
        hintText.text = getString(R.string.guide_watch, channel.name)
        if (programme == null) {
            titleText.text = grid.emptyLabel
            whenText.text = ""
            return
        }
        titleText.text = programme.title
        val now = System.currentTimeMillis()
        val format = if (DateUtils.isToday(programme.start)) clock else day
        val times = "${format.format(programme.start)} – ${clock.format(programme.end)}"
        whenText.text = when {
            programme.start <= now && now < programme.end ->
                getString(R.string.guide_on_now, times, ((programme.end - now) / 60_000L).coerceAtLeast(1))
            else -> times
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_GUIDE) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
