package local.cinema.launcher

import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * One programme in the guide: times in epoch milliseconds. For a match, [title] is the teams and
 * [subtitle] the competition; otherwise [subtitle] is the episode's name, if known. [premiere]: Telenet
 * marks it as a first airing; [id]: Telenet's programme id, which ends in the episode's number
 * ("…EP066963110003"), used by [Episodes].
 */
data class Programme(
    val start: Long,
    val end: Long,
    val title: String,
    val subtitle: String? = null,
    val premiere: Boolean = false,
    val id: String? = null,
)

/**
 * Reads Telenet's online TV guide (the one behind telenet.tv's TV gids), which needs no account.
 * It comes in 6-hour pieces for all of Telenet's ~230 channels; only [Channels.ALL] are kept.
 * Unofficial: if Telenet changes it, the guide is empty but the channels still open.
 */
object TvGuide {
    private const val TAG = "CinemaGuide"
    private const val BASE = "https://spark-prod-be.gnp.cloud.telenet.tv/eng/web/epg-service-lite/be/nl/events/segments/"
    private const val DETAILS = "https://spark-prod-be.gnp.cloud.telenet.tv/eng/web/linear-service/v2/replayEvent/"
    private const val IMAGES = "https://staticqbr-prod-be.gnp.cloud.telenet.tv/image-service/intent/"
    private const val SEGMENT_MS = 6 * 3_600_000L
    private const val KEEP_MS = 30 * 60_000L // reuse a loaded piece this long (unless it's over)
    const val DAY_MS = 24 * 3_600_000L

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** The pieces loaded so far, by their start: when each was loaded, and its programmes per channel. */
    private val pieces = ConcurrentHashMap<Long, Pair<Long, Map<String, List<Programme>>>>()
    private val wanted: Set<String> get() = Channels.ALL.mapNotNull { it.guideId }.toSet()

    /** What Telenet's guide says about one programme beyond its title: season, episode number and name. */
    data class Details(val season: Int?, val episode: Int?, val name: String?)

    /** The details of programme [id] (Programme.id); null if Telenet doesn't answer. Call off the main thread. */
    fun details(id: String): Details? = try {
        http.newCall(Request.Builder().url("$DETAILS$id?returnLinearContent=true&language=nl").build()).execute().use { response ->
            val body = response.body?.string()
            if (!response.isSuccessful || body == null) {
                Log.w(TAG, "details: HTTP ${response.code}")
                null
            } else {
                val o = JSONObject(body)
                Details(
                    season = o.optInt("seasonNumber").takeIf { it > 0 },
                    episode = o.optInt("episodeNumber").takeIf { it > 0 },
                    name = o.optString("episodeName").takeIf { it.isNotBlank() },
                )
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "details: $e")
        null
    }

    /** A 16:9 still of programme [id] (Programme.id), [width] x [height], from Telenet's image service. */
    fun image(id: String, width: Int, height: Int): String = "$IMAGES$id/episodeTile?w=$width&h=$height"

    /** The pieces this guide covers: from [SEGMENT_MS] before the current one to 18 hours after. */
    fun range(now: Long): LongRange {
        val first = now - now % SEGMENT_MS - SEGMENT_MS
        return first until first + 4 * SEGMENT_MS
    }

    /**
     * How far the guide can be browsed: from the start of the day a week ago to the end of the day a
     * week ahead (local time). Telenet's guide keeps a week back and has about ten days ahead.
     */
    fun span(now: Long): LongRange {
        val today = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return (today - 7 * DAY_MS) until (today + 8 * DAY_MS)
    }

    /** What's on [channel] at [now], from the guide already loaded (null if it isn't, or nothing is known). */
    fun onNow(channel: GuideChannel, now: Long = System.currentTimeMillis()): Programme? {
        val id = channel.guideId ?: return null
        return pieces.values.asSequence().flatMap { it.second[id].orEmpty() }.firstOrNull { now >= it.start && now < it.end }
    }

    /** The guide around [now] ([range]), as the guide screen opens with it. */
    suspend fun load(now: Long = System.currentTimeMillis()): Map<String, List<Programme>> =
        range(now).let { load(it.first, it.last + 1, now) }

    /**
     * Loads the pieces covering [from]..[until] that aren't loaded yet (or were loaded over half an
     * hour ago and aren't over), then returns all programmes loaded so far per Telenet channel id,
     * sorted; a channel without any is left empty.
     */
    suspend fun load(from: Long, until: Long, now: Long = System.currentTimeMillis()): Map<String, List<Programme>> {
        val missing = startsOf(from, until).filter { start ->
            val piece = pieces[start]
            piece == null || (start + SEGMENT_MS > now && now - piece.first >= KEEP_MS)
        }
        if (missing.isNotEmpty()) {
            val ids = wanted
            val fetched = withContext(Dispatchers.IO) {
                coroutineScope { missing.map { start -> async { start to segment(start, ids) } }.awaitAll() }
            }
            for ((start, piece) in fetched) if (piece.isNotEmpty()) pieces[start] = now to piece
        }
        return all()
    }

    /** The time spans loaded so far, in order (pieces next to each other merged). */
    fun loaded(): List<LongRange> {
        val spans = ArrayList<LongRange>()
        for (start in pieces.keys.sorted()) {
            val last = spans.lastOrNull()
            if (last != null && last.last + 1 == start) spans[spans.lastIndex] = last.first until start + SEGMENT_MS
            else spans += start until start + SEGMENT_MS
        }
        return spans
    }

    private fun all(): Map<String, List<Programme>> {
        val loaded = pieces.values.map { it.second }
        return wanted.associateWith { id ->
            loaded.flatMap { it[id].orEmpty() }
                .distinctBy { it.start } // a programme crossing a piece's edge is in both
                .sortedBy { it.start }
        }
    }

    /** The starts of the pieces covering [from]..[until]. */
    private fun startsOf(from: Long, until: Long): List<Long> {
        var start = from - Math.floorMod(from, SEGMENT_MS)
        val starts = ArrayList<Long>()
        while (start < until) {
            starts += start
            start += SEGMENT_MS
        }
        return starts
    }

    /** The 6-hour piece starting at [start] (a multiple of 6 hours, UTC), for the channels in [wanted]. */
    fun segment(start: Long, wanted: Set<String>): Map<String, List<Programme>> {
        val name = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(start)
        return try {
            http.newCall(Request.Builder().url(BASE + name).build()).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) {
                    Log.w(TAG, "guide $name: HTTP ${response.code}")
                    return emptyMap()
                }
                JsonReader(body.charStream()).use { parse(it, wanted) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "guide $name: $e")
            emptyMap()
        }
    }

    /**
     * {"entries": [{"channelId": "vtmhd", "events": [{"startTime": s, "endTime": s, "title": "",
     * "seriesName": "", "isSportsTeamEvent": true}]}]}; seriesName is the teams for a match, else the
     * episode name.
     */
    private fun parse(json: JsonReader, wanted: Set<String>): Map<String, List<Programme>> {
        val result = HashMap<String, List<Programme>>()
        json.beginObject()
        while (json.hasNext()) {
            if (json.nextName() != "entries") {
                json.skipValue()
                continue
            }
            json.beginArray()
            while (json.hasNext()) {
                var id: String? = null
                var events: List<Programme>? = null
                json.beginObject()
                while (json.hasNext()) {
                    when (json.nextName()) {
                        "channelId" -> id = json.nextString()
                        // Read only the channels we show (channelId comes first in practice).
                        "events" -> if (id == null || id in wanted) events = programmes(json) else json.skipValue()
                        else -> json.skipValue()
                    }
                }
                json.endObject()
                if (id != null && id in wanted && events != null) result[id] = events
            }
            json.endArray()
        }
        json.endObject()
        return result
    }

    private fun programmes(json: JsonReader): List<Programme> {
        val list = ArrayList<Programme>()
        json.beginArray()
        while (json.hasNext()) {
            var start = 0L
            var end = 0L
            var title = ""
            var series: String? = null
            var match = false
            var premiere = false
            var id: String? = null
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "startTime" -> start = json.nextLong() * 1000
                    "endTime" -> end = json.nextLong() * 1000
                    "title" -> title = json.nextString()
                    "seriesName" -> series = json.nextString().takeIf { it.isNotBlank() }
                    "isSportsTeamEvent" -> match = json.nextBoolean()
                    "premiere" -> if (json.peek() == JsonToken.BOOLEAN) premiere = json.nextBoolean() else json.skipValue()
                    "id" -> if (json.peek() == JsonToken.STRING) id = json.nextString() else json.skipValue()
                    else -> json.skipValue()
                }
            }
            json.endObject()
            if (end > start) {
                list += if (match && series != null) {
                    Programme(start, end, series, title)
                } else {
                    Programme(start, end, title, series, premiere, id)
                }
            }
        }
        json.endArray()
        return list
    }
}
