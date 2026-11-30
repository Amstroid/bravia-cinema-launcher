package local.cinema.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * A channel in Cinema's TV guide: its programmes come from Telenet's online guide ([guideId]; null
 * when Telenet has none), and OK opens its livestream ([stream]) in the broadcaster's app. With
 * [onlyWith], the channel is listed only while that app is installed.
 */
data class GuideChannel(
    val name: String,
    val guideId: String?,
    val stream: String,
    val color: Int,
    val onlyWith: String? = null,
)

/** The channels in the guide, in the order shown, and how to open their livestreams. */
object Channels {
    private const val VRT = 0xFFE5007E.toInt()
    private const val VTM = 0xFFFF3B30.toInt()
    private const val PLAY = 0xFFFF2D6F.toInt()
    private const val KETNET = 0xFFFF8A00.toInt()
    private const val DAZN = 0xFFF2F51F.toInt()

    private const val VRT_LIVE = "https://www.vrt.be/vrtmax/livestream/video/"
    private const val VTM_LIVE = "https://link.vtmgo.be/vtmgo/live-kijken/"
    private const val PLAY_LIVE = "https://www.play.tv/live-kijken/"

    /** DAZN's Jupiler Pro League page (its matches, live ones first); DAZN has no per-channel links. */
    private const val DAZN_APP = "com.dazn"
    private const val DAZN_PRO_LEAGUE = "https://open.dazn.com/nl-BE/competition/Competition:4zwgbb66rif2spcoeeol2motx"

    /** Telenet's ids are partly the channels' old names (één, 2BE, VIER, VIJF, ZES, ...). */
    val ALL = listOf(
        GuideChannel("VRT 1", "eenhd", VRT_LIVE + "vrt1/", VRT),
        GuideChannel("VRT Canvas", "ketnetcanvashd", VRT_LIVE + "vrt-canvas/", VRT),
        GuideChannel("VTM", "vtmhd", VTM_LIVE + "vtm", VTM),
        GuideChannel("VTM 2", "2behd", VTM_LIVE + "vtm2", VTM),
        GuideChannel("Play", "vierhd", PLAY_LIVE + "play", PLAY),
        // The Pro League channels DAZN supplies to Telenet: in the guide, each match with its teams.
        // Only with the DAZN app, which is a subscription.
        GuideChannel("DAZN JPL 1", "jplnl01", DAZN_PRO_LEAGUE, DAZN, onlyWith = DAZN_APP),
        GuideChannel("DAZN JPL 2", "jplnl02", DAZN_PRO_LEAGUE, DAZN, onlyWith = DAZN_APP),
        GuideChannel("VTM 3", "vitaya", VTM_LIVE + "vtm3", VTM),
        GuideChannel("VTM 4", "acht", VTM_LIVE + "vtm4", VTM),
        GuideChannel("Ketnet", "ketnet", VRT_LIVE + "ketnet/", KETNET),
        GuideChannel("Ketnet Junior", null, VRT_LIVE + "ketnet-jr/", KETNET),
        GuideChannel("Play Fictie", "vijfhd", PLAY_LIVE + "play-fictie", PLAY),
        GuideChannel("Play Actie", "zes", PLAY_LIVE + "play-actie", PLAY),
        GuideChannel("Play Crime", "playcrime", PLAY_LIVE + "play-crime", PLAY),
        GuideChannel("Play Reality", "zeven", PLAY_LIVE + "play-reality", PLAY),
        GuideChannel("VTM Gold", "caz2", VTM_LIVE + "vtm-gold", VTM),
        GuideChannel("VTM Xmas", "vtmkzoom", VTM_LIVE + "vtm-xmas", VTM),
    )

    /**
     * The channel last opened from the guide, while it may still be what's on screen: Program +/−
     * step from it to the next or previous channel ([ButtonService]). Cleared when Cinema's home or
     * guide shows, or a button is pressed that leaves the app (see ButtonService.ZAP_KEEPS).
     */
    @Volatile var watching: GuideChannel? = null

    /**
     * When (elapsedRealtime) a channel's app was last opened, while it may still be settling; 0 once
     * a button is pressed. VTM GO, when already running, restarts its own screen on a link and can
     * lose the front to whatever was behind it; [settle] then brings it back.
     */
    @Volatile private var openedAt = 0L

    /** The last app (broadcaster or home screen) seen bringing up a window, and when; from [ButtonService]. */
    @Volatile private var frontApp: String? = null
    @Volatile private var frontAt = 0L

    private val main = Handler(Looper.getMainLooper())

    /** The broadcaster apps, for [ButtonService] to note when their windows come up. */
    val appPackages: Collection<String> get() = APPS.values

    /** A button was pressed: whatever is on screen now is the viewer's doing, don't bring anything back. */
    fun buttonPressed() {
        openedAt = 0L
    }

    /** A window of [pkg] (a broadcaster app, a home screen or Plex) came up. */
    fun windowShown(pkg: String) {
        frontApp = pkg
        frontAt = SystemClock.elapsedRealtime()
    }

    /** Cinema's home or guide came up: Program +/− stop switching, unless an app it just opened is settling. */
    fun cinemaShown(): Boolean {
        if (openedAt != 0L && SystemClock.elapsedRealtime() - openedAt < SETTLE_MS) return false
        val was = watching != null
        watching = null
        return was
    }

    /** The channel [step] places after [from] in the guide's order, going round at the ends. */
    fun neighbour(context: Context, from: GuideChannel, step: Int): GuideChannel? {
        val list = shown(context)
        val index = list.indexOfFirst { it.name == from.name }
        if (index < 0 || list.size < 2) return null
        return list[(index + step).mod(list.size)]
    }

    /** The channels to list on this TV: [ALL], minus those whose app isn't installed. */
    fun shown(context: Context): List<GuideChannel> =
        ALL.filter { channel -> channel.onlyWith == null || installed(context, channel.onlyWith) }

    /** The broadcaster app [channel] opens in (VRT MAX, VTM GO, Play or DAZN). */
    fun appFor(channel: GuideChannel): String? = APPS[Uri.parse(channel.stream).host]

    /** The broadcaster apps that open these links (VRT MAX, VTM GO, Play, DAZN). */
    private val APPS = mapOf(
        "www.vrt.be" to "be.vrt.vrtnu",
        "link.vtmgo.be" to "be.vmma.vtm.zenderapp",
        "www.play.tv" to "be.goplay.app",
        "open.dazn.com" to DAZN_APP,
    )

    /**
     * Opens [channel]'s livestream in its broadcaster's app; if the app doesn't take the link, the app
     * itself; without the app, whatever opens the link (a browser). False if nothing can.
     */
    fun open(context: Context, channel: GuideChannel): Boolean {
        val uri = Uri.parse(channel.stream)
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = APPS[uri.host]?.takeIf { installed(context, it) }
        // Pinning the app skips the "open with" chooser (the TV's browser also takes play.tv links).
        if (app != null) intent.setPackage(app)
        val start = app?.let { appStart(context, it) }
        val opened = start(context, intent, channel.name) || (start != null && start(context, start, channel.name))
        if (opened) {
            watching = channel
            if (app != null && start != null) watchSettling(context, channel.name, app, start) { watching == channel }
        }
        return opened
    }

    /**
     * Opens [link], a series' page, in its broadcaster's [app]; if the app doesn't take the link, the
     * app itself. False if neither opens. Program +/− don't switch channels from there.
     */
    fun openPage(context: Context, link: String, app: String, label: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setPackage(app)
        val start = appStart(context, app)
        val opened = start(context, intent, label) || (start != null && start(context, start, label))
        if (opened) {
            watching = null
            if (start != null) watchSettling(context, label, app, start) { true }
        }
        return opened
    }

    /** Checks a little later whether [app] is still in front (VTM GO restarting itself, see [settle]). */
    private fun watchSettling(context: Context, label: String, app: String, start: Intent, still: () -> Boolean) {
        val stamp = SystemClock.elapsedRealtime()
        openedAt = stamp
        val appContext = context.applicationContext
        for (delay in SETTLE_CHECKS) main.postDelayed({ settle(appContext, label, app, start, stamp, still) }, delay)
    }

    private fun start(context: Context, intent: Intent, label: String): Boolean = try {
        context.startActivity(intent)
        Log.i(TAG, "opened $label: ${intent.data ?: "app"} in ${intent.`package` ?: intent.component?.packageName ?: "default app"}")
        true
    } catch (e: Exception) {
        Log.w(TAG, "couldn't open $label with ${intent.data ?: intent.component}: $e")
        false
    }

    /**
     * Shortly after opening [label] in [app]: if no button was pressed since, and Cinema or another
     * app has come up in front of it, bring [app] back to the front (its task still has the channel
     * or page). [still]: whether what was opened is still what's wanted.
     */
    private fun settle(context: Context, label: String, app: String, start: Intent, stamp: Long, still: () -> Boolean) {
        if (openedAt != stamp || !still()) return
        val other = frontApp?.takeIf { frontAt > stamp && it != app }
        val cinema = HomeActivity.resumed || GuideActivity.isShown
        if (!cinema && other == null) return
        Log.i(TAG, "$label: $app lost the front to ${other ?: "Cinema"}, bringing it back")
        try {
            context.startActivity(start)
        } catch (e: Exception) {
            Log.w(TAG, "couldn't bring back $app: $e")
        }
    }

    private fun appStart(context: Context, pkg: String): Intent? = context.packageManager.let {
        (it.getLeanbackLaunchIntentForPackage(pkg) ?: it.getLaunchIntentForPackage(pkg))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun installed(context: Context, pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private const val TAG = "CinemaGuide"
    private const val SETTLE_MS = 5_000L // an app opened this recently may still be settling
    private val SETTLE_CHECKS = listOf(1_500L, 3_500L) // after opening: is the app still in front?
}
