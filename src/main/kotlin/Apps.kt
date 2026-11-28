package local.cinema.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.widget.Toast

data class AppEntry(
    val packageName: String,
    val component: ComponentName,
    val label: String,
    val banner: Drawable?,
    val icon: Drawable?,
    /** How to draw the tile when the banner doesn't fill it by itself; null: the banner as it comes. */
    val tile: TileBackground.Style? = null,
)

/** Installed TV apps, and which of them make up the home row. */
class AppRepo(private val context: Context, private val prefs: Prefs) {
    private val pm = context.packageManager

    /** Every app with a TV home-screen entry, except this launcher. */
    fun allApps(withImages: Boolean = true): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val found = pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
        val standIn = SmartTube.standIn(found.map { it.activityInfo.packageName })
        return found
            .map { info ->
                val activity = info.activityInfo
                // SmartTube in YouTube's place gets YouTube's banner with "smart" under it.
                val custom = if (withImages && activity.packageName == standIn) SmartTube.banner(context) else null
                val banner = if (withImages) custom ?: activity.loadBanner(pm) ?: activity.applicationInfo.loadBanner(pm) else null
                val icon = if (withImages) info.loadIcon(pm) else null
                AppEntry(
                    packageName = activity.packageName,
                    component = ComponentName(activity.packageName, activity.name),
                    label = info.loadLabel(pm).toString(),
                    banner = banner,
                    icon = icon,
                    // Only for apps you installed: the TV's own apps (Sony's Help: a ? and "Help" on grey) are
                    // drawn the way they were designed.
                    tile = banner?.takeUnless { custom != null || isSystemApp(activity.applicationInfo) }
                        ?.let { TileBackground.forApp(it, icon) },
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * The home row: the user's order once they've edited it, otherwise the default media
     * apps. Newly installed apps that aren't utilities are added at the end. With SmartTube and
     * YouTube both installed, SmartTube is shown in YouTube's place (the saved order keeps YouTube,
     * so YouTube comes back there if SmartTube goes). YouTube itself can be on the row next to it:
     * saved as [SmartTube.YOUTUBE_ITSELF], it folds into the one YouTube tile once SmartTube is gone.
     */
    fun homeRow(all: List<AppEntry> = allApps()): List<AppEntry> {
        val byPackage = all.associateBy { it.packageName }
        val installed = all.map { it.packageName }
        val saved = prefs.rowOrder
        val order = if (saved == null) {
            DEFAULT_ORDER + installed.filter { it !in DEFAULT_ORDER && it !in NOT_IN_ROW }
        } else {
            val known = prefs.knownPackages
            val newcomers = installed.filter { it !in known && it !in NOT_IN_ROW && it !in saved }
            if (newcomers.isNotEmpty()) prefs.rowOrder = saved + newcomers
            saved + newcomers
        }
        prefs.knownPackages = installed.toSet()
        val standIn = SmartTube.standIn(installed)
        val shown = if (standIn != null && SmartTube.YOUTUBE in order) {
            order.filter { it != standIn }.map { if (it == SmartTube.YOUTUBE) standIn else it }
        } else {
            order
        }.map { if (it == SmartTube.YOUTUBE_ITSELF) SmartTube.YOUTUBE else it }
        return shown.distinct().mapNotNull { byPackage[it] }
    }

    fun rowPackages(): List<String> = homeRow(allApps(withImages = false)).map { it.packageName }

    /** Saves the home row in this order (after the user moved an app). */
    fun setRow(packages: List<String>) {
        prefs.rowOrder = toSaved(packages)
    }

    fun remove(packageName: String) {
        prefs.rowOrder = toSaved(rowPackages() - packageName)
    }

    fun add(packageName: String) {
        prefs.rowOrder = toSaved(rowPackages() - packageName + packageName)
    }

    /**
     * The row as shown, as it's saved: SmartTube standing in for YouTube is saved as YouTube, and
     * YouTube itself next to it as [SmartTube.YOUTUBE_ITSELF].
     */
    private fun toSaved(shown: List<String>): List<String> {
        val standIn = SmartTube.standIn(allApps(withImages = false).map { it.packageName }) ?: return shown
        return shown.map {
            when (it) {
                standIn -> SmartTube.YOUTUBE
                SmartTube.YOUTUBE -> SmartTube.YOUTUBE_ITSELF
                else -> it
            }
        }.distinct()
    }

    fun launch(activity: Activity, app: AppEntry) {
        val intent = pm.getLeanbackLaunchIntentForPackage(app.packageName)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setComponent(app.component)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(activity, activity.getString(R.string.cant_open, app.label), Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        /** The media apps on this TV, in the order of mockup A. */
        val DEFAULT_ORDER = listOf(
            "com.plexapp.android",
            "com.netflix.ninja",
            "com.google.android.youtube.tv",
            "com.disney.disneyplus",
            "nl.streamgroup.vlaanderen",
            "be.vmma.vtm.zenderapp",
            "be.vrt.vrtnu",
            "be.goplay.app",
            "be.telenet.tv",
            "com.dazn",
            "com.apple.atve.sony.appletv",
            "com.nousguide.android.rbtv",
            "com.google.android.youtube.tvmusic",
            "com.sony.dtv.tvx",
        )

        /** Launchable apps that aren't media apps: reachable from "All apps" instead. */
        val NOT_IN_ROW = setOf(
            "com.android.vending",
            "com.google.android.play.games",
            "com.google.android.videos",
            "com.android.tv.settings",
            "com.sony.dtv.livingfit",
            "com.sony.dtv.notificationcenter",
            "com.sony.dtv.smarthelp",
            "com.sony.dtv.timers",
            "com.sony.dtv.recapp",
            "com.sony.dtv.smartmediaapp",
            "com.sony.dtv.osat.music",
            "com.sony.dtv.sonyselect",
            "com.vewd.core.integration.dia",
        )
    }
}

/** Whether [info] is one of the TV's own apps (built in, possibly updated since). */
private fun isSystemApp(info: ApplicationInfo): Boolean =
    info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
