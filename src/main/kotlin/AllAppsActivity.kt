package local.cinema.launcher

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.leanback.widget.VerticalGridView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Every launchable app, including the non-media ones kept out of the home row, and where the home
 * row is edited: the apps on the row come first, in its order, with an orange tick. OK opens an app;
 * holding OK puts it on the row (at the end) or takes it off, and the tick follows at once.
 */
class AllAppsActivity : Activity() {

    private val scope = MainScope()
    private lateinit var repo: AppRepo
    private lateinit var adapter: AppsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_all_apps)
        repo = AppRepo(this, Prefs(this))
        findViewById<TextView>(R.id.allTitle).typeface = ResourcesCompat.getFont(this, R.font.space_grotesk)

        val grid = findViewById<VerticalGridView>(R.id.allGrid)
        grid.setNumColumns(COLUMNS)
        grid.itemAnimator = null
        grid.horizontalSpacing = dp(14)
        grid.verticalSpacing = dp(14)
        adapter = AppsAdapter(
            onFocus = {},
            onClick = { repo.launch(this, it) },
            onLongClick = ::flip,
            tileWidthDp = 132,
            tileHeightDp = 74,
            focusScale = 1.08f,
        )
        grid.adapter = adapter

        scope.launch {
            val (apps, row) = withContext(Dispatchers.IO) { listAndRow() }
            adapter.apps = apps
            adapter.onRow = row
            grid.requestFocus()
        }
    }

    /**
     * The apps on the home row first, in its order, then the others by name (they stay in place while
     * you add and remove them), and which are on the row. With SmartTube in YouTube's place, YouTube
     * itself is listed too, to put it on the row next to SmartTube.
     */
    private fun listAndRow(): Pair<List<AppEntry>, Set<String>> {
        val all = repo.allApps()
        val row = repo.homeRow(all)
        val rest = all.filter { it !in row }
        return (row + rest) to row.map { it.packageName }.toSet()
    }

    /** Puts [app] on the home row (at the end) or takes it off. */
    private fun flip(app: AppEntry) {
        val row = adapter.onRow ?: return // still loading
        val on = app.packageName !in row
        adapter.onRow = if (on) row + app.packageName else row - app.packageName // shown at once
        scope.launch {
            adapter.onRow = withContext(Dispatchers.IO) {
                if (on) repo.add(app.packageName) else repo.remove(app.packageName)
                repo.rowPackages().toSet()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val COLUMNS = 6
    }
}
