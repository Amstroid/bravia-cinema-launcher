package local.cinema.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log

/**
 * A channel in Cinema's TV guide: its programmes come from Telenet's online guide ([guideId]; null
 * when Telenet has none), and OK opens its livestream ([stream]) in the broadcaster's app.
 */
data class GuideChannel(val name: String, val guideId: String?, val stream: String, val color: Int)

/** The channels in the guide, in Telenet's channel order, and how to open their livestreams. */
object Channels {
    private const val VRT = 0xFFE5007E.toInt()
    private const val VTM = 0xFFFF3B30.toInt()
    private const val PLAY = 0xFFFF2D6F.toInt()
    private const val KETNET = 0xFFFF8A00.toInt()

    private const val VRT_LIVE = "https://www.vrt.be/vrtmax/livestream/video/"
    private const val VTM_LIVE = "https://link.vtmgo.be/vtmgo/live-kijken/"
    private const val PLAY_LIVE = "https://www.play.tv/live-kijken/"

    /** Telenet's ids are partly the channels' old names (één, 2BE, VIER, VIJF, ZES, ...). */
    val ALL = listOf(
        GuideChannel("VTM", "vtmhd", VTM_LIVE + "vtm", VTM),
        GuideChannel("VRT 1", "eenhd", VRT_LIVE + "vrt1/", VRT),
        GuideChannel("Play", "vierhd", PLAY_LIVE + "play", PLAY),
        GuideChannel("VRT Canvas", "ketnetcanvashd", VRT_LIVE + "vrt-canvas/", VRT),
        GuideChannel("VTM 2", "2behd", VTM_LIVE + "vtm2", VTM),
        GuideChannel("Play Fictie", "vijfhd", PLAY_LIVE + "play-fictie", PLAY),
        GuideChannel("VTM 3", "vitaya", VTM_LIVE + "vtm3", VTM),
        GuideChannel("VTM 4", "acht", VTM_LIVE + "vtm4", VTM),
        GuideChannel("Play Actie", "zes", PLAY_LIVE + "play-actie", PLAY),
        GuideChannel("Ketnet", "ketnet", VRT_LIVE + "ketnet/", KETNET),
        GuideChannel("Play Crime", "playcrime", PLAY_LIVE + "play-crime", PLAY),
        GuideChannel("Play Reality", "zeven", PLAY_LIVE + "play-reality", PLAY),
        GuideChannel("VTM Gold", "caz2", VTM_LIVE + "vtm-gold", VTM),
        GuideChannel("VTM Xmas", "vtmkzoom", VTM_LIVE + "vtm-xmas", VTM),
        GuideChannel("Ketnet Junior", null, VRT_LIVE + "ketnet-jr/", KETNET),
    )

    /** The broadcaster apps that open these links (VRT MAX, VTM GO, Play). */
    private val APPS = mapOf(
        "www.vrt.be" to "be.vrt.vrtnu",
        "link.vtmgo.be" to "be.vmma.vtm.zenderapp",
        "www.play.tv" to "be.goplay.app",
    )

    /**
     * Opens [channel]'s livestream in its broadcaster's app; without that app, in whatever opens the
     * link (a browser). False if nothing can.
     */
    fun open(context: Context, channel: GuideChannel): Boolean {
        val uri = Uri.parse(channel.stream)
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = APPS[uri.host]
        // Pinning the app skips the "open with" chooser (the TV's browser also takes play.tv links).
        if (app != null && installed(context, app)) intent.setPackage(app)
        return try {
            context.startActivity(intent)
            Log.i(TAG, "opened ${channel.name} live in ${intent.`package` ?: "default app"}")
            true
        } catch (e: Exception) {
            Log.w(TAG, "couldn't open ${channel.name}: $e")
            false
        }
    }

    private fun installed(context: Context, pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private const val TAG = "CinemaGuide"
}
