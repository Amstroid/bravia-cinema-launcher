package local.cinema.launcher

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * SmartTube (a YouTube app without ads) stands in for YouTube when both are installed: it takes
 * YouTube's place in the home row ([AppRepo.homeRow]), and its tile is YouTube's own banner with a
 * small "smart" under the logo, drawn here from the YouTube app on the TV (nothing of YouTube's is
 * shipped with Cinema). YouTube itself can still be put on the row next to it. Without YouTube,
 * SmartTube is an app like any other.
 */
object SmartTube {
    private const val TAG = "Cinema"
    const val YOUTUBE = "com.google.android.youtube.tv"

    /**
     * In the saved row order: YouTube itself, on the row next to SmartTube in its place ([YOUTUBE]
     * there means YouTube's place, which SmartTube fills).
     */
    const val YOUTUBE_ITSELF = "youtube:itself"

    /** SmartTube's stable and beta builds, under its current and earlier package names. */
    val PACKAGES = listOf(
        "org.smarttube.stable",
        "org.smarttube.beta",
        "com.teamsmart.videomanager.tv",
        "com.liskovsoft.smarttubetv",
        "com.liskovsoft.smarttubetv.beta",
    )

    /** The SmartTube to show in YouTube's place among [installed] packages; null unless both are there. */
    fun standIn(installed: Collection<String>): String? =
        if (YOUTUBE in installed) PACKAGES.firstOrNull { it in installed } else null

    private val made = HashMap<String, Drawable>()

    /**
     * YouTube's banner with "smart" under the logo, [width] pixels wide (16:9); null if YouTube or its
     * banner is missing. Kept per width until YouTube is updated. Call off the main thread.
     */
    fun banner(context: Context, width: Int = 640): Drawable? {
        val pm = context.packageManager
        val version = try {
            pm.getPackageInfo(YOUTUBE, 0).lastUpdateTime
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val key = "$width/$version"
        synchronized(made) { made[key]?.let { return it.constantState?.newDrawable(context.resources) ?: it } }
        val drawn = try {
            draw(context, width)
        } catch (e: Exception) {
            Log.w(TAG, "SmartTube tile failed: $e")
            null
        } ?: return null
        synchronized(made) { made[key] = drawn }
        // A copy: callers set bounds and filters on what they get, the kept one stays untouched.
        return drawn.constantState?.newDrawable(context.resources) ?: drawn
    }

    private fun draw(context: Context, width: Int): Drawable? {
        val youtube = youtubeBanner(context) ?: return null
        val height = width * 9 / 16
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // YouTube's banner, moved up a little to make room below its logo.
        youtube.setBounds(0, 0, width, height)
        youtube.draw(canvas)
        val ground = bitmap.getPixel(2, 2)
        val logo = logoBounds(bitmap, ground)
        val lift = (height * 0.07f).roundToInt()
        val moved = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(moved).apply {
            drawColor(ground)
            drawBitmap(bitmap, 0f, -lift.toFloat(), null)
        }
        bitmap.recycle()

        // "smart", small, centred under the logo, in a grey that reads on the banner's background.
        val dark = Color.red(ground) + Color.green(ground) + Color.blue(ground) < 3 * 128
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = ResourcesCompat.getFont(context, R.font.space_grotesk)
            textSize = height * 0.135f
            letterSpacing = 0.1f
            textAlign = Paint.Align.CENTER
            color = if (dark) Color.rgb(190, 190, 190) else Color.rgb(72, 72, 72)
        }
        val centre = if (logo != null) (logo[0] + logo[2]) / 2f else width / 2f
        val logoBottom = (logo?.get(3) ?: (height * 0.62f).roundToInt()) - lift
        val baseline = logoBottom + height * 0.04f - paint.ascent()
        Canvas(moved).drawText("smart", centre, baseline, paint)
        return BitmapDrawable(context.resources, moved)
    }

    /** [left, top, right, bottom] of what differs from the banner's background colour, or null. */
    private fun logoBounds(bitmap: Bitmap, ground: Int): IntArray? {
        var left = bitmap.width; var top = bitmap.height; var right = -1; var bottom = -1
        val step = max(1, bitmap.width / 320)
        for (y in 0 until bitmap.height step step) for (x in 0 until bitmap.width step step) {
            val c = bitmap.getPixel(x, y)
            val diff = Math.abs(Color.red(c) - Color.red(ground)) + Math.abs(Color.green(c) - Color.green(ground)) +
                Math.abs(Color.blue(c) - Color.blue(ground))
            if (diff > 60) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        return if (right < 0) null else intArrayOf(left, top, right, bottom)
    }

    /** The YouTube app's TV banner, at the highest density it ships. */
    private fun youtubeBanner(context: Context): Drawable? {
        val pm = context.packageManager
        val activity = pm.getLeanbackLaunchIntentForPackage(YOUTUBE)?.resolveActivityInfo(pm, 0) ?: return null
        val res = if (activity.banner != 0) activity.banner else activity.applicationInfo.banner
        if (res == 0) return null
        return pm.getResourcesForApplication(activity.applicationInfo)
            .getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null)
            ?.mutate()
    }
}
