package local.cinema.launcher

import android.app.Activity
import android.app.AlertDialog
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
 * Every launchable app, including the non-media ones kept out of the home row. Opened with
 * [EXTRA_EDIT] (the pencil on the home screen) it edits the home row instead: OK on an app puts it
 * on the row or takes it off, and the tiles show which are on it.
 */
class AllAppsActivity : Activity() {

    private val scope = MainScope()
    private lateinit var repo: AppRepo
    private lateinit var adapter: AppsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_all_apps)
        repo = AppRepo(this, Prefs(this))
        val editing = intent.getBooleanExtra(EXTRA_EDIT, false)
        findViewById<TextView>(R.id.allTitle).apply {
            typeface = ResourcesCompat.getFont(this@AllAppsActivity, R.font.space_grotesk)
            if (editing) setText(R.string.edit_row)
        }
        if (editing) findViewById<TextView>(R.id.allHint).setText(R.string.edit_row_hint)

        val grid = findViewById<VerticalGridView>(R.id.allGrid)
        grid.setNumColumns(COLUMNS)
        grid.itemAnimator = null
        grid.horizontalSpacing = dp(14)
        grid.verticalSpacing = dp(14)
        adapter = AppsAdapter(
            onFocus = {},
            onClick = { if (editing) flip(it) else repo.launch(this, it) },
            onLongClick = { if (editing) flip(it) else toggleInRow(it) },
            tileWidthDp = 132,
            tileHeightDp = 74,
            focusScale = 1.08f,
        )
        grid.adapter = adapter

        scope.launch {
            if (editing) {
                val (apps, row) = withContext(Dispatchers.IO) { editList() }
                adapter.apps = apps
                adapter.onRow = row
            } else {
                adapter.apps = withContext(Dispatchers.IO) { repo.allApps() }
            }
            grid.requestFocus()
        }
    }

    /**
     * For editing: the apps on the home row first, in its order, then the others by name (they stay
     * in place while you edit), and which are on the row. With SmartTube in YouTube's place,
     * YouTube itself is listed too, to put it on the row next to SmartTube.
     */
    private fun editList(): Pair<List<AppEntry>, Set<String>> {
        val all = repo.allApps()
        val row = repo.homeRow(all)
        val rest = all.filter { it !in row }
        return (row + rest) to row.map { it.packageName }.toSet()
    }

    /** Puts [app] on the home row (at the end) or takes it off. */
    private fun flip(app: AppEntry) {
        val row = adapter.onRow ?: return
        val on = app.packageName !in row
        adapter.onRow = if (on) row + app.packageName else row - app.packageName // shown at once
        scope.launch {
            adapter.onRow = withContext(Dispatchers.IO) {
                if (on) repo.add(app.packageName) else repo.remove(app.packageName)
                repo.rowPackages().toSet()
            }
        }
    }

    private fun toggleInRow(app: AppEntry) {
        val inRow = app.packageName in repo.rowPackages()
        val choice = getString(if (inRow) R.string.remove_from_row else R.string.add_to_row)
        AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(app.label)
            .setItems(arrayOf(choice)) { _, _ ->
                if (inRow) repo.remove(app.packageName) else repo.add(app.packageName)
            }
            .show()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** Edit the home row instead of opening apps. */
        const val EXTRA_EDIT = "edit"
        private const val COLUMNS = 6
    }
}
