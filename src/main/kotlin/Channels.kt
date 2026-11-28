package local.cinema.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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

    /** The channels to list on this TV: [ALL], minus those whose app isn't installed. */
    fun shown(context: Context): List<GuideChannel> =
        ALL.filter { channel -> channel.onlyWith == null || installed(context, channel.onlyWith) }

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
        return start(context, intent, channel) || (start != null && start(context, start, channel))
    }

    private fun start(context: Context, intent: Intent, channel: GuideChannel): Boolean = try {
        context.startActivity(intent)
        Log.i(TAG, "opened ${channel.name}: ${intent.data ?: "app"} in ${intent.`package` ?: intent.component?.packageName ?: "default app"}")
        true
    } catch (e: Exception) {
        Log.w(TAG, "couldn't open ${channel.name} with ${intent.data ?: intent.component}: $e")
        false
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
}
